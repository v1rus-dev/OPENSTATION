#include "security/audit_log.hpp"
#include "utils/json_min.hpp"

#include <cerrno>
#include <ctime>
#include <fcntl.h>
#include <mutex>
#include <sys/stat.h>
#include <unistd.h>

namespace openstation {

namespace {
std::mutex g_mu;
std::string g_path;
}

void audit_set_path(const std::string& path) {
    std::lock_guard<std::mutex> lk(g_mu);
    g_path = path;
}

bool audit_append(const std::string& event, const std::map<std::string, std::string>& fields) {
    json::Value line = json::Value::make_obj();
    line["ts"] = json::Value::make_int(static_cast<int64_t>(::time(nullptr)));
    line["event"] = json::Value::make_str(event);
    for (const auto& kv : fields) {
        if (kv.first == "ts" || kv.first == "event") continue;
        line[kv.first] = json::Value::make_str(kv.second);
    }
    const std::string body = line.dump() + "\n";  // dump() escapes control chars: one line per event

    std::lock_guard<std::mutex> lk(g_mu);
    const std::string& path = g_path.empty() ? std::string(kAuditLogPath) : g_path;
    int fd = ::open(path.c_str(), O_WRONLY | O_CREAT | O_APPEND, 0600);
    if (fd < 0) return false;
    ::fchmod(fd, 0600);
    bool ok = ::write(fd, body.data(), body.size()) == static_cast<ssize_t>(body.size());
    ::close(fd);
    return ok;
}

} // namespace openstation
