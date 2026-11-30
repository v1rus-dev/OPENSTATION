#pragma once

#include "core/ports.hpp"

namespace openstation::api {

// M1: nothing is recorded in production (full audit: M2b/AC-33; an audit.log write per loopback 403 would only
// wear the flash without a consumer). Tests inject a recording sink.
class NullAuditSink : public IAuditSink {
public:
    void record(const AuditEvent&) override {}
};

}  // namespace openstation::api
