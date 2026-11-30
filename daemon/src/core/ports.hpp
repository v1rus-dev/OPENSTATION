#pragma once

// Ports of the API core (M1: only what M1 needs; IFeedback/IInputEvents/IRandom arrive with M2a).
// Production implementations are thin seams (NoTokenAuthenticator, UnavailableStepUp, PassThroughLimiter,
// NullAuditSink); tests inject fakes.

#include <cstdint>
#include <optional>
#include <string>

#include "api/route_context.hpp"
#include "web/http_ws_server.hpp"

namespace openstation {

class IClock {
public:
    virtual ~IClock() = default;
    virtual int64_t now_ms() const = 0;
};

class IPropertyStore {
public:
    virtual ~IPropertyStore() = default;
    virtual std::string get(const std::string& key, const std::string& def = "") const = 0;
};

// Snapshot behind GET /api/v1/info (AC-17). In M1 tls/spkiSha256/pairing/provisioning are fixed placeholders
// (M2a: real values from cert_manager / pairing manager).
struct StationInfo {
    std::string id;
    std::string name;
    std::string model = "yandexstation_2";
    std::string fw;
    int api_version = 1;
    std::string tls = "initializing";  // initializing | ready
    bool pairing_window_open = false;
    int pairing_clients = 0;
    int pairing_max_clients = 8;
    std::optional<bool> ble_available;  // null until the provisioning stack reports it
    bool ota_repo_trusted = false;
    std::string spki_sha256;  // hex; empty until the certificate exists
};

class IStationInfo {
public:
    virtual ~IStationInfo() = default;
    virtual StationInfo get() const = 0;
};

class IAuthenticator {
public:
    virtual ~IAuthenticator() = default;
    virtual api::AuthContext authenticate(const HttpRequest& req, const api::RequestMeta& meta) = 0;
};

struct StepUpResult {
    enum class Kind { allow, challenge, deny };  // challenge -> 428, deny -> 403 confirmation_rejected
    Kind kind = Kind::deny;
    std::string confirm_id;
    int expires_in_sec = 0;
};

class IStepUpGate {
public:
    virtual ~IStepUpGate() = default;
    virtual StepUpResult check(const api::AuthContext& ctx, const HttpRequest& req, const api::RequestMeta& meta) = 0;
};

class IAuditSink {
public:
    virtual ~IAuditSink() = default;
    virtual void record(const api::AuditEvent& ev) = 0;
};

class IRateLimiter {
public:
    virtual ~IRateLimiter() = default;
    // 0 = allowed; otherwise the number of seconds until the key may retry (-> 429 rate_limited).
    virtual int acquire(const std::string& key) = 0;
};

}  // namespace openstation
