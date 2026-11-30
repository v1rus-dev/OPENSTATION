#!/usr/bin/env bash
# M1 emulator e2e (AC-9..AC-19): numbered sections below - 1 router chain (T-5..T-8), 2 /api/v1/info (T-9),
# 3 event bus / legacy /ws (T-12a/b, T-14), 4 thread names / audio priorities / xruns (T-13), then the contract replay.
#
#   tools/api_baseline/m1_e2e.sh --daemon <x86_64 SIM ALLOW_ANON_LOOPBACK=ON openstationd> [--expect-anon 0|1] [--skip-perf]
#
# For --expect-anon 1 (default) the daemon MUST be built with -DOPENSTATION_ALLOW_ANON_LOOPBACK=ON (recipe: header of m0_e2e.sh).
# Prerequisite: tools/api_baseline/m0_e2e.sh --daemon <same binary> --expect-anon 1 --skip-perf is green (it installs the
# binary and leaves the emulator in the fresh-install state this script replays against). Needs one running emulator
# with adb root, python3, curl. Exit code 0 = every check passed.
set -u

REPO="$(cd "$(dirname "$0")/../.." && pwd)"
DAEMON_BIN=""
EXPECT_ANON=1
SKIP_PERF=0
while [ $# -gt 0 ]; do
    case "$1" in
        --daemon) DAEMON_BIN="$2"; shift 2 ;;
        --expect-anon) EXPECT_ANON="$2"; shift 2 ;;
        --skip-perf) SKIP_PERF=1; shift ;;
        *) echo "unknown argument: $1" >&2; exit 2 ;;
    esac
done
case "$EXPECT_ANON" in 0|1) ;; *) echo "--expect-anon takes 0 or 1" >&2; exit 2 ;; esac
[ -f "$DAEMON_BIN" ] || { echo "usage: $0 --daemon <openstationd x86_64 SIM binary>" >&2; exit 2; }

FORWARD=18080
HOSTH="Host: 127.0.0.1:8080"
FAILS=0
PASSES=0

ok()   { PASSES=$((PASSES + 1)); echo "PASS  $1"; }
bad()  { FAILS=$((FAILS + 1)); echo "FAIL  $1${2:+ -- $2}"; }
eq()   { if [ "$2" = "$3" ]; then ok "$1"; else bad "$1" "got '$2', want '$3'"; fi; }
sh_()  { adb shell "$@" 2>&1 | tr -d '\r'; }
api()  { curl -s -m 15 -H "$HOSTH" "http://127.0.0.1:$FORWARD$1"; }
code() { curl -s -m 15 -o /dev/null -w '%{http_code}' -H "$HOSTH" "$@"; } # code <curl args incl. URL>
jget() { python3 -I -c 'import json,sys; d=json.loads(sys.stdin.read()); print(eval(sys.argv[1]))' "$1" 2>/dev/null; }

echo "== 0. preconditions"
adb get-state >/dev/null 2>&1 || { echo "no adb device" >&2; exit 2; }
eq "adb root shell (uid 0)" "$(sh_ id -u)" "0"
eq "emulator (ro.kernel.qemu=1)" "$(sh_ getprop ro.kernel.qemu)" "1"
for tool in python3 curl; do command -v "$tool" >/dev/null || { echo "missing host tool: $tool" >&2; exit 2; }; done
adb forward tcp:$FORWARD tcp:8080 >/dev/null
FLAGS="$(sh_ "/data/local/openstation/openstationd --list-build-flags")"
echo "$FLAGS" | grep -qx "ALLOW_ANON_LOOPBACK=$EXPECT_ANON" && ok "installed daemon: ALLOW_ANON_LOOPBACK=$EXPECT_ANON" || bad "installed daemon build flags" "$FLAGS"
if [ "$EXPECT_ANON" = "1" ]; then
    [ "$(api /api/status | jget 'd["uptimeSec"] >= 0')" = "True" ] && ok "daemon answers /api/status" || bad "daemon answers /api/status"
