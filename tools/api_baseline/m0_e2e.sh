#!/usr/bin/env bash
# M0 emulator e2e (T-13): checks the network-lockdown acceptance criteria (AC-1..AC-8) on an AVD.
#
#   tools/api_baseline/m0_e2e.sh --daemon <x86_64 SIM openstationd> [--expect-anon 0|1] [--skip-perf] [--perf-runs N] [--perf-cpu-secs S]
#
# --expect-anon N: the build flags must report ANON:N / ALLOW_ANON_LOOPBACK=N (default 0; M1 dev/emulator builds MUST be built
# with -DOPENSTATION_ALLOW_ANON_LOOPBACK=ON and use 1 - otherwise the launcher/web UI get 401 until M3; release recipes omit the flag).
#
# Needs: one running emulator (adb, root, ro.kernel.qemu=1), python3, curl, strings, git, and the Android NDK
# (ANDROID_NDK_HOME, or $ANDROID_HOME/ndk/*) for the tiny mDNS listener the script builds itself.
# Build the daemon: cmake -S daemon -B <dir> -G Ninja -DCMAKE_TOOLCHAIN_FILE=$NDK/build/cmake/android.toolchain.cmake \
#   -DANDROID_ABI=x86_64 -DANDROID_PLATFORM=android-28 -DANDROID_STL=c++_static -DCMAKE_BUILD_TYPE=Release \
#   -DOPENSTATION_SIM=ON -DOPENSTATION_ALLOW_ANON_LOOPBACK=ON && cmake --build <dir> --target openstationd
#
# DESTRUCTIVE for the emulator station: replaces /data/local/openstation/openstationd (the previous binary is
# kept as openstationd.m0e2e.bak), rewrites config.json/secrets.json/audit.log, sets adb tcp props, installs and
# removes the IME APK. The run ends in a fresh-install state (default config) so replay.py is meaningful.
# Exit code 0 = every check passed. Perf numbers are informative only.
set -u

REPO="$(cd "$(dirname "$0")/../.." && pwd)"
DAEMON_BIN=""
SKIP_PERF=0
EXPECT_ANON=0
PERF_RUNS=1
PERF_CPU_SECS=20
while [ $# -gt 0 ]; do
    case "$1" in
        --daemon) DAEMON_BIN="$2"; shift 2 ;;
        --expect-anon) EXPECT_ANON="$2"; shift 2 ;;
        --skip-perf) SKIP_PERF=1; shift ;;
        --perf-runs) PERF_RUNS="$2"; shift 2 ;;
        --perf-cpu-secs) PERF_CPU_SECS="$2"; shift 2 ;;
        *) echo "unknown argument: $1" >&2; exit 2 ;;
    esac
done
case "$EXPECT_ANON" in 0|1) ;; *) echo "--expect-anon takes 0 or 1" >&2; exit 2 ;; esac
[ -f "$DAEMON_BIN" ] || { echo "usage: $0 --daemon <openstationd x86_64 SIM binary>" >&2; exit 2; }

D=/data/local/openstation
FORWARD=18080
HOSTH="Host: 127.0.0.1:8080"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
FAILS=0
PASSES=0

ok()   { PASSES=$((PASSES + 1)); echo "PASS  $1"; }
bad()  { FAILS=$((FAILS + 1)); echo "FAIL  $1${2:+ -- $2}"; }
eq()   { if [ "$2" = "$3" ]; then ok "$1"; else bad "$1" "got '$2', want '$3'"; fi; }
sh_()  { adb shell "$@" 2>&1 | tr -d '\r'; }
api()  { curl -s -m 15 -H "$HOSTH" "http://127.0.0.1:$FORWARD$1"; }
post() { curl -s -m 15 -X POST -H "$HOSTH" -H 'Content-Type: application/json' -d "$2" "http://127.0.0.1:$FORWARD$1"; }
# jq-like: jget <json-file-or-stdin-var> <python expression over d>
jget() { python3 -I -c 'import json,sys; d=json.loads(sys.stdin.read()); print(eval(sys.argv[1]))' "$1" 2>/dev/null; }

