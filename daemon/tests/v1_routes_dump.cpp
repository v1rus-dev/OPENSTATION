// Host tool (not a test): prints the /api/v1 routes the daemon registers as JSON [{"method","path"}], sorted,
// without /api/v1/compat/*. tools/openapi/openapi_routes_test.py compares it with docs/api/openapi-v1.yaml.
#include <algorithm>
#include <cstdio>
#include <sstream>
#include <string>
#include <utility>
#include <vector>

#include "api/router.hpp"
#include "api/v1/info_routes.hpp"

using namespace openstation;

namespace {
struct NoInfo : IStationInfo {
    StationInfo get() const override { return {}; }
};
}  // namespace

int main() {
    NoInfo info;
    api::Router router(nullptr, 0);
    api::v1::register_v1_info_routes(router, info);  // every later M2a route file registers here too

    std::vector<std::pair<std::string, std::string>> routes;
    for (const std::string& line : router.list_routes()) {
        std::istringstream in(line);
        std::string method, path;
        in >> method >> path;
        if (path.rfind("/api/v1/", 0) != 0 || path.rfind("/api/v1/compat/", 0) == 0) continue;
        routes.emplace_back(method, path);
    }
    std::sort(routes.begin(), routes.end());
    std::printf("[");
    for (size_t i = 0; i < routes.size(); ++i) {
        std::printf("%s{\"method\":\"%s\",\"path\":\"%s\"}", i ? "," : "", routes[i].first.c_str(), routes[i].second.c_str());
    }
    std::printf("]\n");
    return 0;
}
