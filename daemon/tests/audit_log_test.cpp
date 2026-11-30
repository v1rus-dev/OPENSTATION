// audit.log (AC-6): O_APPEND|O_CREAT|O_NOFOLLOW, 0600, JSON Lines with escaping.
#include "security/audit_log.hpp"
#include "utils/json_min.hpp"

#include <cassert>
#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <sstream>
#include <string>
#include <sys/stat.h>
#include <thread>
#include <unistd.h>
#include <vector>

using namespace openstation;

namespace {
std::vector<std::string> lines(const std::string& p) {
    std::ifstream f(p, std::ios::binary);
    std::vector<std::string> out;
    std::string l;
    while (std::getline(f, l)) out.push_back(l);
    return out;
}
unsigned mode_of(const std::string& p) {
    struct stat st {};
    assert(::stat(p.c_str(), &st) == 0);
    return st.st_mode & 07777;
}
} // namespace

int main() {
    char t[] = "/tmp/audit_log_test_XXXXXX";
    assert(mkdtemp(t));
    const std::string dir = t;
    const std::string p = dir + "/audit.log";
    audit_set_path(p);

    // Created 0600, one JSON object per line, ts + event always present.
    assert(audit_append("secrets_corrupt", {{"file", "secrets.json"}}));
    assert((mode_of(p) & 0777) == 0600);
    auto ls = lines(p);
    assert(ls.size() == 1);
    json::Value v;
    assert(json::Parser::parse(ls[0], v) && v.is_obj());
    assert(v.get("event")->as_str() == "secrets_corrupt" && v.get("file")->as_str() == "secrets.json");
    assert(v.get("ts") && v.get("ts")->is_num() && v.get("ts")->as_i64() > 1000000000);

    // Appends; embedded newline / quote / control chars cannot forge a second line; ts/event not overridable.
    assert(audit_append("e2", {{"k", "a\nb\"c\x01"}, {"event", "forged"}, {"ts", "0"}}));
    ls = lines(p);
    assert(ls.size() == 2);
    json::Value v2;
    assert(json::Parser::parse(ls[1], v2));
    assert(v2.get("k")->as_str() == "a\nb\"c\x01" && v2.get("event")->as_str() == "e2");

    // A pre-existing wide file is tightened to 0600.
    chmod(p.c_str(), 0666);
    assert(audit_append("e3"));
    assert((mode_of(p) & 0777) == 0600 && lines(p).size() == 3);

    // Concurrent writers: every line stays whole.
    {
        std::vector<std::thread> th;
        for (int i = 0; i < 8; ++i) th.emplace_back([i] {
            for (int j = 0; j < 25; ++j) audit_append("conc", {{"i", std::to_string(i)}, {"pad", std::string(300, 'x')}});
        });
        for (auto& x : th) x.join();
        ls = lines(p);
        assert(ls.size() == 3 + 200);
        for (size_t i = 3; i < ls.size(); ++i) {
            json::Value c;
            assert(json::Parser::parse(ls[i], c) && c.get("event")->as_str() == "conc");
        }
    }

    // A symlink at audit.log is refused (O_NOFOLLOW) and its target untouched.
    {
        const std::string victim = dir + "/victim";
        std::ofstream(victim) << "victim\n";
        const std::string link = dir + "/linked.log";
        assert(symlink(victim.c_str(), link.c_str()) == 0);
        audit_set_path(link);
        assert(!audit_append("must_not_land"));
        assert(lines(victim).size() == 1);
        unlink(link.c_str());
        unlink(victim.c_str());
    }

    // Unwritable location: false, no throw.
    audit_set_path(dir + "/missing-dir/audit.log");
    assert(!audit_append("x"));

    audit_set_path("");
    unlink(p.c_str());
    rmdir(dir.c_str());
    printf("audit_log_test: OK\n");
    return 0;
}