# The daemon restarts adbd when it clears the legacy ADB TCP props: wait until adb is back as root and re-create the forward.
adb_sync() {
    local i
    for ((i = 0; i < 60; i++)); do
        [ "$(adb shell id -u 2>/dev/null | tr -d '\r')" = "0" ] && break
        adb wait-for-device 2>/dev/null
        adb root >/dev/null 2>&1
        sleep 1
    done
    adb forward tcp:$FORWARD tcp:8080 >/dev/null
}
wait_ready() { # <timeout sec>
    local t=$1 i
    for ((i = 0; i < t; i++)); do
        if [ "$(api /api/status | jget 'd["uptimeSec"] >= 0')" = "True" ]; then return 0; fi
        sleep 1
        [ $((i % 5)) -eq 4 ] && adb_sync
    done
    return 1
}
stop_daemon() {
    sh_ 'for p in $(pidof openstationd); do kill $p; done; sleep 2; for p in $(pidof openstationd); do kill -9 $p; done; true' >/dev/null
}
start_daemon() {
    adb shell "cd $D && ./openstationd --daemon </dev/null >/dev/null 2>&1" >/dev/null 2>&1
    wait_ready 60 || bad "daemon answers /api/status after start"
}
restart_daemon() { stop_daemon; start_daemon; }

# ---------------------------------------------------------------- 0. preconditions
echo "== 0. preconditions"
adb get-state >/dev/null 2>&1 || { echo "no adb device" >&2; exit 2; }
eq "adb root shell (uid 0)" "$(sh_ id -u)" "0"
eq "emulator (ro.kernel.qemu=1)" "$(sh_ getprop ro.kernel.qemu)" "1"
for tool in python3 curl strings git; do command -v "$tool" >/dev/null || { echo "missing host tool: $tool" >&2; exit 2; }; done
adb forward tcp:$FORWARD tcp:8080 >/dev/null

sh_ "[ -f $D/openstationd.m0e2e.bak ] || cp $D/openstationd $D/openstationd.m0e2e.bak" >/dev/null
stop_daemon
adb push "$DAEMON_BIN" $D/openstationd.new >/dev/null && sh_ "chmod 755 $D/openstationd.new && mv $D/openstationd.new $D/openstationd" >/dev/null
CLI="$D/openstationd"

# ---------------------------------------------------------------- 1. build flags, tools, setup-JSON (AC-2, AC-1 p.4)
echo "== 1. build flags / tools / setup-JSON"
FLAGS="$(sh_ "$CLI --list-build-flags")"
echo "$FLAGS" | grep -q '^OPENSTATION_BUILD_FLAGS=SIM:1;SHELL:0;ANON:'"$EXPECT_ANON"';SAS:[0-9]*$' && ok "--list-build-flags marker (SIM:1 emulator build, SHELL:0, ANON:$EXPECT_ANON)" || bad "--list-build-flags marker" "$FLAGS"
echo "$FLAGS" | grep -qx 'DEV_AGENT_SHELL=0' && echo "$FLAGS" | grep -qx "ALLOW_ANON_LOOPBACK=$EXPECT_ANON" && ok "--list-build-flags: DEV_AGENT_SHELL=0, ALLOW_ANON_LOOPBACK=$EXPECT_ANON" || bad "--list-build-flags values" "$FLAGS"
strings "$DAEMON_BIN" | grep -q "OPENSTATION_BUILD_FLAGS=SIM:[01];SHELL:0;ANON:$EXPECT_ANON;SAS:[0-9]*" && ok "strings: build flags marker with SHELL:0;ANON:$EXPECT_ANON" || bad "strings: build flags marker"
TOOLS="$(sh_ "$CLI --list-tools")"
echo "$TOOLS" | grep -qx 'shell_exec\|adb_exec' && bad "--list-tools has no shell_exec/adb_exec" "$TOOLS" || ok "--list-tools has no shell_exec/adb_exec ($(echo "$TOOLS" | wc -l) tools)"
# Forbidden strings in the release binary (shell_exec etc.) are a T-14 release check, not part of this e2e.

