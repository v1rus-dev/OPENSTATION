// AC-12: registration without required_scope / with a route_id outside the policy table is fatal (death tests
// through fork), compat mounts are refused until tokens exist, one RouteSpec mounts under several prefixes.
#include <cassert>
#include <csignal>
#include <cstdio>
#include <string>
#include <sys/wait.h>
#include <unistd.h>

#include "api/router.hpp"

using namespace openstation;
using namespace openstation::api;

namespace {
const LegacyRouteRow kRows[] = {
#include "legacy_route_table.inc"
};
constexpr size_t kRowCount = sizeof(kRows) / sizeof(kRows[0]);

// Runs fn in a child; true when the child died from SIGABRT (std::abort in fatal()).
template <typename Fn>
bool aborts(Fn fn) {
    std::fflush(nullptr);
    const pid_t pid = fork();
    assert(pid >= 0);
    if (pid == 0) {
        freopen("/dev/null", "w", stderr);  // keep the expected FATAL line out of the test log
        fn();
        _exit(0);
    }
    int st = 0;
    assert(waitpid(pid, &st, 0) == pid);
    return WIFSIGNALED(st) && WTERMSIG(st) == SIGABRT;
}

RouteSpec valid_spec(const char* id) {
    RouteSpec s;
    s.route_id = id;
    s.method = "GET";
    s.path = "/api/status";
    s.required_scope = [](const HttpRequest&, const RequestMeta&) { return scope::kRead; };
    return s;
}
}  // namespace

int main() {
    // Sanity: the same spec is accepted by a child that does not violate anything.
    assert(!aborts([] {
        Router r(kRows, kRowCount);
        r.add(valid_spec("get_status"));
    }));
    // No required_scope -> fatal.
    assert(aborts([] {
        Router r(kRows, kRowCount);
        RouteSpec s = valid_spec("get_status");
        s.required_scope = nullptr;
        r.add(std::move(s));
    }));
    // route_id not in the policy table -> fatal.
    assert(aborts([] {
        Router r(kRows, kRowCount);
        r.add(valid_spec("not_in_policy"));
    }));
    // Unknown scope/step-up predicate or scope name in a table row -> fatal.
    assert(aborts([] {
        LegacyRouteRow row{"GET", "/api/x", "exact", "get_status", "predicate:nope", "no", 2097152ULL, false};
        spec_from_row(row);
    }));
    assert(aborts([] {
        LegacyRouteRow row{"GET", "/api/x", "exact", "get_status", "read", "predicate:nope", 2097152ULL, false};
        spec_from_row(row);
    }));
    assert(aborts([] {
        LegacyRouteRow row{"GET", "/api/x", "exact", "get_status", "superuser", "no", 2097152ULL, false};
        spec_from_row(row);
    }));
    assert(aborts([] {
        LegacyRouteRow row{"GET", "/api/x", "exact", "get_status", "read,", "no", 2097152ULL, false};
        spec_from_row(row);
    }));

    // One RouteSpec, several prefixes (same pointer); compat refused until AuthMode::tokens.
    Router r(kRows, kRowCount);
    const RouteSpec* spec = r.add(valid_spec("get_status"));
    assert(r.mount(spec, "/api", Listener::loopback, false));
    assert(!r.mount(spec, "/api/v1/compat", Listener::tls, true));  // AuthMode::none
    assert(r.mounts().size() == 1);
    r.set_auth_mode(AuthMode::tokens);
    assert(r.mount(spec, "/api/v1/compat", Listener::tls, true));
    assert(r.mounts().size() == 2 && r.mounts()[0].spec == r.mounts()[1].spec && r.mounts()[0].spec == spec);
    return 0;
}
