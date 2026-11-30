#!/usr/bin/env python3
"""Performance baseline of the daemon (stdlib only): p95 /api/status latency, VmRSS and CPU%
with 0 and 1 WebSocket client. N runs -> median and spread (min/max).

Needs `adb` (root shell) and the forward `tcp:18080 -> tcp:8080`.
CPU% is process CPU time / wall time over --cpu-secs (100% = one core), read from
/proc/<pid>/stat (utime+stime, CLK_TCK=100) and /proc/uptime on the device.
"""
import argparse
import base64
import json
import os
import socket
import statistics
import subprocess
import sys
import time

from tools.api_baseline import capture as cap

OUT = os.path.join(cap.REPO, "daemon", "tests", "contract", "perf-baseline.json")


def adb(cmd):
    return subprocess.check_output(["adb", "shell", cmd], text=True).strip()


def daemon_pid():
    return int(adb("pidof openstationd").split()[0])


def rss_kb(pid):
    for line in adb("cat /proc/%d/status" % pid).splitlines():
        if line.startswith("VmRSS:"):
            return int(line.split()[1])
    raise RuntimeError("no VmRSS")


def cpu_sample(pid):
    out = adb("cat /proc/%d/stat; cat /proc/uptime" % pid).splitlines()
    stat = out[0].rsplit(")", 1)[1].split()  # fields after the comm; utime=idx 11, stime=idx 12
    ticks = int(stat[11]) + int(stat[12])
    return ticks, float(out[1].split()[0])


def cpu_percent(pid, secs):
    t0, w0 = cpu_sample(pid)
    time.sleep(secs)
    t1, w1 = cpu_sample(pid)
    return round((t1 - t0) / 100.0 / (w1 - w0) * 100.0, 2)


def p95_status_ms(target, n=200):
    lat = []
    for _ in range(n):
        t = time.perf_counter()
        status, _, _ = cap.request(target, "GET", "/api/status")
        lat.append((time.perf_counter() - t) * 1000.0)
        assert status == 200
    lat.sort()
    return round(lat[int(0.95 * n) - 1], 3)


class WsClient:
    """Minimal RFC 6455 client: handshake only, then keep the socket open and drain frames."""

    def __init__(self, target):
        host, port = target.rsplit(":", 1)
        self.sock = socket.create_connection((host, int(port)), timeout=10)
        key = base64.b64encode(os.urandom(16)).decode()
        self.sock.sendall(("GET /ws HTTP/1.1\r\nHost: %s\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                           "Sec-WebSocket-Key: %s\r\nSec-WebSocket-Version: 13\r\n\r\n"
                           % (cap.HOST_HEADER, key)).encode())
        head = b""
        while b"\r\n\r\n" not in head:
            chunk = self.sock.recv(4096)
            if not chunk:
                raise RuntimeError("ws closed during handshake")
            head += chunk
        if b" 101 " not in head.split(b"\r\n", 1)[0]:
            raise RuntimeError("ws handshake failed: %r" % head[:80])
        self.sock.settimeout(0.2)

    def drain(self):
        try:
            self.sock.recv(65536)
        except socket.timeout:
            pass

    def close(self):
        self.sock.close()


def hold_ws(target, secs, pid):
    ws = WsClient(target)
    try:
        t0, w0 = cpu_sample(pid)
        end = time.time() + secs
        while time.time() < end:
            ws.drain()
        t1, w1 = cpu_sample(pid)
        return round((t1 - t0) / 100.0 / (w1 - w0) * 100.0, 2)
    finally:
        ws.close()


def summarize(values):
    return {"median": statistics.median(values), "min": min(values), "max": max(values), "runs": values}


# --compare (AC-19): threshold per metric = max(median * 1.2, median + floor); PASS if >= 80% of the runs
# (4 of 5) are at or below it. Floors: p95 /api/status +5 ms, CPU +1 percentage point, RSS +8 MB (8192 KB).
FLOORS = {"p95_status_ms": 5.0, "cpu_pct_ws0": 1.0, "cpu_pct_ws1": 1.0, "vmrss_kb": 8192}


def threshold(median, floor):
    return max(median * 1.2, median + floor)


def compare(baseline_metrics, runs):
    """-> (ok, lines). `baseline_metrics`: {metric: {"median": x}}; `runs`: {metric: [values]}."""
    ok, lines = True, []
    for metric, floor in FLOORS.items():
        limit = threshold(baseline_metrics[metric]["median"], floor)
        values = runs[metric]
        need = -(-len(values) * 4 // 5)  # ceil(0.8 * n): 4 of 5
        within = sum(1 for v in values if v <= limit)
        good = within >= need
        ok &= good
        lines.append("%s %s: %d/%d runs <= %.3f (median %s, floor +%s), need %d"
                     % ("PASS" if good else "FAIL", metric, within, len(values), limit,
                        baseline_metrics[metric]["median"], floor, need))
    return ok, lines


def main(argv=None):
    ap = argparse.ArgumentParser()
    ap.add_argument("--target", default="127.0.0.1:18080")
    ap.add_argument("--runs", type=int, default=5)
    ap.add_argument("--cpu-secs", type=int, default=60)
    ap.add_argument("--out", default=None, help="write results here (default: perf-baseline.json; not written with --compare)")
    ap.add_argument("--compare", metavar="BASELINE_JSON", help="compare the runs with a baseline file; exit 1 on regression")
    a = ap.parse_args(argv)
    cap.smoke(a.target, 90)
    pid = daemon_pid()
    runs = {"p95_status_ms": [], "vmrss_kb": [], "cpu_pct_ws0": [], "cpu_pct_ws1": []}
    for i in range(a.runs):
        runs["p95_status_ms"].append(p95_status_ms(a.target))
        runs["vmrss_kb"].append(rss_kb(pid))
        runs["cpu_pct_ws0"].append(cpu_percent(pid, a.cpu_secs))
        runs["cpu_pct_ws1"].append(hold_ws(a.target, a.cpu_secs, pid))
        print("run %d: %s" % (i + 1, {k: v[-1] for k, v in runs.items()}), flush=True)
    if a.compare:
        with open(a.compare, encoding="utf-8") as fh:
            ok, lines = compare(json.load(fh)["metrics"], runs)
        print("\n".join(lines))
        if a.out:
            write_result(a, pid, runs)
        sys.exit(0 if ok else 1)
    write_result(a, pid, runs)


def write_result(a, pid, runs):
    res = {"_doc": "Run of the daemon under test on AVD os28 (x86_64 emulator, NOT the device): median and spread of %d runs. "
                   "p95 over 200 sequential GET /api/status; VmRSS from /proc/<pid>/status; CPU%% (100 = one core) over %ds "
                   "with 0 and with 1 idle WebSocket client." % (a.runs, a.cpu_secs),
           "runs": a.runs, "cpu_window_s": a.cpu_secs, "pid": pid,
           "metrics": {k: summarize(v) for k, v in runs.items()}}
    with open(a.out or OUT, "w", encoding="utf-8") as fh:
        json.dump(res, fh, ensure_ascii=False, indent=1)
        fh.write("\n")


if __name__ == "__main__":
    main()
