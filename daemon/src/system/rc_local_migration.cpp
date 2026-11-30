#include "system/rc_local_migration.hpp"

#include "security/audit_log.hpp"
#include "utils/logger.hpp"

#include <algorithm>
#include <cerrno>
#include <csignal>
#include <cstdio>
#include <dirent.h>
#include <fcntl.h>
#include <fstream>
#include <map>
#include <sstream>
#include <sys/stat.h>
#include <unistd.h>

namespace openstation {

namespace {

#ifdef OPENSTATION_VENDOR_ROOT
constexpr const char* kVendorRoot = OPENSTATION_VENDOR_ROOT;  // unit-test target only
#else
constexpr const char* kVendorRoot = "/vendor";
#endif

// Generated from scripts/templates/rc_local_block.sh by tools/embed_text.py (raw string literal).
const char kEmbeddedBlock[] =
#include "rc_local_block.inc"
;

std::string sh_quote(const std::string& s) {
    std::string out = "'";
    for (char c : s) {
        if (c == '\'') out += "'\\''";
        else out += c;
    }
    out += "'";
    return out;
}

bool read_file(const std::string& path, std::string& out, size_t max_bytes = 1 << 20) {
    std::ifstream f(path, std::ios::binary);
    if (!f) return false;
    std::ostringstream ss;
    ss << f.rdbuf();
    out = ss.str();
    return out.size() <= max_bytes;
}

bool write_file_0600(const std::string& path, const std::string& body) {
    ::unlink(path.c_str());
    int fd = ::open(path.c_str(), O_WRONLY | O_CREAT | O_EXCL | O_NOFOLLOW | O_CLOEXEC, 0600);
    if (fd < 0) return false;
    size_t off = 0;
    while (off < body.size()) {
        ssize_t n = ::write(fd, body.data() + off, body.size() - off);
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) {
            ::close(fd);
            ::unlink(path.c_str());
            return false;
        }
        off += static_cast<size_t>(n);
    }
    ::close(fd);
    return true;
}

bool all_digits(const char* s) {
    if (!*s) return false;
    for (; *s; ++s) {
        if (*s < '0' || *s > '9') return false;
    }
    return true;
}

int read_ppid(const std::string& proc_root, int pid) {
    std::string st;
    if (!read_file(proc_root + "/" + std::to_string(pid) + "/status", st, 64 * 1024)) return -1;
    const auto pos = st.find("PPid:");
    if (pos == std::string::npos) return -1;
    return std::atoi(st.c_str() + pos + 5);
}

bool pid_matches(const std::string& proc_root, int pid) {
    std::string raw;
    return read_file(proc_root + "/" + std::to_string(pid) + "/cmdline", raw, 4096) && rc_local_cmdline_matches(raw);
}

std::string last_tag(const std::string& out, const char* tag) {
    const auto pos = out.rfind(tag);
    if (pos == std::string::npos) return "";
    size_t b = pos + std::char_traits<char>::length(tag);
    size_t e = b;
    while (e < out.size() && out[e] != '\n' && out[e] != '\r' && out[e] != ' ') ++e;
    return out.substr(b, e - b);
}

} // namespace

RcLocalEnv::RcLocalEnv() : vendor_root(kVendorRoot), self_pid(static_cast<int>(::getpid())) {
    kill_fn = [](int pid, int sig) { return ::kill(static_cast<pid_t>(pid), sig); };
    sleep_ms = [](int ms) { ::usleep(static_cast<useconds_t>(ms) * 1000); };
}

const std::string& rc_local_block() {
    static const std::string block = kEmbeddedBlock;
    return block;
}

bool rc_local_replace_block(const std::string& current, const std::string& block, std::string& out) {
    std::string blk = block;
    if (blk.empty() || blk.back() != '\n') blk += '\n';
    std::string res;
    bool in_block = false;
    bool inserted = false;
    size_t pos = 0;
    while (pos < current.size()) {
        size_t nl = current.find('\n', pos);
        std::string line = current.substr(pos, nl == std::string::npos ? std::string::npos : nl - pos);
        pos = nl == std::string::npos ? current.size() : nl + 1;
        line.erase(std::remove(line.begin(), line.end(), '\r'), line.end());
        if (!in_block && line.find(kRcLocalMarkerStart) != std::string::npos) {
            in_block = true;
            if (!inserted) {
                res += blk;
                inserted = true;
            }
            continue;
        }
        if (in_block) {
            if (line.find(kRcLocalMarkerEnd) != std::string::npos) in_block = false;
            continue;
        }
        res += line;
        res += '\n';
    }
    if (!inserted || in_block) return false;  // no block, or START without END: leave the file alone
    out = std::move(res);
    return true;
}