VEC="$REPO/daemon/tests/vectors/setup_json"
echo '{"assistant":{"agentMode":true}}' > "$WORK/agent_on.json"
echo '{"assistant":{"agentMode":false}}' > "$WORK/agent_off.json"
adb push "$WORK/agent_on.json" "$WORK/agent_off.json" "$VEC/plugin_tools.fixture.json" /data/local/tmp/ >/dev/null
for cfg in on off; do
    for pl in none some; do
        extra=""; [ "$pl" = some ] && extra="--plugin-tools /data/local/tmp/plugin_tools.fixture.json"
        sh_ "$CLI --dump-setup-json /data/local/tmp/agent_$cfg.json $extra" > "$WORK/new_${cfg}_$pl.json"
    done
done
# The only allowed differences to the T-3 vectors (taken before T-4) are the T-4 removals: the shell_exec/adb_exec
# declarations and the agent-mode / root-access prompt fragments. Everything else must be equal after <DT> masking.
python3 -I - "$VEC" "$WORK" <<'PY'
import json, re, sys
vec, work = sys.argv[1:3]
REMOVED_TOOLS = {"shell_exec", "adb_exec"}
DT = re.compile(r"\d{4}-\d\d-\d\d \d\d:\d\d \([^)]+\)")
FRAGMENTS = [
    re.compile(r"РЕЖИМ АГЕНТА АКТИВЕН.*?экранчик\.\n- ", re.S),
    "полный root-доступ и ", " shell_exec,", "полный root-",
    " НИКОГДА не перезапускай openstationd через shell_exec или adb_exec (убийство процесса через дочерний shell прервёт перезапуск).",
    "; never kill openstationd via shell_exec/adb_exec",
]
def old_view(o):
    if isinstance(o, str):
        o = DT.sub("<DT>", o)
        for f in FRAGMENTS:
            o = f.sub("", o) if hasattr(f, "sub") else o.replace(f, "")
        return o
    if isinstance(o, list):
        return [old_view(x) for x in o if not (isinstance(x, dict) and x.get("name") in REMOVED_TOOLS)
                and not (isinstance(x, str) and x in REMOVED_TOOLS)]
    if isinstance(o, dict):
        return {k: old_view(v) for k, v in o.items()}
    return o
def new_view(o):
    if isinstance(o, str):
        return DT.sub("<DT>", o)
    if isinstance(o, list):
        return [new_view(x) for x in o]
    if isinstance(o, dict):
        return {k: new_view(v) for k, v in o.items()}
    return o
rc = 0
for cfg in ("on", "off"):
    for pl in ("none", "some"):
        old = json.load(open("%s/agent_%s_plugins_%s.json" % (vec, cfg, pl), encoding="utf-8"))
        new = json.load(open("%s/new_%s_%s.json" % (work, cfg, pl), encoding="utf-8"))
        names = new["tools"]
        gone = [n for n in old["tools"] if n not in names]
        # agent off: the vectors never had shell_exec/adb_exec; agent on: exactly those two disappear
        want_gone = sorted(REMOVED_TOOLS & set(old["tools"]))
        ok = old_view(old) == new_view(new) and sorted(gone) == want_gone and not (REMOVED_TOOLS & set(names)) and len(names) > 0
        print("%s agent_%s_plugins_%s tools=%d removed=%s" % ("PASS" if ok else "FAIL", cfg, pl, len(names), gone))
        rc |= 0 if ok else 1
sys.exit(rc)
PY
RC=$?
[ $RC -eq 0 ] && ok "setup-JSON vs T-3 vectors: 4 configs differ only by the T-4 removals" || bad "setup-JSON vs T-3 vectors (see lines above)"

