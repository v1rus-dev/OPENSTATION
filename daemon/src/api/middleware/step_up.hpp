#pragma once

#include "core/ports.hpp"

namespace openstation::api {

// M1: no physical confirmation exists yet (M2b). Always denies -> 403 confirmation_rejected. Unreachable in
// production in M1 (needs_step_up routes are reached only by tokens, which do not exist yet; anonymous_local skips it); tests use fakes.
class UnavailableStepUp : public IStepUpGate {
public:
    StepUpResult check(const AuthContext&, const HttpRequest&, const RequestMeta&) override {
        return StepUpResult{StepUpResult::Kind::deny, "", 0};
    }
};

}  // namespace openstation::api
