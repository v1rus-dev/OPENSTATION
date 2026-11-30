// T-7b: rc_local migration (replacement script under /bin/sh with stubbed mount/chown/restorecon/sleep,
// process search on a fake /proc, attempt planning). No station_helpers: the shell runner is injected.
#include "system/rc_local_migration.hpp"

#include "security/audit_log.hpp"
#include "utils/json_min.hpp"

#include <algorithm>
#include <cassert>
#include <cstdio>
#include <cstdlib>
#include <filesystem>
#include <fstream>
#include <map>
#include <set>
#include <sstream>
#include <string>
#include <sys/stat.h>
#include <sys/wait.h>
#include <unistd.h>
#include <vector>

using namespace openstation;
namespace fs = std::filesystem;

namespace {

std::string slurp(const std::string& p) {
    std::ifstream f(p, std::ios::binary);
    std::ostringstream ss;
    ss << f.rdbuf();
    return ss.str();
}
void put(const std::string& p, const std::string& body) {
    fs::create_directories(fs::path(p).parent_path());
    std::ofstream(p, std::ios::binary) << body;
}
bool exists(const std::string& p) { return fs::exists(p); }
unsigned mode_of(const std::string& p) {
    struct stat st {};
    assert(::stat(p.c_str(), &st) == 0);
    return st.st_mode & 07777;
}
size_t count(const std::string& hay, const std::string& needle) {
    size_t n = 0;
    for (size_t pos = hay.find(needle); pos != std::string::npos; pos = hay.find(needle, pos + 1)) ++n;
    return n;
}
std::vector<std::string> audit_events(const std::string& path) {
    std::vector<std::string> out;
    std::ifstream f(path);
    std::string l;
    while (std::getline(f, l)) {
        json::Value v;
        assert(json::Parser::parse(l, v) && v.is_obj());
        out.push_back(v.get("event")->as_str());
    }
    return out;
}
bool has_event(const std::string& path, const std::string& ev) {
    auto e = audit_events(path);
    return std::find(e.begin(), e.end(), ev) != e.end();
}

const char* kOldBlock =
    "# --- OPENSTATION DAEMON START ---\n"
    "(\n  while true; do ensure_adb_props_and_gadget; sleep 10; done\n) &\n"
    "# --- OPENSTATION DAEMON END ---\n";

std::string vendor_file(const std::string& vendor) { return vendor + "/bin/rc_local.sh"; }

std::string make_rc(const std::string& pre, const std::string& post, const std::string& block = kOldBlock) {
    return pre + block + post;
}

// Runs the generated script through /bin/sh with function stubs for the commands that need root.
struct StubShell {
    std::string state;         // directory with stub state and call log
    int ro_fails = 0;          // number of failing ro remount ATTEMPTS
    bool rw_fails = false;
    int runs = 0;

    RcShellResult operator()(const std::string& script, int /*timeout*/) {
        ++runs;
        fs::create_directories(state);
        std::remove((state + "/ro_attempt").c_str());
        std::string pre;
        pre += "LOG='" + state + "/calls.log'\nST='" + state + "'\nRO_FAILS=" + std::to_string(ro_fails) + "\n";
        pre += std::string("RW_FAILS=") + (rw_fails ? "1" : "0") + "\n";
        pre += R"SH(
mount() {
    echo "mount $*" >> "$LOG"
    case "$2" in
        rw,remount|remount,rw) [ "$RW_FAILS" = 1 ] && return 1; return 0 ;;
        ro,remount)
            _a=$(cat "$ST/ro_attempt" 2>/dev/null || echo 0); _a=$((_a+1)); echo $_a > "$ST/ro_attempt"  # _a: must not clobber the script's variables
            [ "$_a" -le "$RO_FAILS" ] && return 1; return 0 ;;
        remount,ro)
            _a=$(cat "$ST/ro_attempt" 2>/dev/null || echo 0)
            [ "$_a" -le "$RO_FAILS" ] && return 1; return 0 ;;
    esac
}
chown() { echo "chown $*" >> "$LOG"; }
restorecon() { echo "restorecon $*" >> "$LOG"; }
sleep() { echo "sleep $*" >> "$LOG"; }
chmod() { echo "chmod $*" >> "$LOG"; command chmod "$@"; }
mv() { echo "mv $*" >> "$LOG"; command mv "$@"; }
sync() { echo "sync" >> "$LOG"; }
)SH";
        const std::string file = state + "/script.sh";
        put(file, pre + script);
        std::string out;
        FILE* p = ::popen(("/bin/sh '" + file + "' 2>&1").c_str(), "r");
        assert(p);
        char buf[512];
        while (size_t n = fread(buf, 1, sizeof buf, p)) out.append(buf, n);
        const int st = ::pclose(p);
        RcShellResult r;
        r.exit_code = WIFEXITED(st) ? WEXITSTATUS(st) : -1;
        r.output = out;
        return r;
    }
    std::string log() const { return slurp(state + "/calls.log"); }
};