# ---------------------------------------------------------------- 2. upgrade scenario: migrations, secrets, perms, ADB props (AC-3..AC-8)
echo "== 2. upgrade from a pre-M0 install"
adb shell "rm -rf $D/secrets.json $D/audit.log $D/adb_tcp_enabled $D/pending_apks $D/ota_tmp; chmod 777 $D"
cat > "$WORK/legacy.json" <<'JSON'
{
  "assistant": {"agentMode": true, "geminiApiKey": "E2E-CANARY-GEMINI-KEY", "geminiProxyHost": "smart-auto"},
  "mqtt": {"password": "E2E-CANARY-MQTT-PASS"},
  "homeAssistant": {"token": "E2E-CANARY-HA-TOKEN"},
  "wyoming": {"enabled": true},
  "network": {"wifiAdbEnabled": true},
  "ota": {"repo": "Olegu621/OPENSTATION"},
  "ui": {"lastRunVersion": "0.0.1"}
}
JSON
adb push "$WORK/legacy.json" $D/config.json >/dev/null
sh_ 'setprop service.adb.tcp.port 5555; setprop persist.adb.tcp.port 5555' >/dev/null
start_daemon
for i in $(seq 1 40); do
    adb_sync
    [ -z "$(sh_ getprop service.adb.tcp.port)$(sh_ getprop persist.adb.tcp.port)" ] && break
    sleep 1
done
sleep 3; adb_sync
ST="$(api /api/status)"
eq "agentMode reset (AC-3)" "$(echo "$ST" | jget 'd["config"]["assistant"]["agentMode"]')" "False"
eq "wyoming disabled (AC-5)" "$(echo "$ST" | jget 'd["config"]["wyoming"]["enabled"]')" "False"
eq "wifiAdbEnabled reset (AC-4)" "$(echo "$ST" | jget 'd["config"]["network"]["wifiAdbEnabled"]')" "False"
eq "ota.repo replaced by the fork (AC-7)" "$(echo "$ST" | jget 'd["config"]["ota"]["repo"]')" "v1rus-dev/OPENSTATION"
eq "ota.repoTrusted (AC-7)" "$(echo "$ST" | jget 'd["ota"]["repoTrusted"]')" "True"
eq "migration ids recorded" "$(echo "$ST" | jget 'sorted(set(["agent_mode_reset_v1","system_prompt_default_v1","wyoming_disable_v1","wifi_adb_reset_v1","ota_repo_fork_v1"]) - set(d["config"]["security"]["migrations"]))')" "[]"
eq "lastRunVersion = current firmware" "$(echo "$ST" | jget 'd["config"]["ui"]["lastRunVersion"] == d["firmwareVersion"]')" "True"
eq "upgradeNotice.pending after upgrade (AC-8)" "$(echo "$ST" | jget 'd["upgradeNotice"]["pending"]')" "True"
eq "upgradeNotice.wyomingDisabledByMigration after upgrade with Wyoming on (AC-8)" "$(echo "$ST" | jget 'd["upgradeNotice"]["wyomingDisabledByMigration"]')" "True"
echo "INFO  rc_local gate (emulator has no /vendor/bin/rc_local.sh): attempts=$(echo "$ST" | jget 'd["config"]["security"]["rcLocalMigrationAttempts"]') migrations=$(echo "$ST" | jget 'd["config"]["security"]["migrations"]')"
AUDIT="$(sh_ "cat $D/audit.log")"
echo "$AUDIT" | grep -q migration_applied && ok "audit.log has migration_applied events" || bad "audit.log has migration_applied events" "$AUDIT"

echo "-- permissions / secrets (AC-6)"
eq "dir mode+owner" "$(sh_ "stat -c '%u %a' $D")" "0 711"
for f in config.json secrets.json audit.log; do eq "$f mode+owner" "$(sh_ "stat -c '%u %a' $D/$f")" "0 600"; done
CFGJ="$(sh_ "cat $D/config.json")"
SECJ="$(sh_ "cat $D/secrets.json")"
for c in E2E-CANARY-GEMINI-KEY E2E-CANARY-MQTT-PASS E2E-CANARY-HA-TOKEN; do
    echo "$SECJ" | grep -q "$c" && ok "secrets.json holds $c" || bad "secrets.json holds $c"
    echo "$CFGJ" | grep -q "$c" && bad "config.json has no $c" || ok "config.json has no $c"
    api /api/status | grep -q "$c" && bad "GET /api/status has no $c" || ok "GET /api/status has no $c"
    sh_ "cat $D/openstationd.log $D/openstationd.log.old $D/audit.log 2>/dev/null" | grep -q "$c" && bad "logs have no $c" || ok "logs have no $c"