else
    # Default build (ANON=OFF): the legacy API needs a token, which exists from M3; no replay is possible.
    eq "daemon answers /api/status with 401 (ANON=OFF)" "$(code http://127.0.0.1:$FORWARD/api/status)" "401"
fi

# ---------------------------------------------------------------- 1. router chain (T-5)
echo "== 1. router chain"
URL="http://127.0.0.1:$FORWARD"
if [ "$EXPECT_ANON" = "1" ]; then
    eq "ANON=ON: GET /api/status without a token -> 200 (anonymous_local)" "$(code $URL/api/status)" "200"
    eq "ANON=ON: unknown /api path -> 404 from the legacy handler" "$(code $URL/api/nope)" "404"
else
    eq "ANON=OFF: GET /api/status without a token -> 401" "$(code $URL/api/status)" "401"
    eq "ANON=OFF: POST /api/config without a token -> 401" "$(code -X POST -d '{}' $URL/api/config)" "401"
    eq "ANON=OFF: unknown /api path -> 401" "$(code $URL/api/nope)" "401"
    eq "ANON=OFF: body {\"error\":\"unauthorized\"}" "$(curl -s -m 15 -H "$HOSTH" $URL/api/status)" '{"error":"unauthorized"}'
fi
eq "Authorization: Bearer x -> 401 (no tokens in M1)" "$(code -H 'Authorization: Bearer x' $URL/api/status)" "401"
eq "static web UI / answers without auth" "$(code $URL/)" "200"
eq "/ws upgrade answers without auth" "$(curl -s -m 3 -o /dev/null -w '%{http_code}' -H "$HOSTH" -H 'Connection: Upgrade' -H 'Upgrade: websocket' -H 'Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==' -H 'Sec-WebSocket-Version: 13' $URL/ws)" "101"
eq "foreign Host -> 403" "$(curl -s -m 15 -o /dev/null -w '%{http_code}' -H 'Host: evil.example' $URL/api/status)" "403"
# T-7: route table. --list-routes prints every mounted route: "<METHOD> <path> <route_id> <scope>".
ROUTES="$(sh_ "/data/local/openstation/openstationd --list-routes")"
eq "--list-routes: 97 legacy rows" "$(echo "$ROUTES" | grep -c '^[A-Z]* /api/')" "97"
echo "$ROUTES" | grep -qx 'GET /api/status get_status read' && ok "--list-routes: GET /api/status get_status read" || bad "--list-routes format" "$(echo "$ROUTES" | head -2)"
if [ "$EXPECT_ANON" = "1" ]; then
    PJ=(-H 'Content-Type: application/json')
    eq "POST /api/plugins/install as text/plain -> 403 (plugins guard)" "$(code -X POST -H 'Content-Type: text/plain' -d '{}' $URL/api/plugins/install)" "403"
    R="$(curl -s -m 15 -w '\n%{http_code}' -H "$HOSTH" "${PJ[@]}" -X POST -d '{}' $URL/api/plugins/x)"
    eq "POST /api/plugins/x (JSON) -> 404 Unknown plugin endpoint" "$(echo "$R" | head -n1 | jget 'd["error"], d["ok"]') $(echo "$R" | tail -n1)" "('Unknown plugin endpoint', False) 404"
    eq "POST /api/plugins/x (invalid JSON) -> 400" "$(code "${PJ[@]}" -X POST -d 'nope' $URL/api/plugins/x)" "400"
    eq "POST /api/plugins/x text/plain -> 403 (guard before the unknown-path 404)" "$(code -X POST -H 'Content-Type: text/plain' -d '{}' $URL/api/plugins/x)" "403"
    eq "POST /api/plugins/x foreign Origin -> 403" "$(code "${PJ[@]}" -H 'Origin: http://evil.example' -X POST -d '{}' $URL/api/plugins/x)" "403"
    eq "GET /api/plugins -> 200" "$(code $URL/api/plugins)" "200"
    eq "GET /api/music/provider -> 200 (spotify handler)" "$(code $URL/api/music/provider)" "200"
    eq "PUT /api/config -> 404 (method mismatch is no route)" "$(code -X PUT -d '{}' $URL/api/config)" "404"
    # T-8a/T-8b: one non-mutating request per domain moved to api/legacy/<domain>_routes.cpp (the replay covers only 15
    # GET routes). Status code plus response shape; error paths are used where the success path would change state.
    R="$(curl -s -m 15 -w '\n%{http_code}' -H "$HOSTH" $URL/api/logs)"
    eq "status_config: GET /api/logs -> 200 {logs:[...]}" "$(echo "$R" | head -n1 | jget 'type(d["logs"]).__name__') $(echo "$R" | tail -n1)" "list 200"
    R="$(curl -s -m 15 -w '\n%{http_code}' -H "$HOSTH" $URL/api/system/wifi_adb)"
    eq "setup_system: GET /api/system/wifi_adb -> 200 {ok:true,wifiAdb:{}}" "$(echo "$R" | head -n1 | jget 'd["ok"], type(d["wifiAdb"]).__name__') $(echo "$R" | tail -n1)" "(True, 'dict') 200"
    R="$(curl -s -m 15 -w '\n%{http_code}' -H "$HOSTH" -X POST -d '{}' $URL/api/apps/launch)"
    eq "ota_apps_plugins: POST /api/apps/launch {} -> 400 missing package" "$(echo "$R" | head -n1 | jget 'd["error"]') $(echo "$R" | tail -n1)" "missing package 400"
    R="$(curl -s -m 15 -w '\n%{http_code}' -H "$HOSTH" -X POST -d '{}' $URL/api/misc/flash)"
    eq "device_misc: POST /api/misc/flash {} -> 400 confirmation required" "$(echo "$R" | head -n1 | jget 'd["ok"], d["error"]') $(echo "$R" | tail -n1)" "(False, 'explicit user confirmation required') 400"
    R="$(curl -s -m 15 -w '\n%{http_code}' -H "$HOSTH" -X POST -d '{}' $URL/api/audio/route)"
    eq "music_audio: POST /api/audio/route {} -> 400 missing route" "$(echo "$R" | head -n1 | jget 'd["error"]') $(echo "$R" | tail -n1)" "missing route 400"
    R="$(curl -s -m 15 -w '\n%{http_code}' -H "$HOSTH" -X POST -d '{}' $URL/api/assistant/text)"
    eq "assistant: POST /api/assistant/text {} -> 400 missing text" "$(echo "$R" | head -n1 | jget 'd["error"]') $(echo "$R" | tail -n1)" "missing text 400"
    R="$(curl -s -m 15 -w '\n%{http_code}' -H "$HOSTH" -X POST -d 'x' $URL/api/timers)"
    eq "assistant: POST /api/timers (invalid JSON) -> 400" "$(echo "$R" | head -n1 | jget 'd["error"]') $(echo "$R" | tail -n1)" "invalid json 400"
    R="$(curl -s -m 15 -w '\n%{http_code}' -H "$HOSTH" -X POST -d '{}' $URL/api/remote/text)"
    eq "input_bt: POST /api/remote/text {} -> 400 missing text" "$(echo "$R" | head -n1 | jget 'd["error"]') $(echo "$R" | tail -n1)" "missing text 400"