struct Rig {
    std::string root;
    std::string vendor;
    std::string data;
    std::string audit;
    StubShell shell;
    int props_set = 0;     // simulated ADB TCP properties
    int clears = 0;
    RcLocalEnv env;

    Rig(const std::string& root_dir, bool props) : root(root_dir), props_set(props ? 1 : 0) {
        vendor = env.vendor_root;  // compile-time test root
        fs::remove_all(vendor);
        data = root + "/data";
        fs::create_directories(data);
        fs::create_directories(vendor + "/bin");
        audit = root + "/audit.log";
        std::remove(audit.c_str());
        audit_set_path(audit);
        shell.state = root + "/stub";
        env.data_dir = data;
        env.proc_root = root + "/proc";
        fs::create_directories(env.proc_root);
        env.shell = [this](const std::string& s, int t) { return shell(s, t); };
        env.adb_props_set = [this] { return props_set != 0; };
        env.clear_adb_props = [this] { ++clears; props_set = 0; };
        env.sleep_ms = [](int) {};
        env.self_pid = 4242;
    }
    std::string rc() const { return slurp(vendor_file(vendor)); }
};

void make_proc(const std::string& proc, int pid, int ppid, const std::string& cmdline) {
    put(proc + "/" + std::to_string(pid) + "/cmdline", cmdline);
    put(proc + "/" + std::to_string(pid) + "/status", "Name:\tsh\nPPid:\t" + std::to_string(ppid) + "\n");
}
const std::string kFull = std::string("/system/bin/sh") + '\0' + "/vendor/bin/rc_local.sh" + '\0';
const std::string kShort = std::string("sh") + '\0' + "/vendor/bin/rc_local.sh" + '\0';

} // namespace