done
eq "geminiApiKeySet flag" "$(api /api/status | jget 'd["config"]["assistant"]["geminiApiKeySet"]')" "True"
eq "no stray *.tmp in data dir" "$(sh_ "ls $D | grep -c '\.tmp$'")" "0"

echo "-- ADB (AC-4)"
eq "service.adb.tcp.port empty" "$(sh_ getprop service.adb.tcp.port)" ""
eq "persist.adb.tcp.port empty" "$(sh_ getprop persist.adb.tcp.port)" ""
adb get-state >/dev/null 2>&1 && ok "adb connection survived the ADB TCP cleanup" || bad "adb connection survived"
eq "no listener on :5555" "$(sh_ 'ss -ltn | grep -c ":5555 "')" "0"

echo "-- ports / Host check (AC-5)"
LISTEN="$(sh_ 'ss -ltn')"
echo "$LISTEN" | grep -E '[:.]8080 ' | grep -q '127.0.0.1:8080' && ok "8080 listens on 127.0.0.1" || bad "8080 listens on 127.0.0.1" "$LISTEN"
echo "$LISTEN" | grep -E '(0\.0\.0\.0|\*|\[::\]):8080 ' >/dev/null && bad "no wildcard :8080 listener" || ok "no wildcard :8080 listener"
WPORT="$(echo "$ST" | jget 'd["config"]["wyoming"]["port"]')"
eq "Wyoming port $WPORT not listening (disabled)" "$(sh_ "ss -ltn | grep -c ':$WPORT '")" "0"
echo "INFO  listeners: $(echo "$LISTEN" | awk 'NR>1{printf "%s ", $4}')"
LANIP="$(echo "$ST" | jget 'd["ip"]')"
[ -n "$LANIP" ] && eq "LAN address $LANIP:8080 refuses connections (from the station)" "$(sh_ "nc -w 3 $LANIP 8080 </dev/null >/dev/null 2>&1; echo \$?" | tail -1 | grep -c '^0$')" "0"
eq "Host: evil.example -> 403" "$(curl -s -o /dev/null -w '%{http_code}' -m 10 -H 'Host: evil.example' http://127.0.0.1:$FORWARD/api/status)" "403"
eq "foreign Origin -> 403" "$(curl -s -o /dev/null -w '%{http_code}' -m 10 -H "$HOSTH" -H 'Origin: http://evil.example' http://127.0.0.1:$FORWARD/api/status)" "403"
eq "loopback Host -> 200" "$(curl -s -o /dev/null -w '%{http_code}' -m 10 -H "$HOSTH" http://127.0.0.1:$FORWARD/api/status)" "200"

echo "-- upgrade notice ack (AC-8)"
post /api/config '{"ui":{"securityNoticeShown":true}}' >/dev/null
eq "upgradeNotice.pending false after ack" "$(api /api/status | jget 'd["upgradeNotice"]["pending"]')" "False"
restart_daemon
eq "upgradeNotice stays false after restart" "$(api /api/status | jget 'd["upgradeNotice"]["pending"]')" "False"

echo "-- manual re-enable survives restart (AC-3, AC-5)"
post /api/config '{"assistant":{"agentMode":true},"wyoming":{"enabled":true}}' >/dev/null
restart_daemon
ST="$(api /api/status)"
eq "agentMode kept after restart" "$(echo "$ST" | jget 'd["config"]["assistant"]["agentMode"]')" "True"
eq "wyoming kept after restart" "$(echo "$ST" | jget 'd["config"]["wyoming"]["enabled"]')" "True"

# ---------------------------------------------------------------- 3. mDNS (AC-5)
echo "== 3. mDNS"
NDK="${ANDROID_NDK_HOME:-}"
[ -n "$NDK" ] || NDK="$(ls -d "${ANDROID_HOME:-$HOME/Android/Sdk}"/ndk/* 2>/dev/null | sort -V | tail -1)"
CC="$(ls "$NDK"/toolchains/llvm/prebuilt/*/bin/x86_64-linux-android28-clang 2>/dev/null | head -1)"
if [ -z "$CC" ]; then
    bad "mDNS probe (NDK clang not found; set ANDROID_NDK_HOME)"
