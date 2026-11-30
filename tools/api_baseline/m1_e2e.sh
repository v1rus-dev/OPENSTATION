#!/usr/bin/env bash
# M1 emulator e2e: skeleton (T-2). Later tasks append their checks in the numbered sections below
# (T-5 router chain, T-9 /api/v1/info, T-12a/b WS, T-13 audio priorities, T-14 closing run).
#
#   tools/api_baseline/m1_e2e.sh --daemon <x86_64 SIM ALLOW_ANON_LOOPBACK=ON openstationd> [--expect-anon 0|1] [--skip-perf]
#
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
[ "$(api /api/status | jget 'd["uptimeSec"] >= 0')" = "True" ] && ok "daemon answers /api/status" || bad "daemon answers /api/status"

# ---------------------------------------------------------------- 1. router chain (T-5)
# ---------------------------------------------------------------- 2. /api/v1/info (T-9)
# ---------------------------------------------------------------- 3. legacy WS adapter (T-12a/T-12b)
# ---------------------------------------------------------------- 4. audio thread priorities (T-13)

# ---------------------------------------------------------------- last. contract replay (M0 + M1 deltas)
echo "== contract replay"
echo "   waiting for uptime >= 65 s (replay smoke + OTA background check settle)"
for i in $(seq 1 90); do [ "$(api /api/status | jget 'd["uptimeSec"] >= 65')" = "True" ] && break; sleep 1; done
sleep 5
(cd "$REPO" && python3 -m tools.api_baseline.replay --deltas daemon/tests/contract/m0-deltas.json --deltas daemon/tests/contract/m1-deltas.json)
[ $? -eq 0 ] && ok "replay --deltas m0-deltas.json --deltas m1-deltas.json: 0 differences" || bad "replay with M0+M1 deltas"

echo
echo "m1_e2e: $PASSES passed, $FAILS failed"
[ "$FAILS" -eq 0 ]