int main() {
    char t[] = "/tmp/rc_local_migration_test_XXXXXX";
    assert(mkdtemp(t));
    const std::string root = t;

    // ---- the vendor root is the compile-time test root, never "/vendor" ----
    {
        RcLocalEnv e;
        assert(e.vendor_root.find("openstation-test-vendor") != std::string::npos);
    }

    // ---- embedded block ----
    {
        const std::string& b = rc_local_block();
        assert(b.rfind(kRcLocalMarkerStart, 0) == 0);
        assert(b.size() > 200 && b.back() == '\n');
        assert(b.find(kRcLocalMarkerEnd) != std::string::npos);
        assert(b.find("if [ -f /data/local/openstation/adb_tcp_enabled ]; then") != std::string::npos);
        assert(b.find('\r') == std::string::npos);
    }

    // ---- rc_local_replace_block ----
    {
        std::string out;
        const std::string blk = "# --- OPENSTATION DAEMON START ---\nNEW\n# --- OPENSTATION DAEMON END ---\n";
        assert(rc_local_replace_block(make_rc("a\n", "b\n"), blk, out));
        assert(out == "a\n" + blk + "b\n");
        // CRLF input is normalized, markers may carry a CR
        assert(rc_local_replace_block("a\r\n# --- OPENSTATION DAEMON START ---\r\nOLD\r\n# --- OPENSTATION DAEMON END ---\r\nb\r\n", blk, out));
        assert(out == "a\n" + blk + "b\n");
        // two old blocks collapse into one (at the first position)
        assert(rc_local_replace_block(make_rc("a\n", "m\n" + std::string(kOldBlock) + "z\n"), blk, out));
        assert(out == "a\n" + blk + "m\nz\n");
        assert(count(out, "DAEMON START") == 1);
        // idempotent
        std::string again;
        assert(rc_local_replace_block(out, blk, again) && again == out);
        // no markers / START without END: refused, out untouched
        out = "untouched";
        assert(!rc_local_replace_block("echo hi\nexit 0\n", blk, out) && out == "untouched");
        assert(!rc_local_replace_block("x\n# --- OPENSTATION DAEMON START ---\nstill running\n", blk, out) && out == "untouched");
        assert(!rc_local_replace_block("", blk, out));
        // a stray END before START is kept as a plain line
        assert(rc_local_replace_block("# --- OPENSTATION DAEMON END ---\n" + std::string(kOldBlock), blk, out));
        assert(out == "# --- OPENSTATION DAEMON END ---\n" + blk);
    }

    // ---- script run: block replaced ----
    {
        Rig r(root + "/c1", /*props=*/true);
        put(vendor_file(r.vendor), make_rc("#!/system/bin/sh\necho vendor-start\n", "exit 0\n"));
        const std::string orig = r.rc();
        auto o = run_rc_local_migration(r.env);
        assert(o.status == RcLocalOutcome::Status::Applied && o.done());
        assert(!o.vendor_rw && !o.adb_tcp_residual);
        assert(o.reboot_hint);  // ADB TCP properties were set before
        const std::string now = r.rc();
        assert(now.rfind("#!/system/bin/sh\necho vendor-start\n", 0) == 0);
        assert(now.find(rc_local_block()) != std::string::npos);
        assert(now.find("while true; do ensure_adb_props_and_gadget; sleep 10; done\n) &\n# --- OPENSTATION DAEMON END ---\nexit 0") == std::string::npos);
        assert(now.size() >= rc_local_block().size());
        assert(now.substr(now.size() - 7) == "exit 0\n");
        assert(count(now, "DAEMON START") == 1);
        // backup keeps the original; .new and the temp file are gone; mode 755
        assert(slurp(vendor_file(r.vendor) + ".openstation.bak") == orig);
        assert(!exists(vendor_file(r.vendor) + ".new"));
        assert(!exists(r.data + "/rc_local.sh.migrate.tmp"));
        assert(mode_of(vendor_file(r.vendor)) == 0755);
        // order: rw remount, chown/chmod/restorecon on .new BEFORE mv, ro remount after mv
        const std::string log = r.shell.log();
        const auto rw = log.find("mount -o rw,remount /vendor");
        const auto chown_p = log.find("chown root:shell " + vendor_file(r.vendor) + ".new");
        const auto chmod_p = log.find("chmod 755 " + vendor_file(r.vendor) + ".new");
        const auto rest_p = log.find("restorecon " + vendor_file(r.vendor) + ".new");
        const auto mv_p = log.find("mv -f " + vendor_file(r.vendor) + ".new " + vendor_file(r.vendor));
        const auto ro = log.find("mount -o ro,remount /vendor");
        assert(rw != std::string::npos && chown_p != std::string::npos && chmod_p != std::string::npos);
        assert(rest_p != std::string::npos && mv_p != std::string::npos && ro != std::string::npos);
        assert(rw < chown_p && chown_p < mv_p && chmod_p < mv_p && rest_p < mv_p && mv_p < ro);
        // properties cleared once
        assert(r.clears == 1 && r.props_set == 0);
        assert(has_event(r.audit, "rc_local_migration_applied"));
        assert(!has_event(r.audit, "vendor_left_rw") && !has_event(r.audit, "rc_local_migration_failed"));

        // idempotent: a second run changes nothing, does not run the script and keeps the backup untouched
        const int runs_before = r.shell.runs;
        auto o2 = run_rc_local_migration(r.env);
        assert(o2.status == RcLocalOutcome::Status::Applied);
        assert(r.shell.runs == runs_before);
        assert(r.rc() == now);
        assert(slurp(vendor_file(r.vendor) + ".openstation.bak") == orig);
    }

    // ---- backup is never overwritten ----
    {
        Rig r(root + "/c2", false);
        put(vendor_file(r.vendor), make_rc("echo one\n", "exit 0\n"));
        put(vendor_file(r.vendor) + ".openstation.bak", "ORIGINAL-VENDOR-SCRIPT\n");
        auto o = run_rc_local_migration(r.env);
        assert(o.done());
        assert(slurp(vendor_file(r.vendor) + ".openstation.bak") == "ORIGINAL-VENDOR-SCRIPT\n");
        assert(!o.reboot_hint);  // ADB TCP was not enabled: no reboot hint
    }

    // ---- sh -n failure: restored, no changes, not done ----
    {
        Rig r(root + "/c3", true);
        put(vendor_file(r.vendor), make_rc("if [ ; then\n", "exit 0\n"));  // broken part outside the block
        const std::string orig = r.rc();
        auto o = run_rc_local_migration(r.env);
        assert(o.status == RcLocalOutcome::Status::Failed && !o.done());
        assert(o.detail == "syntax");
        assert(r.rc() == orig);
        assert(!exists(vendor_file(r.vendor) + ".new"));
        assert(!exists(vendor_file(r.vendor) + ".openstation.bak"));
        assert(r.shell.log().find("mount -o ro,remount /vendor") != std::string::npos);  // ro restored
        assert(r.shell.log().find("mv -f") == std::string::npos);  // never renamed
        assert(o.adb_tcp_residual && o.reboot_hint);                // props were set before
        assert(r.props_set == 1 && r.clears == 0);                  // nothing cleared on failure
        assert(has_event(r.audit, "rc_local_migration_failed") && has_event(r.audit, "adb_tcp_residual"));
        assert(!has_event(r.audit, "rc_local_migration_applied"));
    }

    // ---- no markers: no-op + audit; residual only when ADB props were set ----
    {
        Rig r(root + "/c4", true);
        put(vendor_file(r.vendor), "#!/system/bin/sh\nexit 0\n");
        auto o = run_rc_local_migration(r.env);
        assert(o.status == RcLocalOutcome::Status::Skipped && o.done());
        assert(r.rc() == "#!/system/bin/sh\nexit 0\n");
        assert(r.shell.runs == 0);
        assert(o.adb_tcp_residual && o.reboot_hint);
        assert(has_event(r.audit, "rc_local_migration_skipped"));
        Rig r2(root + "/c4b", false);
        put(vendor_file(r2.vendor), "exit 0\n");
        auto o2 = run_rc_local_migration(r2.env);
        assert(o2.status == RcLocalOutcome::Status::Skipped && !o2.adb_tcp_residual && !o2.reboot_hint);
    }

    // ---- unreadable rc_local.sh ----
    {
        Rig r(root + "/c5", false);
        auto o = run_rc_local_migration(r.env);
        assert(o.status == RcLocalOutcome::Status::Failed && o.detail == "read" && !o.done());
        assert(r.shell.runs == 0);
    }

    // ---- remount rw fails: nothing touched ----
    {
        Rig r(root + "/c6", false);
        put(vendor_file(r.vendor), make_rc("a\n", "b\n"));
        const std::string orig = r.rc();
        r.shell.rw_fails = true;
        auto o = run_rc_local_migration(r.env);
        assert(o.status == RcLocalOutcome::Status::Failed && o.detail == "remount_rw");
        assert(r.rc() == orig && !exists(vendor_file(r.vendor) + ".new"));
    }

    // ---- ro repair: 1 and 2 failed attempts -> success; 3 -> vendor_left_rw ----
    for (int fails = 0; fails <= 3; ++fails) {
        Rig r(root + "/ro" + std::to_string(fails), false);
        put(vendor_file(r.vendor), make_rc("a\n", "exit 0\n"));
        r.shell.ro_fails = fails;
        auto o = run_rc_local_migration(r.env);
        // the file is replaced in every case; only the remount outcome differs
        assert(o.status == RcLocalOutcome::Status::Applied);
        assert(r.rc().find(rc_local_block()) != std::string::npos);
        const std::string log = r.shell.log();
        if (fails < 3) {
            assert(!o.vendor_rw);
            assert(!has_event(r.audit, "vendor_left_rw"));
            assert(count(log, "mount -o ro,remount /vendor") == static_cast<size_t>(fails + 1));
            assert(count(log, "sleep 1") == static_cast<size_t>(fails));  // 1 s pause between attempts
        } else {
            assert(o.vendor_rw);
            assert(has_event(r.audit, "vendor_left_rw"));
            assert(count(log, "mount -o ro,remount /vendor") == 3);  // exactly 3 attempts
        }
    }
    // ro cannot be restored after a failed step either
    {
        Rig r(root + "/ro_fail_step", false);
        put(vendor_file(r.vendor), make_rc("if [ ; then\n", "exit 0\n"));
        r.shell.ro_fails = 3;
        auto o = run_rc_local_migration(r.env);
        assert(o.status == RcLocalOutcome::Status::Failed && o.vendor_rw);
        assert(has_event(r.audit, "vendor_left_rw") && has_event(r.audit, "rc_local_migration_failed"));
    }

    // ---- shell timeout / no result ----
    {
        Rig r(root + "/c7", false);
        put(vendor_file(r.vendor), make_rc("a\n", "b\n"));
        r.env.shell = [](const std::string&, int timeout) {
            assert(timeout == kRcLocalScriptTimeoutSec);
            RcShellResult x;
            x.timed_out = true;
            return x;
        };
        auto o = run_rc_local_migration(r.env);
        assert(o.status == RcLocalOutcome::Status::Failed && o.detail == "timeout");
        assert(!exists(r.data + "/rc_local.sh.migrate.tmp"));
    }

    // ---- attempt planning (limit of 3) ----
    {
        auto p = rc_local_plan(false, true, 0);          // upgrade: first attempt
        assert(p.run && !p.exhausted && p.attempts_after == 1);
        p = rc_local_plan(false, false, 1);               // later boot, pending
        assert(p.run && p.attempts_after == 2);
        p = rc_local_plan(false, false, 2);
        assert(p.run && p.attempts_after == 3);
        p = rc_local_plan(false, false, 3);               // exhausted
        assert(!p.run && p.exhausted && p.attempts_after == 3);
        p = rc_local_plan(false, true, 3);                // a new upgrade starts a fresh cycle
        assert(p.run && p.attempts_after == 1);
        p = rc_local_plan(false, false, 0);               // fresh install / same version: nothing to run
        assert(!p.run && !p.exhausted);
        p = rc_local_plan(true, true, 0);                 // already recorded
        assert(!p.run && !p.exhausted);
        p = rc_local_plan(true, false, 2);
        assert(!p.run);
        Rig r(root + "/c8", true);
        auto o = rc_local_exhausted(r.env);
        assert(o.status == RcLocalOutcome::Status::Exhausted && !o.done());
        assert(o.adb_tcp_residual && o.reboot_hint);
        assert(has_event(r.audit, "rc_local_migration_failed"));
        Rig r2(root + "/c8b", false);
        assert(!rc_local_exhausted(r2.env).adb_tcp_residual);
    }

    // ---- cmdline matching ----
    {
        assert(rc_local_cmdline_matches(kFull) && rc_local_cmdline_matches(kShort));
        assert(!rc_local_cmdline_matches("sh"));
        assert(!rc_local_cmdline_matches(std::string("/system/bin/sh") + '\0' + "/vendor/bin/other.sh" + '\0'));
        assert(!rc_local_cmdline_matches(std::string("/system/bin/sh") + '\0' + "/vendor/bin/rc_local.sh"));  // no trailing NUL
        assert(!rc_local_cmdline_matches(std::string("/system/bin/sh") + '\0' + "-c" + '\0' + "/vendor/bin/rc_local.sh" + '\0'));
        assert(!rc_local_cmdline_matches("openstationd"));
    }

    // ---- process search / termination on a fake /proc ----
    auto killer = [](const std::string& proc, std::vector<int>* sent, bool actually_exit) {
        return [proc, sent, actually_exit](int pid, int sig) {
            assert(sig == 15);
            sent->push_back(pid);
            if (actually_exit) fs::remove_all(proc + "/" + std::to_string(pid));
            return 0;
        };
    };
    {   // scenario A: top-level shell alive with a watchdog child -> only the child is killed
        Rig r(root + "/pa", true);
        const std::string proc = r.env.proc_root;
        make_proc(proc, 1, 0, std::string("/init") + '\0');
        make_proc(proc, 100, 1, kFull);          // top-level rc_local shell (parent = init)
        make_proc(proc, 101, 100, kShort);       // forked watchdog subshell (same cmdline as the parent)
        make_proc(proc, 200, 1, std::string("com.other") + '\0');
        make_proc(proc, 300, 1, std::string("/system/bin/sh") + '\0' + "/vendor/bin/other.sh" + '\0');
        assert((rc_local_find_guard_leaves(proc, 4242) == std::vector<int>{101}));
        std::vector<int> sent;
        r.env.kill_fn = killer(proc, &sent, true);
        int targeted = 0;
        assert(rc_local_terminate_guards(r.env, &targeted));
        assert(targeted == 1 && sent == std::vector<int>{101});
        assert(exists(proc + "/100") && exists(proc + "/200") && exists(proc + "/300"));  // others untouched
    }
    {   // scenario B: top-level shell already gone, the watchdog was adopted by init (PPid=1) -> killed
        Rig r(root + "/pb", true);
        const std::string proc = r.env.proc_root;
        make_proc(proc, 1, 0, std::string("/init") + '\0');
        make_proc(proc, 101, 1, kFull);
        assert((rc_local_find_guard_leaves(proc, 4242) == std::vector<int>{101}));
        std::vector<int> sent;
        r.env.kill_fn = killer(proc, &sent, true);
        assert(rc_local_terminate_guards(r.env));
        assert(sent == std::vector<int>{101});
    }
    {   // scenario C: two nested levels -> only the leaf
        Rig r(root + "/pc", true);
        const std::string proc = r.env.proc_root;
        make_proc(proc, 100, 1, kFull);
        make_proc(proc, 101, 100, kShort);
        make_proc(proc, 102, 101, kShort);
        assert((rc_local_find_guard_leaves(proc, 4242) == std::vector<int>{102}));
        std::vector<int> sent;
        r.env.kill_fn = killer(proc, &sent, true);
        assert(rc_local_terminate_guards(r.env));
        assert(sent == std::vector<int>{102});
    }
    {   // own pid is excluded even when it matches; two sibling watchdogs are both leaves
        Rig r(root + "/pd", true);
        const std::string proc = r.env.proc_root;
        make_proc(proc, 4242, 1, kFull);
        make_proc(proc, 101, 1, kFull);
        make_proc(proc, 103, 1, kShort);
        assert((rc_local_find_guard_leaves(proc, 4242) == std::vector<int>{101, 103}));
        assert(rc_local_find_guard_leaves(root + "/no-such-proc", 4242).empty());
    }
    {   // the watchdog ignores SIGTERM -> re-check fails after the wait (and the wait is bounded)
        Rig r(root + "/pe", true);
        const std::string proc = r.env.proc_root;
        make_proc(proc, 101, 1, kFull);
        std::vector<int> sent;
        int slept_ms = 0;
        r.env.kill_fn = killer(proc, &sent, false);
        r.env.sleep_ms = [&](int ms) { slept_ms += ms; };
        assert(!rc_local_terminate_guards(r.env));
        assert(sent == std::vector<int>{101});
        assert(slept_ms == r.env.term_wait_ms);
    }
    {   // nothing running: success, nothing signalled
        Rig r(root + "/pf", true);
        std::vector<int> sent;
        r.env.kill_fn = killer(r.env.proc_root, &sent, true);
        int targeted = -1;
        assert(rc_local_terminate_guards(r.env, &targeted) && targeted == 0 && sent.empty());
    }

    // ---- full migration with a surviving watchdog -> residual ----
    {
        Rig r(root + "/pg", true);
        put(vendor_file(r.vendor), make_rc("a\n", "exit 0\n"));
        const std::string proc = r.env.proc_root;
        make_proc(proc, 101, 1, kFull);
        std::vector<int> sent;
        r.env.kill_fn = killer(proc, &sent, false);
        auto o = run_rc_local_migration(r.env);
        assert(o.status == RcLocalOutcome::Status::Applied && o.done());
        assert(o.adb_tcp_residual && o.detail == "guard_alive" && o.guards_terminated == 1);
        assert(r.clears == 1);  // properties are cleared anyway
        assert(has_event(r.audit, "adb_tcp_residual"));
    }
    // ---- full migration with a cooperative watchdog -> no residual ----
    {
        Rig r(root + "/ph", true);
        put(vendor_file(r.vendor), make_rc("a\n", "exit 0\n"));
        const std::string proc = r.env.proc_root;
        make_proc(proc, 100, 1, kFull);
        make_proc(proc, 101, 100, kShort);
        std::vector<int> sent;
        r.env.kill_fn = killer(proc, &sent, true);
        auto o = run_rc_local_migration(r.env);
        assert(o.status == RcLocalOutcome::Status::Applied && !o.adb_tcp_residual && o.guards_terminated == 1);
        assert(sent == std::vector<int>{101});
    }

    // ---- delayed re-clear: 30 s and 60 s after the migration ----
    {
        Rig r(root + "/pi", true);
        std::vector<int> sleeps;
        r.env.sleep_ms = [&](int ms) { sleeps.push_back(ms); };
        rc_local_reclear_adb(r.env);
        assert((sleeps == std::vector<int>{30000, 30000}));
        assert(r.clears == 2);
    }

    fs::remove_all(root);
    fs::remove_all(RcLocalEnv().vendor_root);
    std::puts("rc_local_migration_test: OK");
    return 0;
}
