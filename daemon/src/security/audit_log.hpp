#pragma once

#include <map>
#include <string>

namespace openstation {

constexpr const char* kAuditLogPath = "/data/local/openstation/audit.log";

// Minimal audit log (T-5): JSON Lines, mode 0600, one event per line. Never throws and
// never logs values the caller did not pass; failures to write are silent (audit must not
// break startup). Rotation/event catalogue come later (T-9, M2b).
//
// Overrides the target file; tests point this at a temp path. Empty string restores the default.
void audit_set_path(const std::string& path);

// Appends {"ts":<unix seconds>,"event":<event>,<fields...>}. Returns true on success.
bool audit_append(const std::string& event, const std::map<std::string, std::string>& fields = {});

} // namespace openstation
