#pragma once

// Per-token limiter slot of the chain (step after needs_step_up, before step_up). M1 uses PassThroughLimiter.
#include "api/middleware/rate_limit_ip.hpp"
