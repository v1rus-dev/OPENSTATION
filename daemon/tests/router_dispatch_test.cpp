// AC-9: every row of docs/api/legacy-routes.md resolves to its route_id through the router built from the
// generated table; matching rules (exact, longest prefix, ANY, method mismatch = no route).
#include <cassert>
#include <cstdio>
#include <fstream>
#include <map>
#include <sstream>
#include <string>
#include <vector>

#include "api/router.hpp"

using namespace openstation;
using namespace openstation::api;

namespace {
const LegacyRouteRow kRows[] = {
#include "legacy_route_table.inc"
};
constexpr size_t kRowCount = sizeof(kRows) / sizeof(kRows[0]);

struct MdRow {
    std::string method, path, kind, route_id, scope, step_up;
};

std::string strip_ticks(std::string s) {
    while (!s.empty() && s.front() == ' ') s.erase(s.begin());
    while (!s.empty() && s.back() == ' ') s.pop_back();
    if (s.size() >= 2 && s.front() == '`' && s.back() == '`') s = s.substr(1, s.size() - 2);
    return s;
}

std::vector<MdRow> read_md() {
    std::ifstream in(OPENSTATION_LEGACY_ROUTES_MD);
    assert(in);
    std::vector<MdRow> rows;
    std::string line;
    while (std::getline(in, line)) {
        // | method | path | kind | route_id | callers | baseline | scope | step_up | local | web |
        if (line.rfind("| ", 0) != 0 || line.rfind("| method", 0) == 0) continue;
        std::vector<std::string> c;
        std::stringstream ss(line);
        std::string cell;
        std::getline(ss, cell, '|');  // leading empty cell
        while (std::getline(ss, cell, '|')) c.push_back(strip_ticks(cell));
        assert(c.size() >= 8);
        rows.push_back({c[0], c[1], c[2], c[3], c[6], c[7]});
    }
    return rows;
}
}  // namespace

int main() {
    const auto md = read_md();
    assert(md.size() == 97 && kRowCount == 97);  // 95 exact + 2 prefix

    Router router(kRows, kRowCount);
    std::map<std::string, const RouteSpec*> by_id;
    for (const auto& row : kRows) by_id[row.route_id] = router.add(spec_from_row(row));
    assert(by_id.size() == 97);

    // The document and the generated table agree row by row (same generator input).
    for (size_t i = 0; i < md.size(); ++i) {
        assert(md[i].route_id == kRows[i].route_id);
        assert(md[i].method == kRows[i].method && md[i].path == kRows[i].path && md[i].kind == kRows[i].kind);
        assert(md[i].scope == kRows[i].scope && md[i].step_up == kRows[i].step_up);
    }

    // Every row of the document resolves to its route_id (a prefix row: path + "x").
    int prefixes = 0;
    for (const auto& r : md) {
        const std::string path = r.kind == "prefix" ? r.path + "x" : r.path;
        const std::string method = r.method == "ANY" ? "PATCH" : r.method;  // ANY matches any method
        const RouteSpec* hit = router.match(method, path);
        if (!hit || hit->route_id != r.route_id) {
            std::fprintf(stderr, "router_dispatch_test: %s %s -> %s, want %s\n", method.c_str(), path.c_str(),
                         hit ? hit->route_id.c_str() : "(none)", r.route_id.c_str());
            return 1;
        }
        assert(hit == by_id[r.route_id]);
        if (r.kind == "prefix") ++prefixes;
    }
    assert(prefixes == 2);

    // Method mismatch on a known path is "no route" (legacy 404), never 405.
    assert(router.match("DELETE", "/api/status") == nullptr);
    assert(router.match("POST", "/api/status") == nullptr);
    // Unknown paths.
    assert(router.match("GET", "/api/nope") == nullptr);
    assert(router.match("GET", "/") == nullptr);
    // ANY prefix: every method under the prefix; an exact row beats the prefix.
    assert(router.match("GET", "/api/music/spotify/zzz")->route_id == "any_music_spotify_prefix");
    assert(router.match("DELETE", "/api/music/spotify/zzz")->route_id == "any_music_spotify_prefix");
    assert(router.match("POST", "/api/music/spotify/login")->route_id == "post_music_spotify_login");
    assert(router.match("GET", "/api/music/spotify/login")->route_id == "any_music_spotify_prefix");  // exact is POST only
    assert(router.match("GET", "/api/music/spotify/status")->route_id == "get_music_spotify_status");
    // The /api/plugins/ prefix only serves POST.
    assert(router.match("POST", "/api/plugins/foo")->route_id == "post_plugins_prefix");
    assert(router.match("GET", "/api/plugins/foo") == nullptr);

    // Longest prefix wins (synthetic: two prefixes registered over table ids).
    {
        static const LegacyRouteRow t[] = {
            {"ANY", "/a/", "prefix", "short", "read", "no", 2097152ULL, false},
            {"ANY", "/a/b/", "prefix", "long", "read", "no", 2097152ULL, false},
            {"GET", "/a/b/c", "exact", "exact", "read", "no", 2097152ULL, false},
        };
        Router r(t, 3);
        for (const auto& row : t) r.add(spec_from_row(row));
        assert(r.match("GET", "/a/x")->route_id == "short");
        assert(r.match("GET", "/a/b/x")->route_id == "long");
        assert(r.match("GET", "/a/b/c")->route_id == "exact");
        assert(r.match("POST", "/a/b/c")->route_id == "long");  // exact is GET only; falls to the longest prefix
    }

    // Table-derived scope and step-up (spot checks of the resolved functions).
    HttpRequest req;
    RequestMeta meta;
    assert(by_id["get_status"]->required_scope(req, meta) == scope::kRead);
    assert(by_id["post_apps_install"]->body_file && by_id["post_apps_install"]->body_limit == 160ULL * 1024 * 1024);
    assert(!by_id["post_bootanim_upload"]->body_file && by_id["post_bootanim_upload"]->body_limit == 24ULL * 1024 * 1024);
    assert(by_id["post_apps_install_path"]->needs_step_up(req, meta));
    assert(by_id["get_status"]->needs_step_up == nullptr);
    // R1-review: assistant/trigger is control OR spotter.
    assert(by_id["post_assistant_trigger"]->required_scope(req, meta) == (scope::kControl | scope::kSpotter));
    // Predicate routes: coarse = floor (no body yet), fine = by the body.
    req.body = R"({"ota":{"repo":"x"}})";
    assert(by_id["post_config"]->required_scope(req, meta) == (scope::kConfig | scope::kAdmin));
    assert(!by_id["post_config"]->needs_step_up(req, meta));
    meta.body_ready = true;
    assert(by_id["post_config"]->required_scope(req, meta) == scope::kAdmin);
    assert(by_id["post_config"]->needs_step_up(req, meta));
    return 0;
}
