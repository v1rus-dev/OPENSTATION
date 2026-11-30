#include "security/secrets_store.hpp"
#include "utils/json_min.hpp"

#include <cerrno>
#include <cstdio>
#include <cstring>
#include <ctime>
#include <dirent.h>
#include <fcntl.h>
#include <unistd.h>

namespace openstation {

namespace {

constexpr mode_t kDirMode = 0711;   // listing closed; secrets protected by 0600 on the files
constexpr size_t kMaxSecretsBytes = 64 * 1024;

// Owner/mode enforcement is for the real data directory only (and only as root): a root test run
// or a custom config path must never chmod/chown an arbitrary directory such as /tmp.
bool enforce_ownership(const std::string& dir) {
    const int forced = secrets_test_hooks().enforce_ownership;
    return forced >= 0 ? forced != 0 : (::geteuid() == 0 && dir == kDataDir);
}

int do_fchown(int fd, uid_t u, gid_t g) {
    auto& h = secrets_test_hooks();
    return h.fchown_fn ? h.fchown_fn(fd, u, g) : ::fchown(fd, u, g);
}

int dir_fstat(int fd, struct stat* st) {
    auto& h = secrets_test_hooks();
    return h.fstat_dir_fn ? h.fstat_dir_fn(fd, st) : ::fstat(fd, st);
}

int dir_fchmod(int fd, mode_t m) {
    auto& h = secrets_test_hooks();
    return h.fchmod_dir_fn ? h.fchmod_dir_fn(fd, m) : ::fchmod(fd, m);
}

bool crash_here(const std::string& path, const char* step) {
    auto& h = secrets_test_hooks();
    return h.fail_after && h.fail_after(path, step);
}

void split_path(const std::string& path, std::string& dir, std::string& name) {
    const auto slash = path.find_last_of('/');
    if (slash == std::string::npos) {
        dir = ".";
        name = path;
    } else {
        dir = slash == 0 ? "/" : path.substr(0, slash);
        name = path.substr(slash + 1);
    }
}

// Opens the data directory without following a symlink, creating it 0711 when missing, and makes
// sure it is root:0711 when we run as root (M-2). On success *out_fd is an open directory fd.
SaveResult open_data_dir(const std::string& dir, int* out_fd) {
    SaveResult r;
    int fd = ::open(dir.c_str(), O_RDONLY | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC);
    if (fd < 0 && errno == ENOENT) {
        if (::mkdir(dir.c_str(), kDirMode) != 0 && errno != EEXIST) {
            r.err = SaveError::DirOpen;
            r.sys_errno = errno;
            return r;
        }
        fd = ::open(dir.c_str(), O_RDONLY | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC);
        if (fd >= 0) ::fchmod(fd, kDirMode);  // mkdir mode is masked by the umask; we want exactly 0711
    }
    if (fd < 0) {
        // O_NOFOLLOW|O_DIRECTORY on a symlink fails with ELOOP (or ENOTDIR on some kernels).
        r.err = (errno == ELOOP || errno == ENOTDIR) ? SaveError::DirSymlink : SaveError::DirOpen;
        r.sys_errno = errno;
        return r;
    }
    struct stat st {};
    if (dir_fstat(fd, &st) != 0 || !S_ISDIR(st.st_mode)) {
        r.err = SaveError::DirSymlink;
        r.sys_errno = errno;
        ::close(fd);
        return r;
    }
    if (enforce_ownership(dir) && (st.st_uid != 0 || (st.st_mode & 07777) != kDirMode)) {
        // Fix on the open descriptor (no path race), then re-check; failure means refuse.
        bool fixed = true;
        if (st.st_uid != 0 && do_fchown(fd, 0, 0) != 0) fixed = false;
        if (fixed && dir_fchmod(fd, kDirMode) != 0) fixed = false;
        struct stat after {};
        if (!fixed || dir_fstat(fd, &after) != 0 || after.st_uid != 0 || (after.st_mode & 07777) != kDirMode) {
            r.err = SaveError::DirFix;
            r.sys_errno = errno;
            ::close(fd);
            return r;
        }
    }
    *out_fd = fd;
    return r;
}

std::string random_suffix() {
    unsigned char b[8] = {0};
    int fd = ::open("/dev/urandom", O_RDONLY | O_CLOEXEC);
    bool got = false;
    if (fd >= 0) {
        got = ::read(fd, b, sizeof(b)) == static_cast<ssize_t>(sizeof(b));
        ::close(fd);
    }
    if (!got) {
        static unsigned counter = 0;
        const unsigned long mix = static_cast<unsigned long>(::getpid()) * 2654435761UL + (++counter) * 40503UL +
                                  static_cast<unsigned long>(::time(nullptr));
        std::memcpy(b, &mix, sizeof(mix) < sizeof(b) ? sizeof(mix) : sizeof(b));
    }
    char hex[17];
    for (int i = 0; i < 8; ++i) std::snprintf(hex + 2 * i, 3, "%02x", b[i]);
    return std::string(hex, 16);
}

bool write_all(int fd, const std::string& body) {
    size_t off = 0;
    while (off < body.size()) {
        ssize_t n = ::write(fd, body.data() + off, body.size() - off);
        if (n < 0) {
            if (errno == EINTR) continue;
            return false;
        }
        off += static_cast<size_t>(n);
    }
    return true;
}

} // namespace

SecretsTestHooks& secrets_test_hooks() {
    static SecretsTestHooks hooks;
    return hooks;
}

bool secrets_file_exists(const std::string& path) {
    struct stat st {};
    return ::stat(path.c_str(), &st) == 0 && S_ISREG(st.st_mode);
}

SecretsFileState secrets_read(const std::string& path, Secrets& out) {
    int fd = ::open(path.c_str(), O_RDONLY | O_NOFOLLOW | O_NONBLOCK | O_CLOEXEC);
    if (fd < 0) return errno == ENOENT ? SecretsFileState::Absent : SecretsFileState::Corrupt;
    struct stat st {};
    if (::fstat(fd, &st) != 0 || !S_ISREG(st.st_mode) || static_cast<size_t>(st.st_size) > kMaxSecretsBytes) {
        ::close(fd);
        return SecretsFileState::Corrupt;
    }
    std::string data;
    char buf[4096];
    for (;;) {
        ssize_t n = ::read(fd, buf, sizeof(buf));
        if (n < 0) {
            if (errno == EINTR) continue;
            ::close(fd);
            return SecretsFileState::Corrupt;
        }
        if (n == 0) break;
        data.append(buf, static_cast<size_t>(n));
        if (data.size() > kMaxSecretsBytes) {
            ::close(fd);
            return SecretsFileState::Corrupt;
        }
    }
    ::close(fd);
    json::Value v;
    if (!json::Parser::parse(data, v) || !v.is_obj()) return SecretsFileState::Corrupt;
    Secrets s;
    struct Field { const char* key; std::string* dst; };
    for (const Field f : {Field{"gemini_api_key", &s.gemini_api_key}, Field{"mqtt_password", &s.mqtt_password},
                          Field{"ha_token", &s.ha_token}}) {
        const json::Value* x = v.get(f.key);
        if (!x) continue;
        if (!x->is_str()) return SecretsFileState::Corrupt;
        *f.dst = x->as_str();
    }
    out = std::move(s);
    return SecretsFileState::Valid;
}

std::string secrets_serialize(const Secrets& s) {
    json::Value root = json::Value::make_obj();
    root["gemini_api_key"] = json::Value::make_str(s.gemini_api_key);
    root["mqtt_password"] = json::Value::make_str(s.mqtt_password);
    root["ha_token"] = json::Value::make_str(s.ha_token);
    return root.dump(2) + "\n";
}

SaveResult save_atomic(const std::string& path, const std::string& body) {
    std::string dir, name;
    split_path(path, dir, name);
    int dirfd = -1;
    SaveResult r = open_data_dir(dir, &dirfd);
    if (!r.ok()) return r;

    int fd = -1;
    std::string tmp;
    for (int attempt = 0; attempt < 8 && fd < 0; ++attempt) {
        auto& hk = secrets_test_hooks();
        tmp = name + ".tmp." + (hk.tmp_suffix_fn ? hk.tmp_suffix_fn() : random_suffix());
        fd = ::openat(dirfd, tmp.c_str(), O_WRONLY | O_CREAT | O_EXCL | O_NOFOLLOW | O_CLOEXEC, 0600);
        if (fd < 0 && errno != EEXIST) break;
    }
    if (fd < 0) {
        r.err = SaveError::Write;
        r.sys_errno = errno;
        ::close(dirfd);
        return r;
    }
    bool ok = ::fchmod(fd, 0600) == 0;  // umask can only narrow 0600, but be explicit
    if (ok && enforce_ownership(dir) && do_fchown(fd, 0, 0) != 0) ok = false;
    if (ok) ok = write_all(fd, body);
    if (ok && ::fsync(fd) != 0) ok = false;
    const int werr = errno;
    if (::close(fd) != 0) ok = false;
    if (!ok) {
        ::unlinkat(dirfd, tmp.c_str(), 0);
        ::close(dirfd);
        r.err = SaveError::Write;
        r.sys_errno = werr;
        return r;
    }
    if (crash_here(path, "tmp_written")) {
        ::close(dirfd);
        r.err = SaveError::Injected;
        return r;
    }
    if (::renameat(dirfd, tmp.c_str(), dirfd, name.c_str()) != 0) {
        r.err = SaveError::Rename;
        r.sys_errno = errno;
        ::unlinkat(dirfd, tmp.c_str(), 0);
        ::close(dirfd);
        return r;
    }
    if (crash_here(path, "renamed")) {
        ::close(dirfd);
        r.err = SaveError::Injected;
        return r;
    }
    ::fsync(dirfd);
    ::close(dirfd);
    if (crash_here(path, "dir_synced")) {
        r.err = SaveError::Injected;
        return r;
    }
    return r;
}

SaveResult secure_data_dir(const std::string& dir) {
    int dirfd = -1;
    SaveResult r = open_data_dir(dir, &dirfd);
    if (!r.ok()) return r;

    for (const char* name : {"config.json", "secrets.json", "secrets.json.corrupt", "audit.log", "clients"}) {
        int fd = ::openat(dirfd, name, O_RDONLY | O_NOFOLLOW | O_NONBLOCK | O_CLOEXEC);
        if (fd < 0) continue;  // absent, or a symlink (never followed)
        struct stat st {};
        if (::fstat(fd, &st) == 0 && S_ISREG(st.st_mode)) {
            ::fchmod(fd, 0600);
            if (enforce_ownership(dir)) do_fchown(fd, 0, 0);
        }
        ::close(fd);
    }

    // Leftovers of interrupted writes (config.json.tmp, config.json.tmp.<rand>, secrets.json.tmp*).
    int dup_fd = ::dup(dirfd);
    if (dup_fd >= 0) {
        if (DIR* d = ::fdopendir(dup_fd)) {
            while (const dirent* e = ::readdir(d)) {
                const std::string n = e->d_name;
                if (n.rfind("config.json.tmp", 0) == 0 || n.rfind("secrets.json.tmp", 0) == 0) {
                    ::unlinkat(dirfd, n.c_str(), 0);
                }
            }
            ::closedir(d);
        } else {
            ::close(dup_fd);
        }
    }
    ::close(dirfd);
    return r;
}

bool secrets_quarantine(const std::string& path) {
    std::string dir, name;
    split_path(path, dir, name);
    int dirfd = -1;
    if (!open_data_dir(dir, &dirfd).ok()) return false;
    const std::string dst = name + ".corrupt";
    bool ok = ::renameat(dirfd, name.c_str(), dirfd, dst.c_str()) == 0;  // replaces an older .corrupt
    if (ok) {
        int fd = ::openat(dirfd, dst.c_str(), O_RDONLY | O_NOFOLLOW | O_NONBLOCK | O_CLOEXEC);
        if (fd >= 0) {
            ::fchmod(fd, 0600);
            if (enforce_ownership(dir)) do_fchown(fd, 0, 0);
            ::close(fd);
        }
        ::fsync(dirfd);
    }
    ::close(dirfd);
    return ok;
}

} // namespace openstation
