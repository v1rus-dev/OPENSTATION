#!/usr/bin/env python3
"""Capture the legacy API baseline (stdlib only).

Requires `adb forward tcp:18080 tcp:8080` (or any reachable host:port). Every request sends
`Host: 127.0.0.1:8080` explicitly so the capture stays valid once the daemon starts checking Host.

  capture.py --out daemon/tests/contract/baseline            # normalised (repo baseline)
  capture.py --out /tmp/cap1 --raw                           # unnormalised, for diffing runs
"""
import argparse
import http.client
import json
import os
import re
import sys
import time

from tools.api_baseline import normalize_lib as nl

REPO = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
ROUTES_MD = os.path.join(REPO, "docs", "api", "legacy-routes.md")
HOST_HEADER = "127.0.0.1:8080"
QUERIES = {"get_weather": "silent=1"}
UNKNOWN = {"route_id": "get_unknown", "method": "GET", "path": "/api/__unknown__"}
MIN_UPTIME_SEC = 60


def baseline_routes(md=ROUTES_MD):
    """Rows of legacy-routes.md with `baseline: yes` (+ the unknown-path 404 check)."""
    routes = []
    with open(md, encoding="utf-8") as fh:
        for line in fh:
            if not re.match(r"\| (GET|POST|ANY) ", line):
                continue
            c = [x.strip() for x in line.strip().strip("|").split("|")]
            if c[5] == "yes":
                routes.append({"route_id": c[3].strip("`"), "method": c[0], "path": c[1].strip("`"),
                               "query": QUERIES.get(c[3].strip("`"), "")})
    routes.append(dict(UNKNOWN, query=""))
    return routes


def request(target, method, path, query="", body=None, timeout=15):
    host, port = target.rsplit(":", 1)
    conn = http.client.HTTPConnection(host, int(port), timeout=timeout)
    try:
        # putrequest(skip_host=True) + explicit header: the Host value must not depend on the forward port.
        conn.putrequest(method, path + ("?" + query if query else ""), skip_host=True)
        conn.putheader("Host", HOST_HEADER)
        conn.putheader("Connection", "close")
        data = body.encode() if isinstance(body, str) else body
        if data is not None:
            conn.putheader("Content-Type", "application/json")
            conn.putheader("Content-Length", str(len(data)))
        conn.endheaders(data)
        resp = conn.getresponse()
        raw = resp.read()
        return resp.status, resp.getheader("Content-Type", ""), raw
    finally:
        conn.close()


def decode(raw):
    try:
        return json.loads(raw.decode("utf-8"))
    except (ValueError, UnicodeDecodeError):
        return {"_text": raw.decode("utf-8", "replace")}


def snapshot(target, route):
    status, ctype, raw = request(target, route["method"], route["path"], route.get("query", ""))
    return {"route_id": route["route_id"], "method": route["method"], "path": route["path"],
            "query": route.get("query", ""), "status": status,
            "content_type": ctype.split(";")[0].strip(), "body": decode(raw)}


def warm_up(target):
    """status.lastWeather only exists after one weather request; make capture/replay order-independent."""
    request(target, "GET", "/api/weather", "silent=1")


def smoke(target, wait):
    """Daemon must answer /api/status and have been up >= MIN_UPTIME_SEC (its own uptimeSec)."""
    deadline = time.time() + wait
    while True:
        try:
            status, _, raw = request(target, "GET", "/api/status")
            up = decode(raw).get("uptimeSec", 0) if status == 200 else -1
        except OSError as exc:
            status, up = 0, -1
            err = exc
        if status == 200 and up >= MIN_UPTIME_SEC:
            return up
        if time.time() >= deadline:
            sys.exit("smoke failed: /api/status status=%s uptimeSec=%s (need 200 and >= %d)"
                     % (status, up, MIN_UPTIME_SEC))
        time.sleep(2)


def main(argv=None):
    ap = argparse.ArgumentParser()
    ap.add_argument("--target", default="127.0.0.1:18080")
    ap.add_argument("--out", required=True)
    ap.add_argument("--raw", action="store_true", help="do not normalise")
    ap.add_argument("--normalize", default=nl.DEFAULT_CONFIG)
    ap.add_argument("--wait-smoke", type=int, default=0, help="wait up to N s for the 60 s smoke")
    a = ap.parse_args(argv)
    up = smoke(a.target, a.wait_smoke)
    warm_up(a.target)
    cfg = nl.load_config(a.normalize)
    os.makedirs(a.out, exist_ok=True)
    n = 0
    for route in baseline_routes():
        if route["route_id"] in cfg["unstable"]:
            continue
        snap = snapshot(a.target, route)
        if not a.raw:
            snap["body"] = nl.normalize(snap["body"], nl.patterns_for(cfg, route["route_id"]))
        with open(os.path.join(a.out, route["route_id"] + ".json"), "w", encoding="utf-8") as fh:
            json.dump(snap, fh, ensure_ascii=False, indent=1, sort_keys=True)
            fh.write("\n")
        n += 1
    print("captured %d routes (daemon uptime %ds) -> %s" % (n, up, a.out))


if __name__ == "__main__":
    main()
