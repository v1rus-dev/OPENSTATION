#!/usr/bin/env python3
"""Capture the legacy `/ws` baseline of a live daemon (stdlib only).

Needs `adb forward tcp:18080 tcp:8080` (the daemon must have been up >= 60 s) and, for the alarm trigger,
`adb` to read the device clock. Connects to `/ws` with `Host: 127.0.0.1:8080`, triggers every event type the
legacy server can emit and stores one normalised sample per received type plus telemetry statistics:

  ws_capture.py --out daemon/tests/contract/ws-baseline          # normalised (repo baseline)
  ws_capture.py --out /tmp/ws2 --check-against daemon/tests/contract/ws-baseline    # exit 1 on any difference

The triggers leave state behind (assistant.lastError, ring/timer side effects): restart the daemon into the fresh-install
state (see m0_e2e.sh section 6) before running replay.py afterwards.

Event types that cannot be triggered in the emulator are listed in ws-normalize.json (`untriggerable`);
a type that is neither captured nor listed there is an error (nothing is skipped silently).
Normalisation: ws-normalize.json (`per_type` patterns; `inherit` reuses the HTTP patterns of normalize.json
for the `data` payload, e.g. telemetry == the `/api/status` body). Statistics (`telemetry-stats.json`) are informational.
"""
import argparse
import base64
import json
import os
import socket
import statistics
import struct
import subprocess
import sys
import threading
import time

from tools.api_baseline import capture as cap
from tools.api_baseline import normalize_lib as nl
from tools.api_baseline import replay

CONTRACT = os.path.join(cap.REPO, "daemon", "tests", "contract")
DEFAULT_CONFIG = os.path.join(CONTRACT, "ws-normalize.json")
BINARY = "binary_audio"  # pseudo type for binary PCM frames (opcode 0x02)
STATS_FILE = "telemetry-stats"


class WsReader(threading.Thread):
    """RFC 6455 client: handshake, answers pings, records (monotonic_time, opcode, payload) of data frames."""

    def __init__(self, target):
        super().__init__(daemon=True)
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
        self.buf = head.split(b"\r\n\r\n", 1)[1]
        self.sock.settimeout(1.0)
        self.frames, self.lock, self.stop_flag = [], threading.Lock(), False

    def _need(self, n):
        while len(self.buf) < n:
            if self.stop_flag:
                raise EOFError
            try:
                chunk = self.sock.recv(65536)
            except socket.timeout:
                continue
            if not chunk:
                raise EOFError
            self.buf += chunk
        data, self.buf = self.buf[:n], self.buf[n:]
        return data

    def run(self):
        try:
            while not self.stop_flag:
                b0, b1 = self._need(2)
                opcode, length = b0 & 0x0F, b1 & 0x7F
                if length == 126:
                    length = struct.unpack(">H", self._need(2))[0]
                elif length == 127:
                    length = struct.unpack(">Q", self._need(8))[0]
                payload = self._need(length)
                if opcode == 0x9:  # ping -> masked pong
                    mask = os.urandom(4)
                    masked = bytes(c ^ mask[i % 4] for i, c in enumerate(payload))
                    self.sock.sendall(bytes([0x8A, 0x80 | len(payload)]) + mask + masked)
                elif opcode in (0x1, 0x2):
                    with self.lock:
                        self.frames.append((time.monotonic(), opcode, payload))
                elif opcode == 0x8:
                    return
        except (EOFError, OSError):
            return

    def messages(self):
        """Decoded data frames: (t, type, message). Binary frames get the pseudo type BINARY."""
        with self.lock:
            frames = list(self.frames)
        out = []
        for t, opcode, payload in frames:
            if opcode == 0x2:
                out.append((t, BINARY, {"type": BINARY, "bytes": len(payload)}))
                continue
            try:
                msg = json.loads(payload.decode("utf-8"))
            except ValueError:
                msg = {"type": "_unparsable", "text": payload.decode("utf-8", "replace")}
            out.append((t, msg.get("type", "_untyped"), msg))
        return out

    def seen(self, mtype):
        return any(m[1] == mtype for m in self.messages())

    def wait_for(self, mtype, timeout):
        end = time.monotonic() + timeout
        while time.monotonic() < end:
            if self.seen(mtype):
                return True
            time.sleep(0.2)
        return False

    def close(self):
        self.stop_flag = True
        try:
            self.sock.close()
        except OSError:
            pass


