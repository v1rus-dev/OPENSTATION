#pragma once

#include <map>
#include <string>

namespace openstation {

constexpr const char* kAuditLogPath = "/data/local/openstation/audit.log";

// Audit log: JSON Lines, opened O_APPEND|O_CREAT|O_NOFOLLOW with mode 0600, one event per line
// (control characters in values are escaped, so a value cannot forge a second line). Never throws;
// a failed write returns false (audit must not break startup). Callers must never pass secret
// values. M0 events: secrets_corrupt, migration_applied, rc_local_*; the full catalogue is M2b.
//
// Overrides the target file; tests point this at a temp path. Empty string restores the default.
void audit_set_path(const std::string& path);

// Appends {"ts":<unix seconds>,"event":<event>,<fields...>}. Returns true on success.
bool audit_append(const std::string& event, const std::map<std::string, std::string>& fields = {});

} // namespace openstation