else
    cat > "$WORK/mdns_probe.c" <<'C'
// Joins 224.0.0.251:5353 on the given interface IP, sends a _services query, prints every "_label" seen in
// responses that mention <hostname> (the station's own announcements; the emulator's system mDNS also answers) for
// <seconds>, then "RESPONSES <n>".
#include <arpa/inet.h>
#include <netinet/in.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/time.h>
#include <time.h>
#include <unistd.h>
int main(int argc, char** argv) {
    if (argc < 4) return 2;
    int fd = socket(AF_INET, SOCK_DGRAM, 0), one = 1;
    setsockopt(fd, SOL_SOCKET, SO_REUSEADDR, &one, sizeof one);
    setsockopt(fd, SOL_SOCKET, SO_REUSEPORT, &one, sizeof one);
    struct sockaddr_in a = {0};
    a.sin_family = AF_INET; a.sin_port = htons(5353); a.sin_addr.s_addr = INADDR_ANY;
    if (bind(fd, (struct sockaddr*)&a, sizeof a) < 0) { perror("bind"); return 3; }
    struct ip_mreq m;
    m.imr_multiaddr.s_addr = inet_addr("224.0.0.251"); m.imr_interface.s_addr = inet_addr(argv[1]);
    setsockopt(fd, IPPROTO_IP, IP_ADD_MEMBERSHIP, &m, sizeof m);
    struct in_addr ifa; ifa.s_addr = inet_addr(argv[1]);
    setsockopt(fd, IPPROTO_IP, IP_MULTICAST_IF, &ifa, sizeof ifa);
    setsockopt(fd, IPPROTO_IP, IP_MULTICAST_LOOP, &one, sizeof one);
    struct timeval tv = {1, 0};
    setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof tv);
    unsigned char q[64] = {0};
    q[5] = 1;
    int n = 12;
    const char* labels[] = {"_services", "_dns-sd", "_udp", "local"};
    for (int i = 0; i < 4; i++) { q[n++] = (unsigned char)strlen(labels[i]); memcpy(q + n, labels[i], strlen(labels[i])); n += (int)strlen(labels[i]); }
    q[n++] = 0; q[n++] = 0; q[n++] = 12; q[n++] = 0; q[n++] = 1;
    struct sockaddr_in dst = {0};
    dst.sin_family = AF_INET; dst.sin_port = htons(5353); dst.sin_addr.s_addr = inet_addr("224.0.0.251");
    time_t end = time(NULL) + atoi(argv[2]);
    int resp = 0, sent = 0;
    unsigned char b[2048];
    while (time(NULL) < end) {
        if (sent++ < 2) sendto(fd, q, (size_t)n, 0, (struct sockaddr*)&dst, sizeof dst);
        ssize_t r = recv(fd, b, sizeof b, 0);
        if (r < 12 || !(b[2] & 0x80)) continue;
        int mine = 0;
        for (ssize_t i = 12; i + (ssize_t)strlen(argv[3]) <= r && !mine; i++) {
            size_t k = 0;
            while (k < strlen(argv[3]) && (b[i + (ssize_t)k] | 0x20) == (argv[3][k] | 0x20)) k++;
            mine = k == strlen(argv[3]);
        }
        if (!mine) continue;
        resp++;
        for (ssize_t i = 12; i + 1 < r; i++)
            if (b[i] == '_') { char s[64]; int k = 0; while (i < r && k < 63 && (b[i] == '_' || b[i] == '-' || (b[i] >= 'a' && b[i] <= 'z') || (b[i] >= '0' && b[i] <= '9'))) s[k++] = (char)b[i++]; s[k] = 0; printf("LABEL %s\n", s); }
    }
    printf("RESPONSES %d\n", resp);
    return 0;
}
C
    if "$CC" -O1 -o "$WORK/mdns_probe" "$WORK/mdns_probe.c" 2>"$WORK/cc.err"; then
        adb push "$WORK/mdns_probe" /data/local/tmp/mdns_probe >/dev/null; sh_ 'chmod 755 /data/local/tmp/mdns_probe' >/dev/null
        MIP="$(api /api/status | jget 'd["ip"]')"
        MHOST="$(api /api/status | jget 'd["hostname"]')"
        probe() { sh_ "/data/local/tmp/mdns_probe $MIP 8 $MHOST"; }
        # Control: Wyoming is on here (previous section) -> _wyoming must be announced, proving the probe sees answers.
        OUT="$(probe)"
        echo "$OUT" | grep -q '^LABEL _wyoming' && ok "mDNS control: _wyoming announced while Wyoming is enabled" || bad "mDNS control: _wyoming announced while enabled" "$(echo "$OUT" | sort -u | tr '\n' ' ')"
        post /api/config '{"wyoming":{"enabled":false}}' >/dev/null
        sleep 2
        OUT="$(probe)"
        NRESP="$(echo "$OUT" | sed -n 's/^RESPONSES //p')"
        [ "${NRESP:-0}" -gt 0 ] && ok "mDNS: station answers a _services query ($NRESP responses)" || bad "mDNS: station answers a _services query" "$OUT"
        echo "$OUT" | grep -q '^LABEL _http' && bad "mDNS: no _http._tcp" || ok "mDNS: no _http._tcp"
        echo "$OUT" | grep -q '^LABEL _wyoming' && bad "mDNS: no _wyoming._tcp (Wyoming off)" || ok "mDNS: no _wyoming._tcp (Wyoming off)"
        echo "$OUT" | grep -q '^LABEL _adb' && bad "mDNS: no _adb._tcp (ADB TCP off)" || ok "mDNS: no _adb._tcp (ADB TCP off)"
    else
        bad "mDNS probe build" "$(head -3 "$WORK/cc.err")"
    fi