def device_minute_after(seconds_ahead=0):
    """HH:MM of the device clock `seconds_ahead` seconds from now plus the seconds left until the next minute."""
    out = subprocess.check_output(["adb", "shell", "date +%H:%M:%S"], text=True).strip()
    h, m, s = (int(x) for x in out.split(":"))
    total = (h * 3600 + m * 60 + s + seconds_ahead) // 60 + 1  # the next full minute
    return "%02d:%02d" % ((total // 60) % 24, total % 60), 60 - s


def post(target, path, body):
    return cap.request(target, "POST", path, body=json.dumps(body))


def trigger_all(target, ws, a):
    """Drive every trigger of the plan; returns {type: how it was triggered / why it is missing}."""
    notes = {}
    time.sleep(a.idle_secs)  # telemetry stats and heartbeat
    cap.request(target, "GET", "/api/weather")  # no `silent`: weather_event
    notes["weather_event"] = "GET /api/weather (no silent)"
    ws.wait_for("weather_event", 25)
    post(target, "/api/timers", {"seconds": 2, "label": "ws-capture"})
    notes["timer_fired"] = "POST /api/timers seconds=2"
    ws.wait_for("timer_fired", 10)
    post(target, "/api/alarms/stop", {})
    post(target, "/api/assistant/text", {"text": "ws-capture"})
    notes["assistant_event"] = "POST /api/assistant/text without key"
    ws.wait_for("assistant_event", 8)
    post(target, "/api/ota/check", {})
    notes["ota"] = "POST /api/ota/check"
    ws.wait_for("ota", 25)
    post(target, "/api/audio/capture_toggle", {"enabled": True})
    ws.wait_for(BINARY, 4)
    notes[BINARY] = "POST /api/audio/capture_toggle enabled=true"
    if not a.skip_alarm:
        hhmm, wait = device_minute_after()
        post(target, "/api/alarms", {"alarms": [{"id": 1, "time": hhmm, "days": [False] * 7, "label": "ws-capture",
                                                 "enabled": True, "sound": "chime"}]})
        notes["alarm_fired"] = "POST /api/alarms at the next device minute (%s)" % hhmm
        ws.wait_for("alarm_fired", wait + 15)
        post(target, "/api/alarms/stop", {})
        post(target, "/api/alarms", {"alarms": []})
    time.sleep(1)
    return notes


def patterns(cfg, mtype, status_cfg):
    pats = list(cfg.get("per_type", {}).get(mtype, []))
    route = cfg.get("inherit", {}).get(mtype)
    if route:
        pats += ["data." + p for p in nl.patterns_for(status_cfg, route)]
    return pats


def _gap_stats(items):
    """items: [(t, comparable)] -> (gaps_ms, gaps_ms_of_unchanged_pairs)."""
    gaps = [(b[0] - a[0]) * 1000.0 for a, b in zip(items, items[1:])]
    same = [g for g, (x, y) in zip(gaps, zip(items, items[1:])) if x[1] == y[1]]
    return gaps, same


def telemetry_stats(msgs, cfg, status_cfg):
    """`raw_*`: payloads as a client sees them (identical to the previous one = the server heartbeat);
    `normalized_*`: after masking volatile fields (how often nothing meaningful changed)."""
    tel = [(t, m) for t, ty, m in msgs if ty == "telemetry"]
    if len(tel) < 3:
        return {"messages": len(tel)}
    gaps, raw_same = _gap_stats([(t, json.dumps(m, sort_keys=True)) for t, m in tel])
    _, norm_same = _gap_stats([(t, json.dumps(nl.normalize(m, patterns(cfg, "telemetry", status_cfg)), sort_keys=True))
                               for t, m in tel])
    return {"messages": len(tel), "min_interval_ms": round(min(gaps), 1),
            "raw_unchanged_ratio": round(len(raw_same) / len(gaps), 3),
            "heartbeat_interval_ms": round(statistics.median(raw_same), 1) if raw_same else None,
            "normalized_unchanged_ratio": round(len(norm_same) / len(gaps), 3),
            # From daemon/src/main.cpp (telemetry loop): a 200 ms tick, the payload is skipped while byte-identical to the
            # previous one and resent after 5 identical ticks. In the AVD ring/audio values change every tick, so
            # `heartbeat_interval_ms` (measured) is null there; the code value is what the adapter must reproduce.
            "code_tick_ms": 200, "code_heartbeat_ms": 1000}


def sample_key(mtype, msg):
    """One sample per type; assistant_event is split by `kind` (state/transcript/... differ in shape)."""
    return "%s.%s" % (mtype, msg["kind"]) if mtype == "assistant_event" and isinstance(msg.get("kind"), str) else mtype


def build_samples(msgs, cfg, status_cfg):
    samples = {}
    for _, mtype, msg in msgs:
        key = sample_key(mtype, msg)
        if key not in samples:
            samples[key] = {"type": mtype, "sample": nl.normalize(msg, patterns(cfg, mtype, status_cfg))}
        samples[key]["count"] = samples[key].get("count", 0) + 1
    return samples


def check_untriggerable(samples, cfg):
    """Every expected type is captured or explicitly listed as untriggerable; the listed ones must not appear."""
    expected = set(cfg["expected_types"])
    seen = {d["type"] for d in samples.values()}
    missing = sorted(expected - seen - set(cfg.get("untriggerable", {})))
    listed_but_seen = sorted(set(cfg.get("untriggerable", {})) & seen)
    problems = ["type %s not received and not listed under untriggerable" % t for t in missing]
    problems += ["type %s is listed as untriggerable but was received" % t for t in listed_but_seen]
    problems += ["unexpected type %s received (add it to expected_types)" % t for t in sorted(seen - expected)]
    return problems


def compare_dirs(a, b, deltas=None):
    """Differences between two capture directories. `deltas` (replay.load_deltas format): the `get_status` entries are
    expected changes of the telemetry payload (telemetry == /api/status), allowed as `sample.data.<path>`."""
    allowed = {"sample.data." + d["path"] for d in (deltas or {}).get("get_status", [])}
    problems = []
    names = sorted(f for f in set(os.listdir(a)) | set(os.listdir(b)) if f.endswith(".json") and f != STATS_FILE + ".json")
    for f in names:
        pa, pb = os.path.join(a, f), os.path.join(b, f)
        if not (os.path.exists(pa) and os.path.exists(pb)):
            problems.append("%s: only in %s" % (f, "first" if os.path.exists(pa) else "second"))
            continue
        with open(pa, encoding="utf-8") as fa, open(pb, encoding="utf-8") as fb:
            ja, jb = json.load(fa), json.load(fb)
        ja.pop("count", None)
        jb.pop("count", None)  # how many messages arrived is timing, not shape
        for d in nl.diff(ja, jb):
            if f == "telemetry.json" and d.split(":", 1)[0] in allowed:
                continue
            problems.append("%s: %s" % (f, d))
    return problems


def main(argv=None):
    ap = argparse.ArgumentParser()
    ap.add_argument("--target", default="127.0.0.1:18080")
    ap.add_argument("--out", required=True)
    ap.add_argument("--raw", action="store_true", help="do not normalise")
    ap.add_argument("--normalize", default=DEFAULT_CONFIG)
    ap.add_argument("--idle-secs", type=int, default=12, help="telemetry statistics window before the triggers")
    ap.add_argument("--skip-alarm", action="store_true", help="do not wait for alarm_fired (up to ~75 s)")
    ap.add_argument("--check-against", metavar="DIR", help="exit 1 if the capture differs from DIR")
    ap.add_argument("--deltas", nargs="?", action="append", const=os.path.join(CONTRACT, "m0-deltas.json"),
                    help="expected get_status deltas (like replay.py; repeatable); bare --deltas = m0-deltas.json")
    ap.add_argument("--wait-smoke", type=int, default=0)
    a = ap.parse_args(argv)
    cap.smoke(a.target, a.wait_smoke)
    with open(a.normalize, encoding="utf-8") as fh:
        cfg = json.load(fh)
    status_cfg = nl.load_config(nl.DEFAULT_CONFIG)
    if a.raw:
        cfg = dict(cfg, per_type={}, inherit={})
    ws = WsReader(a.target)
    ws.start()
    try:
        trigger_all(a.target, ws, a)
        msgs = ws.messages()
    finally:
        ws.close()
    samples = build_samples(msgs, cfg, status_cfg)
    problems = check_untriggerable(samples, cfg) if not a.raw else []
    os.makedirs(a.out, exist_ok=True)
    for mtype, doc in samples.items():
        with open(os.path.join(a.out, mtype + ".json"), "w", encoding="utf-8") as fh:
            json.dump(doc, fh, ensure_ascii=False, indent=1, sort_keys=True)
            fh.write("\n")
    with open(os.path.join(a.out, STATS_FILE + ".json"), "w", encoding="utf-8") as fh:
        json.dump(telemetry_stats(msgs, cfg, status_cfg), fh, indent=1, sort_keys=True)
        fh.write("\n")
    print("captured types: %s" % ", ".join("%s x%d" % (t, d["count"]) for t, d in sorted(samples.items())))
    if a.check_against:
        problems += ["DIFF " + p for p in compare_dirs(a.check_against, a.out, replay.load_deltas(a.deltas))]
    for p in problems:
        print(p)
    sys.exit(1 if problems else 0)


if __name__ == "__main__":
    main()
