#pragma once

#include <functional>
#include <string>
#include <sys/types.h>
#include <vector>

namespace openstation {

// M0 / T-7b: replaces the OpenStation block of /vendor/bin/rc_local.sh on existing installs with the
// canonical block (scripts/templates/rc_local_block.sh, embedded at build time as generated/rc_local_block.inc)
// and stops the old watchdog that keeps re-enabling ADB over TCP.

constexpr const char* kRcLocalMigrationId = "rc_local_adb_gate_v1";
constexpr int kRcLocalMaxAttempts = 3;
constexpr int kRcLocalScriptTimeoutSec = 30;
constexpr const char* kRcLocalMarkerStart = "# --- OPENSTATION DAEMON START ---";
constexpr const char* kRcLocalMarkerEnd = "# --- OPENSTATION DAEMON END ---";

// Same shape as station_helpers' ShellResult; station_helpers.cpp is not linked into the unit test,
// so the daemon passes a wrapper around run_shell_with_timeout and the test passes its own runner.
struct RcShellResult {
    int exit_code = -1;
    bool timed_out = false;
    std::string output;
};
using RcShellRunner = std::function<RcShellResult(const std::string& script, int timeout_sec)>;

struct RcLocalEnv {
    // Root of the vendor partition. Compile-time define OPENSTATION_VENDOR_ROOT exists ONLY for the unit-test
    // target; openstationd is built without it and uses "/vendor" (the release check greps for the test root).
    std::string vendor_root;
    std::string data_dir = "/data/local/openstation";
    std::string proc_root = "/proc";
    RcShellRunner shell;
    std::function<bool()> adb_props_set;      // service/persist.adb.tcp.port currently set
    std::function<void()> clear_adb_props;    // clear both properties
    std::function<int(int pid, int sig)> kill_fn;  // default ::kill
    std::function<void(int ms)> sleep_ms;     // default usleep
    int self_pid = 0;                         // default getpid()
    int term_wait_ms = 2000;                  // wait after SIGTERM before re-checking

    RcLocalEnv();  // fills vendor_root / self_pid / default kill_fn and sleep_ms
};

// ---- pure pieces (unit-tested) -----------------------------------------------------------------

// The canonical block (marker lines included, LF, trailing newline).
const std::string& rc_local_block();

// Replaces every OpenStation block of `current` (START..END markers) with `block`, once, at the position of the
// first START. CR characters are dropped. Returns false (out untouched) when there is no complete START..END
// pair (no markers, or START without END).
bool rc_local_replace_block(const std::string& current, const std::string& block, std::string& out);

// Shell script run as root: remount rw, copy `new_text_path` to rc_local.sh.new, `sh -n`, backup (once), owner/mode/
// context on .new, rename, sync, remount ro (3 attempts). Prints RCMIG_RO:<0|1> and RCMIG_OK | RCMIG_FAIL:<step>.
std::string rc_local_migration_script(const std::string& vendor_root, const std::string& new_text_path);

// Decides whether the migration runs on this boot. `attempts` is security.rcLocalMigrationAttempts.
struct RcLocalPlan {
    bool run = false;
    bool exhausted = false;  // 3 attempts used up, nothing to run
    int attempts_after = 0;  // value to persist BEFORE running (a crash during the run still counts)
};
RcLocalPlan rc_local_plan(bool id_recorded, bool upgrade, int attempts);

// Exact cmdline of a watchdog shell: "/system/bin/sh\0/vendor/bin/rc_local.sh\0" or "sh\0/vendor/bin/rc_local.sh\0".
bool rc_local_cmdline_matches(const std::string& raw_cmdline);

// pids (sorted) of matching processes that have no matching descendant (tree by PPid), own pid excluded.
std::vector<int> rc_local_find_guard_leaves(const std::string& proc_root, int self_pid);

// SIGTERM to every leaf, wait term_wait_ms, re-check only those pids. `targeted` = number of leaves signalled.
// Returns false when any target still matches afterwards.
bool rc_local_terminate_guards(const RcLocalEnv& env, int* targeted = nullptr);

// ---- orchestration -----------------------------------------------------------------------------

struct RcLocalOutcome {
    enum class Status { Applied, Skipped, Failed, Exhausted };
    Status status = Status::Failed;
    std::string detail;            // failing step / reason
    bool vendor_rw = false;        // /vendor could not be returned to ro
    bool adb_tcp_residual = false; // old watchdog may still re-enable ADB over TCP until reboot
    bool reboot_hint = false;      // ADB over TCP was enabled: suggest a reboot
    int guards_terminated = 0;

    // The migration needs no further attempts (record rc_local_adb_gate_v1 as applied).
    bool done() const { return status == Status::Applied || status == Status::Skipped; }
};

// One migration attempt (caller persists the attempt counter first, see rc_local_plan).
RcLocalOutcome run_rc_local_migration(const RcLocalEnv& env);

// Attempts exhausted: no run, audit + residual flag only.
RcLocalOutcome rc_local_exhausted(const RcLocalEnv& env);

// Blocking: clears the ADB properties again 30 s and 60 s after the migration (races with the dying watchdog).
void rc_local_reclear_adb(const RcLocalEnv& env);

} // namespace openstation