fi
post /api/config '{"assistant":{"agentMode":false}}' >/dev/null

# ---------------------------------------------------------------- 4. APK install from pending_apks / ota_tmp at dir mode 0711 (AC-6, T-2b)
echo "== 4. APK install"
APK="$REPO/firmware/OpenStationIME.apk"
if [ -f "$APK" ]; then
    PKGS_BEFORE="$(sh_ 'pm list packages')"
    sh_ "mkdir -p $D/pending_apks $D/ota_tmp; chmod 700 $D/pending_apks $D/ota_tmp" >/dev/null
    adb push "$APK" $D/pending_apks/ime.apk >/dev/null
    R="$(post /api/apps/install_path "{\"path\":\"$D/pending_apks/ime.apk\"}")"
    [ "$(echo "$R" | jget 'd.get("ok")')" = "True" ] && ok "pending_apks APK installed via /api/apps/install_path (dir 0711)" || bad "pending_apks APK install" "$R"
    adb push "$APK" $D/ota_tmp/ime.apk >/dev/null
    R="$(sh_ "/system/bin/pm install -r -g -d $D/ota_tmp/ime.apk")"
    echo "$R" | grep -q Success && ok "ota_tmp APK re-install as root (pm install -r -g -d)" || bad "ota_tmp APK re-install" "$R"
    NEWPKG="$(diff <(echo "$PKGS_BEFORE") <(sh_ 'pm list packages') | sed -n 's/^> package://p' | head -1)"
    [ -n "$NEWPKG" ] && sh_ "pm uninstall $NEWPKG" >/dev/null
    sh_ "rm -f $D/pending_apks/ime.apk $D/ota_tmp/ime.apk" >/dev/null
else
    bad "APK install (firmware/OpenStationIME.apk missing)"
fi

# ---------------------------------------------------------------- 5. perf (informative)
if [ "$SKIP_PERF" -eq 0 ]; then
    echo "== 5. perf (informative, AVD)"
    for i in $(seq 1 70); do [ "$(api /api/status | jget 'd["uptimeSec"] >= 60')" = "True" ] && break; sleep 1; done
    (cd "$REPO" && python3 -m tools.api_baseline.perf --runs "$PERF_RUNS" --cpu-secs "$PERF_CPU_SECS" --out "$WORK/perf.json" >/dev/null 2>&1)
    python3 -I - "$WORK/perf.json" "$REPO/daemon/tests/contract/perf-baseline.json" <<'PY'