fi
if [ "$EXPECT_ANON" = "1" ]; then
    APK="$REPO/firmware/OpenStationIME.apk"
    if [ -f "$APK" ]; then
        D=/data/local/openstation
        PKGS_BEFORE="$(sh_ 'pm list packages')"
        sh_ "mkdir -p $D/pending_apks; chmod 700 $D/pending_apks" >/dev/null
        adb push "$APK" $D/pending_apks/ime.apk >/dev/null
        R="$(curl -s -m 60 -H "$HOSTH" -X POST -d "{\"path\":\"$D/pending_apks/ime.apk\"}" $URL/api/apps/install_path)"
        [ "$(echo "$R" | jget 'd.get("ok")')" = "True" ] && ok "APK installed via /api/apps/install_path through the chain" || bad "APK install via chain" "$R"
        NEWPKG="$(diff <(echo "$PKGS_BEFORE") <(sh_ 'pm list packages') | sed -n 's/^> package://p' | head -1)"
        [ -n "$NEWPKG" ] && sh_ "pm uninstall $NEWPKG" >/dev/null
        sh_ "rm -f $D/pending_apks/ime.apk" >/dev/null
    else
        bad "APK install (firmware/OpenStationIME.apk missing)"
    fi
fi

# ---------------------------------------------------------------- 2. /api/v1/info (T-9)
echo "== 2. /api/v1/info"
D=/data/local/openstation
v1_info() { curl -s -m 15 -H "$HOSTH" "$URL/api/v1/info"; }
INFO="$(v1_info)"
eq "GET /api/v1/info without a token -> 200" "$(code $URL/api/v1/info)" "200"
eq "info: ok + the AC-17 field set" "$(echo "$INFO" | jget 'd["ok"], sorted(d["data"])')" "(True, ['apiVersion', 'fw', 'id', 'model', 'name', 'ota', 'pairing', 'provisioning', 'spkiSha256', 'tls'])"
eq "info: model/apiVersion/tls/spkiSha256 placeholders (M1)" "$(echo "$INFO" | jget '(d["data"]["model"], d["data"]["apiVersion"], d["data"]["tls"], d["data"]["spkiSha256"])')" "('yandexstation_2', 1, 'initializing', '')"
eq "info: pairing / provisioning / ota" "$(echo "$INFO" | jget '(d["data"]["pairing"], d["data"]["provisioning"], d["data"]["ota"])')" "({'windowOpen': False, 'clients': 0, 'maxClients': 8}, {'bleAvailable': None}, {'repoTrusted': True})"
SERIAL="$(sh_ getprop ro.serialno)"
eq "info.id = SHA-256(ro.serialno)[0:8]" "$(echo "$INFO" | jget 'd["data"]["id"]')" "$(printf %s "$SERIAL" | sha256sum | cut -c1-8)"
eq "info.fw = openstationd --version" "$(echo "$INFO" | jget 'd["data"]["fw"]')" "$(sh_ "$D/openstationd --version" | sed 's/^openstationd //')"
eq "GET /api/v1/state (M2a route, unmounted in M1) -> 404 not_found" "$(curl -s -m 15 -H "$HOSTH" $URL/api/v1/state | jget 'd["error"]["code"]')" "not_found"
R="$(curl -s -m 15 -w '\n%{http_code}' -H "$HOSTH" -X POST -d '{}' $URL/api/v1/pair/start)"
eq "POST /api/v1/pair/start (unmounted on loopback) -> 404 not_found" "$(echo "$R" | head -n1 | jget '(d["ok"], d["error"]["code"], bool(d["error"]["message"]))') $(echo "$R" | tail -n1)" "(False, 'not_found', True) 404"
eq "/api/v1/info with a foreign Host -> 403 host_forbidden (v1 envelope)" "$(curl -s -m 15 -H 'Host: evil.example' $URL/api/v1/info | jget '(d["ok"], d["error"]["code"])')" "(False, 'host_forbidden')"
eq "/api/v1/info with Authorization -> 401 unauthorized (v1 envelope)" "$(curl -s -m 15 -H "$HOSTH" -H 'Authorization: Bearer x' $URL/api/v1/info | jget '(d["ok"], d["error"]["code"])')" "(False, 'unauthorized')"
eq "legacy error form unchanged: foreign Origin on /api/status" "$(curl -s -m 15 -H "$HOSTH" -H 'Origin: http://evil.example' $URL/api/status)" '{"error":"origin_forbidden"}'
# The id survives a daemon restart (same serial -> same id; the random station_id path is covered by station_identity_test).
adb_sync() {
    local i
    for ((i = 0; i < 60; i++)); do
        [ "$(adb shell id -u 2>/dev/null | tr -d '\r')" = "0" ] && break
        adb wait-for-device 2>/dev/null; adb root >/dev/null 2>&1; sleep 1
    done
    adb forward tcp:$FORWARD tcp:8080 >/dev/null
}
sh_ 'for p in $(pidof openstationd); do kill $p; done; sleep 2; for p in $(pidof openstationd); do kill -9 $p; done; true' >/dev/null
adb shell "cd $D && ./openstationd --daemon </dev/null >/dev/null 2>&1" >/dev/null 2>&1
for i in $(seq 1 60); do [ "$(api /api/status | jget 'd["uptimeSec"] >= 0')" = "True" ] && break; sleep 1; [ $((i % 5)) -eq 0 ] && adb_sync; done
eq "info.id is stable after a daemon restart" "$(v1_info | jget 'd["data"]["id"]')" "$(echo "$INFO" | jget 'd["data"]["id"]')"
# ---------------------------------------------------------------- 3. legacy WS adapter (T-12a/T-12b)
echo "== 3. event bus / legacy /ws (T-12b)"
eq "/api/status.bus = {dropped, droppedLog} (ints)" "$(api /api/status | jget '(sorted(d["bus"]), type(d["bus"]["dropped"]).__name__, type(d["bus"]["droppedLog"]).__name__)')" "(['dropped', 'droppedLog'], 'int', 'int')"
# The web UI's /ws receives telemetry (published on the bus, mapped by the legacy adapter) and the log topic.
WSOUT="$(cd "$REPO" && python3 -I -c '
import sys, time
sys.path.insert(0, ".")
from tools.api_baseline.ws_capture import WsReader
w = WsReader("127.0.0.1:%s" % sys.argv[1]); w.start(); time.sleep(3)
m = w.messages(); w.close()
t = [x[2] for x in m if x[1] == "telemetry"]
print(len(t) >= 3, sorted(t[0]) if t else None, "bus" in t[0]["data"] if t else None)
' "$FORWARD" 2>&1 | tail -1)"
eq "/ws: >= 3 telemetry messages in 3 s, {data,type}, data.bus present" "$WSOUT" "True ['data', 'type'] True"
# AC-16: 8 legacy clients, one of them stops reading. The daemon must drop that client (its connection leaves ESTABLISHED
# on the station side) while the other 7 keep receiving and the HTTP API keeps answering. Telemetry is ~50 KB/s and the
# adb forward buffers ~3 MB before back-pressure reaches the daemon, so the window is up to 150 s.
echo "   8 legacy /ws clients, 1 stalled (up to 150 s)"
STALL="$(cd "$REPO" && python3 -I -c '
import base64, os, socket, subprocess, sys, time, urllib.request
sys.path.insert(0, ".")
from tools.api_baseline import ws_capture as wc
port = int(sys.argv[1])
def established():
    out = subprocess.run(["adb", "shell", "cat /proc/net/tcp"], capture_output=True, text=True).stdout
    return sum(1 for l in out.splitlines()[1:] if len(l.split()) > 3 and l.split()[1].endswith(":1F90") and l.split()[3] == "01")