std::string rc_local_migration_script(const std::string& vendor_root, const std::string& new_text_path) {
    const std::string target = vendor_root + "/bin/rc_local.sh";
    std::string s;
    s += "TARGET=" + sh_quote(target) + "\n";
    s += "NEW=" + sh_quote(target + ".new") + "\n";
    s += "BAK=" + sh_quote(target + ".openstation.bak") + "\n";
    s += "SRC=" + sh_quote(new_text_path) + "\n";
    s += R"SH(
restore_ro() {
    n=0
    ro_ok=0
    while [ "$n" -lt 3 ]; do
        if mount -o ro,remount /vendor 2>/dev/null || mount -o remount,ro /vendor 2>/dev/null; then
            ro_ok=1
            break
        fi
        n=$((n+1))
        [ "$n" -lt 3 ] && sleep 1
    done
    echo "RCMIG_RO:$ro_ok"
}
fail() {
    rm -f "$NEW"
    restore_ro
    echo "RCMIG_FAIL:$1"
    exit 1
}
if ! { mount -o rw,remount /vendor 2>/dev/null || mount -o remount,rw /vendor 2>/dev/null; }; then
    echo "RCMIG_FAIL:remount_rw"
    exit 1
fi
cp "$SRC" "$NEW" || fail copy
sh -n "$NEW" || fail syntax
if [ ! -e "$BAK" ]; then
    { cp -p "$TARGET" "$BAK" 2>/dev/null || cp "$TARGET" "$BAK"; } || fail backup
fi
chown root:shell "$NEW" 2>/dev/null || true
chmod 755 "$NEW" || fail chmod
restorecon "$NEW" 2>/dev/null || true
mv -f "$NEW" "$TARGET" || fail rename
sync
restore_ro
echo RCMIG_OK
)SH";
    return s;
}

RcLocalPlan rc_local_plan(bool id_recorded, bool upgrade, int attempts) {
    RcLocalPlan p;
    p.attempts_after = attempts;
    if (id_recorded) return p;
    // A new upgrade starts a fresh cycle; on later boots only a pending (already attempted) migration runs.
    // With no attempts and no upgrade the id is recorded without running (fresh install, same version).
    const int base = upgrade ? 0 : attempts;
    if (!upgrade && attempts <= 0) return p;
    p.attempts_after = base;
    if (base >= kRcLocalMaxAttempts) {
        p.exhausted = true;
        return p;
    }
    p.run = true;
    p.attempts_after = base + 1;
    return p;
}

bool rc_local_cmdline_matches(const std::string& raw) {
    static const std::string kFull = std::string("/system/bin/sh") + '\0' + "/vendor/bin/rc_local.sh" + '\0';
    static const std::string kShort = std::string("sh") + '\0' + "/vendor/bin/rc_local.sh" + '\0';
    return raw == kFull || raw == kShort;
}

std::vector<int> rc_local_find_guard_leaves(const std::string& proc_root, int self_pid) {
    std::map<int, int> ppid_of;  // matching pid -> ppid
    DIR* d = ::opendir(proc_root.c_str());
    if (!d) return {};
    while (const dirent* e = ::readdir(d)) {
        if (!all_digits(e->d_name)) continue;
        const int pid = std::atoi(e->d_name);
        if (pid == self_pid || pid <= 0) continue;
        if (!pid_matches(proc_root, pid)) continue;
        ppid_of[pid] = read_ppid(proc_root, pid);
    }
    ::closedir(d);
    std::vector<int> leaves;
    for (const auto& kv : ppid_of) {
        bool has_matching_child = false;
        for (const auto& other : ppid_of) {
            if (other.second == kv.first) {
                has_matching_child = true;
                break;
            }
        }
        if (!has_matching_child) leaves.push_back(kv.first);
    }
    return leaves;  // std::map iteration order: sorted by pid
}

bool rc_local_terminate_guards(const RcLocalEnv& env, int* targeted) {
    const std::vector<int> leaves = rc_local_find_guard_leaves(env.proc_root, env.self_pid);
    if (targeted) *targeted = static_cast<int>(leaves.size());
    if (leaves.empty()) return true;
    for (int pid : leaves) {
        if (env.kill_fn(pid, SIGTERM) != 0 && errno != ESRCH) {
            LOGW("RcLocal", "SIGTERM to old rc_local watchdog %d failed (errno %d)", pid, errno);
        }
    }
    const int step_ms = 100;
    const int steps = std::max(1, env.term_wait_ms / step_ms);
    for (int i = 0; i <= steps; ++i) {
        bool alive = false;
        for (int pid : leaves) {
            if (pid_matches(env.proc_root, pid)) alive = true;
        }
        if (!alive) return true;
        if (i < steps) env.sleep_ms(step_ms);
    }
    return false;
}

