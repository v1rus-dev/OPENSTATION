#pragma once

#include "api/router.hpp"
#include "core/ports.hpp"

namespace openstation::api::v1 {

// GET /api/v1/info (AC-17): public (explicit scope kNone), on the loopback listener in M1.
// `info` must outlive the router. Host-buildable (v1_routes_dump registers the same routes).
void register_v1_info_routes(Router& router, const IStationInfo& info);

}  // namespace openstation::api::v1
