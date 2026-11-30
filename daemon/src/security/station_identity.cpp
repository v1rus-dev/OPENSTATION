#include "security/station_identity.hpp"

#include <cctype>
#include <cstdio>
#include <fcntl.h>
#include <mbedtls/sha256.h>
#include <sys/stat.h>
#include <unistd.h>

#include "security/secrets_store.hpp"
#include "utils/logger.hpp"

namespace openstation {
namespace {

constexpr size_t kIdSourceBytes = 16;

std::string hex_lower(const uint8_t* d, size_t n) {
    static const char* kHex = "0123456789abcdef";
    std::string s;
    for (size_t i = 0; i < n; ++i) {
        s.push_back(kHex[d[i] >> 4]);
        s.push_back(kHex[d[i] & 0xf]);
    }
    return s;
}

// First 8 hex characters of SHA-256(data).
std::string id_of(const uint8_t* data, size_t n) {
    uint8_t digest[32];
    if (mbedtls_sha256(data, n, digest, 0) != 0) return "";
    return hex_lower(digest, 4);
}

bool urandom_bytes(uint8_t* out, size_t n) {
    const int fd = ::open("/dev/urandom", O_RDONLY | O_CLOEXEC);
    if (fd < 0) return false;
    size_t off = 0;
    while (off < n) {
        const ssize_t r = ::read(fd, out + off, n - off);
        if (r <= 0) break;
        off += static_cast<size_t>(r);
    }
    ::close(fd);
    return off == n;
}

std::string trim(std::string s) {
    while (!s.empty() && std::isspace(static_cast<unsigned char>(s.back()))) s.pop_back();
    size_t i = 0;
    while (i < s.size() && std::isspace(static_cast<unsigned char>(s[i]))) ++i;
    return s.substr(i);
}

int hex_val(char c) {
    if (c >= '0' && c <= '9') return c - '0';
    if (c >= 'a' && c <= 'f') return c - 'a' + 10;
    return -1;
}

// The stored source: exactly 32 lowercase hex characters (16 bytes) in a regular file (no symlink).
bool read_id_source(const std::string& path, uint8_t out[kIdSourceBytes]) {
    const int fd = ::open(path.c_str(), O_RDONLY | O_CLOEXEC | O_NOFOLLOW);
    if (fd < 0) return false;
    struct stat st {};
    char buf[64];
    ssize_t n = -1;
    if (::fstat(fd, &st) == 0 && S_ISREG(st.st_mode) && st.st_size <= static_cast<off_t>(sizeof(buf))) {
        n = ::read(fd, buf, sizeof(buf));
    }
    ::close(fd);
    if (n < 0) return false;
    const std::string text = trim(std::string(buf, static_cast<size_t>(n)));
    if (text.size() != kIdSourceBytes * 2) return false;
    for (size_t i = 0; i < kIdSourceBytes; ++i) {
        const int hi = hex_val(text[2 * i]);
        const int lo = hex_val(text[2 * i + 1]);
        if (hi < 0 || lo < 0) return false;
        out[i] = static_cast<uint8_t>(hi << 4 | lo);
    }
    return true;
}

}  // namespace

std::string compute_station_id(const IPropertyStore& props, const std::string& id_path, RandomBytesFn random) {
    const std::string serial = trim(props.get("ro.serialno"));
    if (!serial.empty() && serial != "unknown") {
        return id_of(reinterpret_cast<const uint8_t*>(serial.data()), serial.size());
    }

    uint8_t src[kIdSourceBytes];
    if (read_id_source(id_path, src)) return id_of(src, sizeof(src));

    // First start (or an unreadable/corrupt file): draw once and persist; later calls read it back.
    if (!(random ? random : RandomBytesFn(urandom_bytes))(src, sizeof(src))) {
        LOGW("Identity", "no random bytes for station_id");
        return "";
    }
    const SaveResult r = save_atomic(id_path, hex_lower(src, sizeof(src)) + "\n");
    if (!r.ok()) LOGW("Identity", "station_id not persisted (err %d, errno %d): id will change on restart", static_cast<int>(r.err), r.sys_errno);
    return id_of(src, sizeof(src));
}

}  // namespace openstation