good = [wc.WsReader("127.0.0.1:%d" % port) for _ in range(7)]
for g in good: g.start()
s = socket.socket(); s.setsockopt(socket.SOL_SOCKET, socket.SO_RCVBUF, 1024); s.connect(("127.0.0.1", port))
key = base64.b64encode(os.urandom(16)).decode()
s.sendall(("GET /ws HTTP/1.1\r\nHost: %s\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: %s\r\nSec-WebSocket-Version: 13\r\n\r\n" % (wc.cap.HOST_HEADER, key)).encode())
time.sleep(3)
before = established()
dropped, api_ok, t0 = False, True, time.time()
while time.time() - t0 < 150 and not dropped:
    time.sleep(5)
    req = urllib.request.Request("http://127.0.0.1:%d/api/status" % port, headers={"Host": "127.0.0.1:8080"})
    try: api_ok = api_ok and urllib.request.urlopen(req, timeout=5).status == 200
    except Exception: api_ok = False
    dropped = established() < before
n = min(len(g.messages()) for g in good)
for g in good: g.close()
s.close()
print(before >= 8, dropped, api_ok, n >= 100)
' "$FORWARD" 2>&1 | tail -1)"
eq "legacy /ws: >= 8 connections, stalled one dropped, API answers, 7 others keep receiving" "$STALL" "True True True True"
# ---------------------------------------------------------------- 4. audio thread priorities (T-13)
echo "== 4. thread names / audio priorities / xruns (T-13)"
DPID="$(sh_ pidof openstationd | awk '{print $1}')"
TASKS="$(sh_ "for t in /proc/$DPID/task/*; do echo \$(cat \$t/comm) \$(cut -d' ' -f19 \$t/stat); done")"
for name in os-audio-cap os-audio-play os-bus os-http; do
    echo "$TASKS" | grep -q "^$name " && ok "thread $name present" || bad "thread $name present" "$(echo "$TASKS" | sort | uniq -c | head -20)"
done
# stat field 19 = nice. Audio threads get -16 when the daemon may raise priority (root on the emulator); bus/http stay 0.
for name in os-audio-cap os-audio-play; do
    eq "thread $name nice = -16" "$(echo "$TASKS" | awk -v n=$name '$1==n {print $2; exit}')" "-16"
done
for name in os-bus os-http; do
    eq "thread $name nice = 0" "$(echo "$TASKS" | awk -v n=$name '$1==n {print $2; exit}')" "0"
done
eq "/api/status.audio.xruns = {capture, playback}" "$(api /api/status | jget '(sorted(d["audio"]["xruns"]), type(d["audio"]["xruns"]["capture"]).__name__)')" "(['capture', 'playback'], 'int')"

# ---------------------------------------------------------------- last. contract replay (M0 + M1 deltas)
if [ "$EXPECT_ANON" != "1" ]; then
    echo; echo "m1_e2e: $PASSES passed, $FAILS failed (ANON=OFF: replay skipped)"
    [ "$FAILS" -eq 0 ]
    exit $?
fi
echo "== contract replay"
echo "   waiting for uptime >= 65 s (replay smoke + OTA background check settle)"
for i in $(seq 1 90); do [ "$(api /api/status | jget 'd["uptimeSec"] >= 65')" = "True" ] && break; sleep 1; done
sleep 5
(cd "$REPO" && python3 -m tools.api_baseline.replay --deltas daemon/tests/contract/m0-deltas.json --deltas daemon/tests/contract/m1-deltas.json)
[ $? -eq 0 ] && ok "replay --deltas m0-deltas.json --deltas m1-deltas.json: 0 differences" || bad "replay with M0+M1 deltas"
# WS comparison with the T-2 baseline (telemetry masks data.assistant.lastError, see ws-normalize.json). Runs after the
# replay because the triggers leave a trace in the daemon state (assistant.lastError, lastWeather).
echo "== legacy /ws baseline comparison (ws_capture --check-against, ~75 s)"
WSDIR="$(mktemp -d)"
(cd "$REPO" && python3 -m tools.api_baseline.ws_capture --target "127.0.0.1:$FORWARD" --out "$WSDIR" \
    --check-against daemon/tests/contract/ws-baseline --deltas daemon/tests/contract/m0-deltas.json --deltas daemon/tests/contract/m1-deltas.json)
[ $? -eq 0 ] && ok "ws_capture --check-against ws-baseline (+ m0/m1 deltas): 0 differences" || bad "ws_capture --check-against ws-baseline"
rm -rf "$WSDIR"

echo
echo "m1_e2e: $PASSES passed, $FAILS failed"
[ "$FAILS" -eq 0 ]