namespace {
RcLocalOutcome finish_failed(bool props_before, std::string step, bool ro_failed) {
    RcLocalOutcome o;
    o.status = RcLocalOutcome::Status::Failed;
    o.detail = std::move(step);
    o.vendor_rw = ro_failed;
    o.adb_tcp_residual = props_before;
    o.reboot_hint = props_before;
    audit_append("rc_local_migration_failed", {{"step", o.detail}});
    LOGE("RcLocal", "rc_local migration failed at step '%s'", o.detail.c_str());
    if (ro_failed) {
        audit_append("vendor_left_rw", {{"context", "rc_local_migration"}});
        LOGE("RcLocal", "/vendor could not be remounted read-only");
    }
    if (props_before) audit_append("adb_tcp_residual", {{"reason", "migration_failed"}});
    return o;
}
} // namespace

RcLocalOutcome run_rc_local_migration(const RcLocalEnv& env) {
    const bool props_before = env.adb_props_set ? env.adb_props_set() : false;
    const std::string target = env.vendor_root + "/bin/rc_local.sh";

    std::string current;
    if (!read_file(target, current)) return finish_failed(props_before, "read", false);

    std::string next;
    if (!rc_local_replace_block(current, rc_local_block(), next)) {
        RcLocalOutcome o;
        o.status = RcLocalOutcome::Status::Skipped;
        o.detail = "no_markers";
        o.adb_tcp_residual = props_before;
        o.reboot_hint = props_before;
        audit_append("rc_local_migration_skipped", {{"reason", o.detail}});
        LOGW("RcLocal", "rc_local.sh has no OpenStation block; migration skipped");
        if (props_before) audit_append("adb_tcp_residual", {{"reason", "migration_skipped"}});
        return o;
    }

    // rc_local_replace_block drops CRs, so a CRLF file counts as changed and is rewritten with LF.
    bool ro_failed = false;
    const bool unchanged = (next == current);
    if (!unchanged) {
        const std::string tmp = env.data_dir + "/rc_local.sh.migrate.tmp";
        if (!write_file_0600(tmp, next)) return finish_failed(props_before, "write_tmp", false);
        RcShellResult sr = env.shell ? env.shell(rc_local_migration_script(env.vendor_root, tmp), kRcLocalScriptTimeoutSec)
                                     : RcShellResult{};
        ::unlink(tmp.c_str());
        ro_failed = last_tag(sr.output, "RCMIG_RO:") == "0";
        if (sr.output.find("RCMIG_OK") == std::string::npos) {
            std::string step = last_tag(sr.output, "RCMIG_FAIL:");
            if (step.empty()) step = sr.timed_out ? "timeout" : "no_result";
            return finish_failed(props_before, step, ro_failed);
        }
        if (ro_failed) {
            audit_append("vendor_left_rw", {{"context", "rc_local_migration"}});
            LOGE("RcLocal", "/vendor could not be remounted read-only after the rc_local migration");
        }
    }

    RcLocalOutcome o;
    o.status = RcLocalOutcome::Status::Applied;
    o.vendor_rw = ro_failed;
    o.reboot_hint = props_before;
    // M-1: the old watchdog keeps running until reboot and would re-enable ADB over TCP every 10 s.
    const bool killed = rc_local_terminate_guards(env, &o.guards_terminated);
    if (env.clear_adb_props) env.clear_adb_props();
    o.adb_tcp_residual = !killed;
    audit_append("rc_local_migration_applied", {{"unchanged", unchanged ? "yes" : "no"},
                                                {"guards_terminated", std::to_string(o.guards_terminated)},
                                                {"guards_left", killed ? "no" : "yes"}});
    if (!killed) {
        o.detail = "guard_alive";
        audit_append("adb_tcp_residual", {{"reason", "guard_not_terminated"}});
        LOGW("RcLocal", "old rc_local watchdog did not exit after SIGTERM; ADB over TCP may return until reboot");
    }
    LOGI("RcLocal", "rc_local migration applied (unchanged=%d, guards terminated=%d)", unchanged ? 1 : 0, o.guards_terminated);
    return o;
}

RcLocalOutcome rc_local_exhausted(const RcLocalEnv& env) {
    const bool props_before = env.adb_props_set ? env.adb_props_set() : false;
    RcLocalOutcome o;
    o.status = RcLocalOutcome::Status::Exhausted;
    o.detail = "attempts_exhausted";
    o.adb_tcp_residual = props_before;
    o.reboot_hint = props_before;
    audit_append("rc_local_migration_failed", {{"step", o.detail}});
    if (props_before) audit_append("adb_tcp_residual", {{"reason", "migration_attempts_exhausted"}});
    return o;
}

void rc_local_reclear_adb(const RcLocalEnv& env) {
    for (int delay_sec : {30, 30}) {  // 30 s and 60 s after the migration
        env.sleep_ms(delay_sec * 1000);
        if (env.clear_adb_props) env.clear_adb_props();
    }
}

} // namespace openstation
