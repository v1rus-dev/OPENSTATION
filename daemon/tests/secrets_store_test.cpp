// secrets.json store and the save_atomic primitive (AC-6): states, modes, atomicity, directory ownership.
#include "security/secrets_store.hpp"

#include <algorithm>
#include <cassert>
#include <cstdio>
#include <cstdlib>
#include <dirent.h>
#include <fstream>
#include <string>
#include <sys/stat.h>
#include <unistd.h>
#include <vector>

using namespace openstation;

namespace {

std::string make_dir() {
    char t[] = "/tmp/secrets_store_test_XXXXXX";
    assert(mkdtemp(t));
    return t;
}

std::string slurp(const std::string& p) {
    std::ifstream f(p, std::ios::binary);
    return std::string((std::istreambuf_iterator<char>(f)), std::istreambuf_iterator<char>());
}

void put(const std::string& p, const std::string& body, mode_t mode = 0644) {
    std::ofstream(p, std::ios::binary) << body;
    chmod(p.c_str(), mode);
}

unsigned mode_of(const std::string& p) {
    struct stat st {};
    assert(::stat(p.c_str(), &st) == 0);
    return st.st_mode & 07777;
}

std::vector<std::string> list(const std::string& dir) {
    std::vector<std::string> out;
    DIR* d = opendir(dir.c_str());
    while (const dirent* e = readdir(d)) {
        const std::string n = e->d_name;
        if (n != "." && n != "..") out.push_back(n);
    }
    closedir(d);
    std::sort(out.begin(), out.end());
    return out;
}

bool has_tmp(const std::string& dir) {
    for (const auto& n : list(dir)) if (n.find(".tmp") != std::string::npos) return true;
    return false;
}

struct HooksGuard {
    ~HooksGuard() { secrets_test_hooks() = SecretsTestHooks{}; }
};

} // namespace

