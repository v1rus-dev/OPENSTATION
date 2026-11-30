// Station id (AC-22): SHA-256(ro.serialno)[0:8]; empty/"unknown" serial -> persisted 16 random bytes (0600).
#include <cassert>
#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <map>
#include <sstream>
#include <string>
#include <sys/stat.h>
#include <unistd.h>

#include "security/station_identity.hpp"

using namespace openstation;

namespace {
struct FakeProps : IPropertyStore {
    std::map<std::string, std::string> m;
    std::string get(const std::string& key, const std::string& def) const override {
        auto it = m.find(key);
        return it == m.end() ? def : it->second;
    }
};
std::string slurp(const std::string& p) {
    std::ifstream f(p);
    std::stringstream ss;
    ss << f.rdbuf();
    return ss.str();
}
RandomBytesFn fixed(uint8_t b, int* calls) {
    return [b, calls](uint8_t* out, size_t n) {
        ++*calls;
        for (size_t i = 0; i < n; ++i) out[i] = static_cast<uint8_t>(b + i);
        return true;
    };
}
}  // namespace

int main() {
    char tmpl[] = "/tmp/os_station_id_XXXXXX";
    const std::string dir = mkdtemp(tmpl);
    const std::string path = dir + "/station_id";
    FakeProps props;
    int calls = 0;

    // Serial present: SHA-256("abc") = ba7816bf..., the file is neither read nor created, no random draw.
    props.m["ro.serialno"] = "abc";
    assert(compute_station_id(props, path, fixed(1, &calls)) == "ba7816bf");
    assert(calls == 0 && access(path.c_str(), F_OK) != 0);
    props.m["ro.serialno"] = " abc\n";  // whitespace around the property is ignored
    assert(compute_station_id(props, path, fixed(1, &calls)) == "ba7816bf");

    // Empty serial: 16 random bytes are persisted (0600) once and the id is stable.
    for (const char* serial : {"", "unknown"}) {
        ::unlink(path.c_str());
        props.m["ro.serialno"] = serial;
        calls = 0;
        const std::string id = compute_station_id(props, path, fixed(0x10, &calls));
        assert(id.size() == 8 && calls == 1);
        struct stat st {};
        assert(stat(path.c_str(), &st) == 0 && S_ISREG(st.st_mode) && (st.st_mode & 0777) == 0600);
        const std::string stored = slurp(path);
        assert(stored == "101112131415161718191a1b1c1d1e1f\n");
        // Restart: same id, no new draw, even if the random source would now give different bytes.
        assert(compute_station_id(props, path, fixed(0x77, &calls)) == id && calls == 1);
        assert(compute_station_id(props, path, nullptr) == id);
        for (char c : id) assert((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'));
    }

    // The id differs per random source, and does not equal the one derived from a serial with the same text.
    ::unlink(path.c_str());
    props.m["ro.serialno"] = "";
    const std::string a = compute_station_id(props, path, fixed(0x20, &calls));
    ::unlink(path.c_str());
    assert(compute_station_id(props, path, fixed(0x30, &calls)) != a);

    // Corrupt files (wrong length, not hex, symlink) are replaced by a fresh source, never trusted.
    for (const char* bad : {"deadbeef\n", "zz112131415161718191a1b1c1d1e1f0\n", ""}) {
        ::unlink(path.c_str());
        { std::ofstream f(path); f << bad; }
        calls = 0;
        assert(compute_station_id(props, path, fixed(0x40, &calls)).size() == 8 && calls == 1);
        assert(slurp(path) == "404142434445464748494a4b4c4d4e4f\n");
    }
    ::unlink(path.c_str());
    const std::string target = dir + "/target";
    { std::ofstream f(target); f << "000102030405060708090a0b0c0d0e0f\n"; }
    assert(symlink(target.c_str(), path.c_str()) == 0);
    calls = 0;
    (void)compute_station_id(props, path, fixed(0x50, &calls));
    assert(calls == 1);  // the symlink was not followed as a source (save_atomic then replaced it)

    // No random source: no id (empty), nothing written.
    ::unlink(path.c_str());
    assert(compute_station_id(props, path, [](uint8_t*, size_t) { return false; }).empty());
    assert(access(path.c_str(), F_OK) != 0);

    // Real /dev/urandom path works and is stable.
    const std::string r1 = compute_station_id(props, path, nullptr);
    assert(r1.size() == 8 && compute_station_id(props, path, nullptr) == r1);

    std::string cmd = "rm -rf " + dir;
    (void)!system(cmd.c_str());
    std::puts("station_identity_test: OK");
    return 0;
}
