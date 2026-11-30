#pragma once

#include "core/ports.hpp"

namespace openstation::api {

// M1: no limits (AC-27 limits arrive with M2a). The chain still calls it BEFORE auth so that the order is fixed.
class PassThroughLimiter : public IRateLimiter {
public:
    int acquire(const std::string&) override { return 0; }
};

}  // namespace openstation::api
