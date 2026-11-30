#!/usr/bin/env bash
# Local/CI check of docs/api/openapi-v1.yaml: Redocly lint + npm audit + bundle to JSON + route comparison with the
# daemon (v1_routes_dump). Exit code 0 = all green.
#   tools/openapi/check.sh [--dump <v1_routes_dump binary>]
# Without --dump the host binary is built in a scratch dir ($OPENAPI_BUILD_DIR or a mktemp dir).
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
REPO="$(cd "$HERE/../.." && pwd)"
DUMP=""
if [ "${1:-}" = "--dump" ]; then DUMP="$2"; fi
export REDOCLY_TELEMETRY=off
cd "$HERE"
[ -x node_modules/.bin/redocly ] || npm ci --ignore-scripts

npx --no-install redocly lint --config "$REPO/docs/api/redocly.yaml" --format github-actions "$REPO/docs/api/openapi-v1.yaml"
npm audit --audit-level=moderate

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
if [ -z "$DUMP" ]; then
    BUILD="${OPENAPI_BUILD_DIR:-$WORK/build}"
    cmake -S "$REPO/daemon" -B "$BUILD" -DOPENSTATION_BUILD_TESTS=ON >/dev/null
    cmake --build "$BUILD" --target v1_routes_dump -j"$(nproc)" >/dev/null
    DUMP="$BUILD/v1_routes_dump"
fi
npx --no-install redocly bundle --config "$REPO/docs/api/redocly.yaml" --ext json -o "$WORK/openapi.json" "$REPO/docs/api/openapi-v1.yaml"
python3 -I "$HERE/openapi_routes_test.py" "$DUMP" "$WORK/openapi.json"
