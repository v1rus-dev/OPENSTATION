#include "security/secrets_store.hpp"
#include "utils/json_min.hpp"

#include <cerrno>
#include <cstdio>
#include <fcntl.h>
#include <sys/stat.h>
#include <unistd.h>

namespace openstation {

bool secrets_file_exists(const std::string& path) {
    struct stat st {};
    return ::stat(path.c_str(), &st) == 0 && S_ISREG(st.st_mode);
}

bool SecretsStore::load() {
    values.clear();
    FILE* fp = fopen(path_.c_str(), "rb");
    if (!fp) return false;
    std::string data;
    char buf[4096];
    while (size_t n = fread(buf, 1, sizeof(buf), fp)) data.append(buf, n);
    fclose(fp);
    json::Value v;
    if (!json::Parser::parse(data, v) || !v.is_obj()) return false;
    for (const auto& kv : v.obj_val) {
        if (kv.second.is_str()) values[kv.first] = kv.second.as_str();
    }
    return true;
}

bool SecretsStore::save() const {
    json::Value root = json::Value::make_obj();
    for (const auto& kv : values) root[kv.first] = json::Value::make_str(kv.second);
    const std::string body = root.dump(2) + "\n";
    const std::string tmp = path_ + ".tmp";
    // 0600 from creation: the file never exists with wider permissions.
    int fd = ::open(tmp.c_str(), O_WRONLY | O_CREAT | O_TRUNC, 0600);
    if (fd < 0) return false;
    bool ok = true;
    size_t off = 0;
    while (off < body.size()) {
        ssize_t n = ::write(fd, body.data() + off, body.size() - off);
        if (n < 0) {
            if (errno == EINTR) continue;
            ok = false;
            break;
        }
        off += static_cast<size_t>(n);
    }
    if (ok && ::fsync(fd) != 0) ok = false;
    if (::close(fd) != 0) ok = false;
    if (!ok || ::rename(tmp.c_str(), path_.c_str()) != 0) {
        ::unlink(tmp.c_str());
        return false;
    }
    return true;
}

} // namespace openstation