import json, sys
try:
    cur = json.load(open(sys.argv[1])); base = json.load(open(sys.argv[2]))
    def flat(d, p=""):
        for k, v in d.items():
            if isinstance(v, dict): yield from flat(v, p + k + ".")
            elif isinstance(v, (int, float)): yield p + k, v
    b = dict(flat(base))
    for k, v in flat(cur):
        if "median" in k:
            print("INFO  perf %s = %s (baseline %s)" % (k, v, b.get(k)))
except Exception as e:
    print("INFO  perf summary unavailable: %s" % e)
PY
fi

# ---------------------------------------------------------------- 6. fresh install + replay (AC-1, AC-3, AC-7, AC-8)
echo "== 6. fresh install + contract replay"
stop_daemon
# .last_booted_fw_ver is the legacy "an install existed" marker (detect_existing_install): a fresh install has none.
sh_ "rm -f $D/config.json $D/secrets.json $D/audit.log $D/.last_booted_fw_ver" >/dev/null
start_daemon
ST="$(api /api/status)"
eq "fresh: upgradeNotice not pending (AC-8)" "$(echo "$ST" | jget 'd["upgradeNotice"]["pending"]')" "False"
eq "fresh: upgradeNotice.wyomingDisabledByMigration false (AC-8)" "$(echo "$ST" | jget 'd["upgradeNotice"]["wyomingDisabledByMigration"]')" "False"
eq "fresh: agentMode false (AC-3)" "$(echo "$ST" | jget 'd["config"]["assistant"]["agentMode"]')" "False"
eq "fresh: wyoming off, wifiAdb off" "$(echo "$ST" | jget '[d["config"]["wyoming"]["enabled"], d["config"]["network"]["wifiAdbEnabled"]]')" "[False, False]"
eq "fresh: ota.repo = fork" "$(echo "$ST" | jget 'd["config"]["ota"]["repo"]')" "v1rus-dev/OPENSTATION"
eq "fresh: lastRunVersion = current" "$(echo "$ST" | jget 'd["config"]["ui"]["lastRunVersion"] == d["firmwareVersion"]')" "True"
eq "fresh: all migration ids recorded without action" "$(echo "$ST" | jget 'len(d["config"]["security"]["migrations"])')" "6"
eq "fresh: no migration_applied events" "$(sh_ "cat $D/audit.log 2>/dev/null | grep -c migration_applied" | tail -1)" "0"
eq "fresh: config.json 0600" "$(sh_ "stat -c '%u %a' $D/config.json")" "0 600"

DELTAS="$REPO/daemon/tests/contract/m0-deltas.json"
if git -C "$REPO" diff --quiet HEAD -- daemon/tests/contract/m0-deltas.json 2>/dev/null; then
    ok "m0-deltas.json unchanged vs HEAD (last change: $(git -C "$REPO" log -1 --format=%h -- daemon/tests/contract/m0-deltas.json))"
else
    bad "m0-deltas.json has uncommitted changes (T-13 only verifies it)"
fi
echo "   waiting for uptime >= 65 s (replay smoke + OTA background check settle)"
for i in $(seq 1 90); do [ "$(api /api/status | jget 'd["uptimeSec"] >= 65')" = "True" ] && break; sleep 1; done
sleep 5
(cd "$REPO" && python3 -m tools.api_baseline.replay --deltas "$DELTAS" --deltas "$REPO/daemon/tests/contract/m1-deltas.json")  # M1 deltas on top of M0 (missing file is skipped)
[ $? -eq 0 ] && ok "replay --deltas m0-deltas.json (+ m1): 0 differences" || bad "replay --deltas m0-deltas.json"

echo
echo "m0_e2e: $PASSES passed, $FAILS failed"
[ "$FAILS" -eq 0 ]
