// AC-9: every row of docs/api/legacy-routes.md resolves to its route_id through the router built from the
// generated table; matching rules (exact, longest prefix, ANY, method mismatch = no route).
#include <cassert>
#include <sys/wait.h>
#include <unistd.h>
#include <cstdio>
#include <fstream>
#include <map>
#include <sstream>
#include <string>
#include <vector>

#include "api/middleware/auth.hpp"
#include "api/middleware/rate_limit_ip.hpp"
#include "api/middleware/step_up.hpp"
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

// Runs fn in a child; true when it died from SIGABRT (fatal()).
template <typename Fn>
bool aborts(Fn fn) {
    fflush(nullptr);
    const pid_t pid = fork();
    assert(pid >= 0);
    if (pid == 0) {
        freopen("/dev/null", "w", stderr);
        fn();
        _exit(0);
    }
    int st = 0;
    waitpid(pid, &st, 0);
    return WIFSIGNALED(st) && WTERMSIG(st) == SIGABRT;
}

HttpRequest make_req(const std::string& method, const std::string& path, const std::string& body = "") {
    HttpRequest r;
    r.method = method;
    r.path = path;
    r.host = "127.0.0.1:8080";
    r.body = body;
    return r;
}
RequestMeta make_meta() {
    RequestMeta m;
    m.listen_port = 8080;
    return m;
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

    // ---- T-7: registration by route_id, completeness (AC-12), listing ----
    {
        auto bind_all = [](Router& r) {
            for (const auto& row : kRows) {
                r.bind_handler(row.route_id, [](const HttpRequest&, const AuthContext&) { return HttpResponse::json("{}"); });
            }
        };
        Router full(kRows, kRowCount);
        full.add_table(kRows, kRowCount);
        bind_all(full);
        full.verify_complete();  // no fatal
        const auto lines = full.list_routes();
        assert(lines.size() == 97);
        assert(lines[0].find(std::string(kRows[0].method) + " " + kRows[0].path + " " + kRows[0].route_id + " ") == 0);
        int prefix_lines = 0;
        for (const auto& l : lines) prefix_lines += l.find(" /api/plugins/ post_plugins_prefix admin") != std::string::npos;
        assert(prefix_lines == 1);

        // A row without a handler is fatal; so is a handler without a row, a double bind, a duplicate row.
        assert(aborts([] {
            Router r(kRows, kRowCount);
            r.add_table(kRows, kRowCount);
            r.verify_complete();
        }));
        assert(aborts([] {
            Router r(kRows, kRowCount);
            r.add_table(kRows, kRowCount);
            r.bind_handler("no_such_route", [](const HttpRequest&, const AuthContext&) { return HttpResponse::json("{}"); });
        }));
        assert(aborts([&] {
            Router r(kRows, kRowCount);
            r.add_table(kRows, kRowCount);
            bind_all(r);
            r.bind_handler("get_status", [](const HttpRequest&, const AuthContext&) { return HttpResponse::json("{}"); });
        }));
        assert(aborts([] {
            Router r(kRows, kRowCount);
            r.add_table(kRows, kRowCount);
            r.add_table(kRows, kRowCount);
        }));
        assert(aborts([] {
            Router r(kRows, kRowCount);
            r.add_table(kRows, kRowCount);
            r.route_guard("no_such_route", [](const HttpRequest&) { return std::optional<HttpResponse>(); });
        }));
    }

    // ---- T-7: subtree guard (plugins) runs after the chain and before the handler; unknown subpath = prefix fallback ----
    {
        Router r(kRows, kRowCount);
        r.add_table(kRows, kRowCount);
        int handler_calls = 0;
        for (const auto& row : kRows) {
            const std::string id = row.route_id;
            r.bind_handler(id, [&handler_calls, id](const HttpRequest&, const AuthContext&) {
                ++handler_calls;
                return HttpResponse::json("{\"handled\":\"" + id + "\"}");
            });
            if (id.rfind("post_plugins_", 0) == 0) {
                r.route_guard(id, [](const HttpRequest& req) -> std::optional<HttpResponse> {
                    // same shape as plugins_same_origin in main.cpp: JSON content type required
                    if (req.content_type != "application/json") return HttpResponse::json("{\"guard\":true}", 403);
                    return std::nullopt;
                });
            }
        }
        r.verify_complete();
        NoTokenAuthenticator auth([] { return std::string("off"); }, true);
        UnavailableStepUp step;
        PassThroughLimiter lim;
        Chain chain(ChainPorts{&auth, &step, &lim, &lim, nullptr});
        auto go = [&](HttpRequest req) {
            const RouteSpec* route = r.match(req.method, req.path);
            return chain.dispatch(std::move(req), make_meta(), route);
        };
        auto text = [](const HttpResponse& resp) { return std::string(resp.body.begin(), resp.body.end()); };

        // text/plain: the guard answers 403 before any handler (also for the prefix fallback). The routes are
        // step_up=yes: anonymous_local passes the chain, so the 403 below is the guard's, not confirmation_rejected.
        for (const char* path : {"/api/plugins/install", "/api/plugins/run", "/api/plugins/unknown"}) {
            HttpRequest q = make_req("POST", path, "{}");
            q.content_type = "text/plain";
            const auto resp = go(q);
            assert(resp.status == 403 && text(resp) == "{\"guard\":true}");
        }
        assert(handler_calls == 0);
        // application/json: known routes reach their own handler; an unknown subpath reaches the prefix handler.
        for (const auto& [path, id] : {std::pair<const char*, const char*>{"/api/plugins/install", "post_plugins_install"},
                                       {"/api/plugins/run", "post_plugins_run"},
                                       {"/api/plugins/unknown", "post_plugins_prefix"}}) {
            HttpRequest q = make_req("POST", path, "{}");
            q.content_type = "application/json";
            const auto resp = go(q);
            assert(resp.status == 200 && text(resp).find(id) != std::string::npos);
        }
        assert(handler_calls == 3);
        // GET on a plugins subpath is no route: anonymous_local gets the legacy 404.
        const auto nf = go(make_req("GET", "/api/plugins/unknown"));
        assert(nf.status == 404 && text(nf) == "{\"error\":\"unknown endpoint\"}");
        // Branches that served several routes in the old chain are separate rows now.
        assert(r.match("POST", "/api/timers/cancel")->route_id == "post_timers_cancel");
        assert(r.match("POST", "/api/alarms/snooze")->route_id == "post_alarms_snooze");
        assert(r.match("POST", "/api/ha/service")->route_id == "post_ha_service");
        assert(r.match("POST", "/api/music/spotify/command")->route_id == "post_music_spotify_command");
    }
    return 0;
}