int main() {
    HooksGuard guard;
    const std::string dir = make_dir();
    const std::string sp = dir + "/secrets.json";

    // --- serialize / read round-trip (quotes, newline, UTF-8) ---
    {
        Secrets s;
        s.gemini_api_key = "k\"1\n\\";
        s.mqtt_password = "п\xD0\xB0роль";
        s.ha_token = "tok";
        assert(secrets_read(sp, s) == SecretsFileState::Absent);
        assert(!secrets_file_exists(sp));
        assert(save_atomic(sp, secrets_serialize(s)).ok());
        assert(secrets_file_exists(sp));
        Secrets back;
        assert(secrets_read(sp, back) == SecretsFileState::Valid && back == s);
        assert(mode_of(sp) == 0600);
        assert(!has_tmp(dir));
    }

    // --- state classification: corrupt variants ---
    {
        Secrets out;
        out.ha_token = "untouched";
        const std::vector<std::string> bad = {
            "",                                              // empty
            "{\"gemini_api_key\":\"abc",                     // truncated
            "[1,2,3]",                                       // not an object
            "{\"gemini_api_key\":5}",                        // wrong type
            "garbage",
            std::string(70 * 1024, 'x'),                     // over the size cap
        };
        for (const auto& b : bad) {
            put(sp, b);
            assert(secrets_read(sp, out) == SecretsFileState::Corrupt);
            assert(out.ha_token == "untouched");             // out only assigned when Valid
        }
        // A symlink is never followed: Corrupt.
        unlink(sp.c_str());
        put(dir + "/real", "{}");
        assert(symlink((dir + "/real").c_str(), sp.c_str()) == 0);
        assert(secrets_read(sp, out) == SecretsFileState::Corrupt);
        unlink(sp.c_str());
        unlink((dir + "/real").c_str());
        // Valid, with a missing key and an unknown key.
        put(sp, "{\"mqtt_password\":\"p\",\"future\":1}");
        assert(secrets_read(sp, out) == SecretsFileState::Valid && out.mqtt_password == "p" && !out.ha_token.size());
        unlink(sp.c_str());
    }

    // --- save_atomic: replaces a wide-mode file with 0600, leaves no temp files ---
    {
        put(sp, "old", 0666);
        assert(save_atomic(sp, "new").ok());
        assert(slurp(sp) == "new" && mode_of(sp) == 0600 && !has_tmp(dir));
        unlink(sp.c_str());
    }

    // --- missing directory is created with mode 0711 ---
    {
        const std::string sub = dir + "/sub";
        assert(save_atomic(sub + "/f.json", "x").ok());
        assert(mode_of(sub) == 0711 && mode_of(sub + "/f.json") == 0600);
        unlink((sub + "/f.json").c_str());
        rmdir(sub.c_str());
    }

    // --- directory symlink: refused, nothing written through it ---
    {
        const std::string target = make_dir();
        const std::string link = dir + "/link";
        assert(symlink(target.c_str(), link.c_str()) == 0);
        const SaveResult r = save_atomic(link + "/f.json", "x");
        assert(r.err == SaveError::DirSymlink);
        assert(list(target).empty());
        assert(secure_data_dir(link).err == SaveError::DirSymlink);
        unlink(link.c_str());
        rmdir(target.c_str());
    }

    // --- EEXIST on the temp name: retried with another name ---
    {
        put(dir + "/f.json.tmp.same", "occupied");
        int calls = 0;
        secrets_test_hooks().tmp_suffix_fn = [&] { return std::string(++calls == 1 ? "same" : "other"); };
        assert(save_atomic(dir + "/f.json", "data").ok());
        assert(calls == 2 && slurp(dir + "/f.json") == "data");
        assert(slurp(dir + "/f.json.tmp.same") == "occupied");  // the foreign file is not touched
        unlink((dir + "/f.json.tmp.same").c_str());
        unlink((dir + "/f.json").c_str());
        secrets_test_hooks() = SecretsTestHooks{};
        // A pre-planted symlink at the temp name is not followed either (O_EXCL|O_NOFOLLOW).
        put(dir + "/victim", "victim");
        assert(symlink((dir + "/victim").c_str(), (dir + "/f.json.tmp.evil").c_str()) == 0);
        calls = 0;
        secrets_test_hooks().tmp_suffix_fn = [&] { return std::string(++calls == 1 ? "evil" : "fine"); };
        assert(save_atomic(dir + "/f.json", "data").ok());
        assert(slurp(dir + "/victim") == "victim");
        secrets_test_hooks() = SecretsTestHooks{};
        unlink((dir + "/f.json.tmp.evil").c_str());
        unlink((dir + "/victim").c_str());
        unlink((dir + "/f.json").c_str());
    }

    // --- crash injection after each step ---
    {
        put(sp, "old", 0600);
        for (const char* step : {"tmp_written", "renamed", "dir_synced"}) {
            put(sp, "old", 0600);
            secrets_test_hooks().fail_after = [&](const std::string& path, const char* s) {
                return path == sp && std::string(s) == step;
            };
            const SaveResult r = save_atomic(sp, "new");
            assert(r.err == SaveError::Injected);
            const std::string cur = slurp(sp);
            if (std::string(step) == "tmp_written") {
                assert(cur == "old");        // the target is intact until rename
                assert(has_tmp(dir));        // the temp file is what a crash leaves behind
            } else {
                assert(cur == "new");        // complete after rename
            }
            secrets_test_hooks() = SecretsTestHooks{};
            assert(secure_data_dir(dir).ok());
            assert(!has_tmp(dir));           // start-up cleanup removes the leftovers
        }
        unlink(sp.c_str());
    }

    // --- directory ownership (M-2): wrong owner/mode is fixed on the open descriptor ---
    {
        struct Fake { uid_t uid = 2000; mode_t mode = 0777; int chown_calls = 0; int chmod_calls = 0;
                      bool chown_ok = true; bool chmod_ok = true; } fake;
        auto install = [&] {
            auto& h = secrets_test_hooks();
            h.enforce_ownership = 1;
            h.fstat_dir_fn = [&](int fd, struct stat* st) {
                int rc = ::fstat(fd, st);
                st->st_uid = fake.uid;
                st->st_mode = (st->st_mode & ~07777) | fake.mode;
                return rc;
            };
            h.fchown_fn = [&](int, uid_t u, gid_t) {
                ++fake.chown_calls;
                if (!fake.chown_ok) { errno = EPERM; return -1; }
                fake.uid = u;
                return 0;
            };
            h.fchmod_dir_fn = [&](int, mode_t m) {
                ++fake.chmod_calls;
                if (!fake.chmod_ok) { errno = EPERM; return -1; }
                fake.mode = m;
                return 0;
            };
        };
        install();
        // uid 2000, mode 0777 -> fixed to 0:0711, write goes through
        assert(save_atomic(sp, "v1").ok());
        assert(fake.uid == 0 && fake.mode == 0711 && fake.chown_calls >= 1 && fake.chmod_calls == 1);
        assert(slurp(sp) == "v1");
        // already correct: no fix attempted
        const int c0 = fake.chown_calls, m0 = fake.chmod_calls;
        const int file_chowns = 1;  // the temp file's own fchown(0,0) in each save
        assert(save_atomic(sp, "v2").ok());
        assert(fake.chmod_calls == m0 && fake.chown_calls == c0 + file_chowns);
        // injected fchown failure -> refuse, nothing written
        fake.uid = 2000; fake.mode = 0711; fake.chown_ok = false;
        put(sp, "keep", 0600);
        SaveResult r = save_atomic(sp, "should-not-land");
        assert(r.err == SaveError::DirFix);
        assert(slurp(sp) == "keep" && !has_tmp(dir));
        // wrong mode, fchmod fails -> refuse
        fake.uid = 0; fake.mode = 0777; fake.chown_ok = true; fake.chmod_ok = false;
        r = save_atomic(sp, "should-not-land");
        assert(r.err == SaveError::DirFix && slurp(sp) == "keep");
        // secure_data_dir follows the same rule
        assert(secure_data_dir(dir).err == SaveError::DirFix);
        fake.chmod_ok = true;
        assert(secure_data_dir(dir).ok() && fake.mode == 0711);
        secrets_test_hooks() = SecretsTestHooks{};
        unlink(sp.c_str());
    }

    // --- secure_data_dir: sensitive files -> 0600, a symlinked name is not followed ---
    {
        for (const char* n : {"config.json", "secrets.json", "secrets.json.corrupt", "audit.log", "clients"}) {
            put(dir + "/" + n, "x", 0666);
        }
        put(dir + "/config.json.tmp", "t");
        put(dir + "/config.json.tmp.abcd", "t");
        put(dir + "/secrets.json.tmp.zz", "t");
        put(dir + "/other.tmp", "keep");
        assert(secure_data_dir(dir).ok());
        for (const char* n : {"config.json", "secrets.json", "secrets.json.corrupt", "audit.log", "clients"}) {
            assert(mode_of(dir + "/" + n) == 0600);
            unlink((dir + "/" + n).c_str());
        }
        assert(list(dir) == std::vector<std::string>{"other.tmp"});
        unlink((dir + "/other.tmp").c_str());
        put(dir + "/outside", "x", 0666);
        assert(symlink((dir + "/outside").c_str(), (dir + "/audit.log").c_str()) == 0);
        assert(secure_data_dir(dir).ok());
        assert(mode_of(dir + "/outside") == 0666);   // the link target was not chmod-ed
        unlink((dir + "/audit.log").c_str());
        unlink((dir + "/outside").c_str());
    }

    // --- quarantine: renamed, 0600, at most one .corrupt ---
    {
        put(sp, "broken-1", 0666);
        assert(secrets_quarantine(sp));
        assert(!secrets_file_exists(sp) && slurp(sp + ".corrupt") == "broken-1" && mode_of(sp + ".corrupt") == 0600);
        put(sp, "broken-2", 0666);
        assert(secrets_quarantine(sp));
        assert(slurp(sp + ".corrupt") == "broken-2");   // replaced, not accumulated
        assert(list(dir) == std::vector<std::string>{"secrets.json.corrupt"});
        assert(!secrets_quarantine(sp));                // nothing to quarantine
        unlink((sp + ".corrupt").c_str());
    }

    assert(list(dir).empty());
    rmdir(dir.c_str());
    printf("secrets_store_test: OK\n");
    return 0;
}
