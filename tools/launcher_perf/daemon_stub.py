#!/usr/bin/env python3
"""Эмуляция демона для замеров на устройстве без демона (Mi Box 4).

HTTP: на 127.0.0.1 хоста отвечает записанными ответами daemon/tests/contract/baseline/ (метод + путь; запрос
игнорируется; неизвестный путь -> 404). UDP: по сценарию шлёт события на 8086 лаунчера.

  daemon_stub.py [--port 8080] [--set get_status:config.setupCompleted=true] [--udp-scenario file.json] [--udp-mode adb --serial S]
  daemon_stub.py --self-test
На устройстве: `adb reverse tcp:8080 tcp:8080` (HTTP). UDP по adb reverse не ходит — режим `adb` шлёт пакет
командой `toybox nc -u` на самом устройстве в 127.0.0.1:8086.
Сценарий UDP: [{"at": 1.5, "msg": {"cmd": "weather_event", ...}}, ...] (at — секунды от старта).
"""
import argparse
import json
import shlex
import socket
import subprocess
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

REPO = Path(__file__).resolve().parents[2]
BASELINE = REPO / "daemon/tests/contract/baseline"
BIND = "127.0.0.1"  # только loopback


def load_routes(baseline_dir=BASELINE):
    """{(METHOD, path): запись}. Запись с путём `/api/__unknown__` — образец 404, в карту не входит."""
    routes = {}
    for f in sorted(Path(baseline_dir).glob("*.json")):
        rec = json.loads(f.read_text(encoding="utf-8"))
        if rec.get("route_id") == "get_unknown":
            continue
        routes[(rec["method"].upper(), rec["path"])] = rec
    return routes


def apply_overrides(routes, specs):
    """`route_id:dotted.path=<json>` -> правка тела ответа (например, `get_status:config.setupCompleted=true`).

    Нужна для измерений: записанный baseline снят на «чистой» станции, где лаунчер открывает мастер настройки.
    """
    for spec in specs or []:
        try:
            target, value = spec.split("=", 1)
            rid, path = target.split(":", 1)
            value = json.loads(value)
        except ValueError:
            raise ValueError("ожидается route_id:path=json, получено %r" % spec)
        recs = [r for r in routes.values() if r["route_id"] == rid]
        if not recs:
            raise ValueError("нет маршрута %s" % rid)
        node = recs[0]["body"]
        keys = path.split(".")
        for k in keys[:-1]:
            node = node[k]
        if keys[-1] not in node:
            raise ValueError("нет поля %s в %s" % (path, rid))
        node[keys[-1]] = value
    return routes


def make_handler(routes, log=None):
    class H(BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.0"

        def _serve(self):
            path = self.path.split("?", 1)[0]
            n = int(self.headers.get("Content-Length") or 0)
            if n:
                self.rfile.read(min(n, 1 << 20))
            rec = routes.get((self.command, path))
            if rec is None:
                status, ctype, body = 404, "application/json", b'{"error":"unknown endpoint"}'
            else:
                status, ctype = rec["status"], rec["content_type"]
                b = rec["body"]
                body = (b if isinstance(b, str) else json.dumps(b, ensure_ascii=False)).encode("utf-8")
            if log is not None:
                log.append((self.command, path, status))
            self.send_response(status)
            self.send_header("Content-Type", ctype)
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

        do_GET = do_POST = do_PUT = do_DELETE = _serve

        def log_message(self, *a):
            pass

    return H


def start_http(port=8080, routes=None, log=None):
    srv = ThreadingHTTPServer((BIND, port), make_handler(routes if routes is not None else load_routes(), log))
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    return srv


def load_udp_scenario(path):
    items = json.loads(Path(path).read_text(encoding="utf-8"))
    for it in items:
        if not isinstance(it.get("msg"), dict) or "cmd" not in it["msg"] or not isinstance(it.get("at"), (int, float)):
            raise ValueError("запись UDP-сценария без at/msg.cmd: %r" % it)
    return sorted(items, key=lambda i: i["at"])


def adb_udp_command(msg, port=8086):
    """Команда оболочки устройства, шлющая JSON в 127.0.0.1:port."""
    return "echo %s | toybox nc -u -w1 127.0.0.1 %d" % (shlex.quote(json.dumps(msg, ensure_ascii=False)), port)


def send_udp(msg, mode="direct", host=BIND, port=8086, serial=None):
    if mode == "adb":
        subprocess.run(["adb"] + (["-s", serial] if serial else []) + ["shell", adb_udp_command(msg, port)],
                       capture_output=True, timeout=15)
        return
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        s.sendto(json.dumps(msg, ensure_ascii=False).encode("utf-8"), (host, port))
    finally:
        s.close()


def run_udp_scenario(items, sender, sleep=time.sleep, clock=time.monotonic):
    t0 = clock()
    for it in items:
        delay = it["at"] - (clock() - t0)
        if delay > 0:
            sleep(delay)
        sender(it["msg"])


def self_test():
    routes = load_routes()
    assert routes, "baseline пуст"
    log = []
    srv = start_http(0, routes, log)
    port = srv.server_address[1]
    assert srv.server_address[0] == BIND, "сервер должен слушать только 127.0.0.1"
    import http.client
    try:
        for (method, path), rec in routes.items():
            c = http.client.HTTPConnection(BIND, port, timeout=5)
            c.request(method, path + "?x=1", body=b"{}" if method == "POST" else None)
            r = c.getresponse()
            data = r.read()
            assert r.status == rec["status"], (path, r.status)
            assert json.loads(data) == rec["body"], path
            c.close()
        c = http.client.HTTPConnection(BIND, port, timeout=5)
        c.request("GET", "/api/__nope__")
        assert c.getresponse().status == 404
    finally:
        srv.shutdown()
        srv.server_close()
    rx = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    rx.bind((BIND, 0))
    rx.settimeout(3)
    got = []
    items = [{"at": 0.0, "msg": {"cmd": "go_home"}}, {"at": 0.05, "msg": {"cmd": "volume_set", "value": 5}}]
    run_udp_scenario(items, lambda m: send_udp(m, "direct", BIND, rx.getsockname()[1]))
    for _ in items:
        got.append(json.loads(rx.recv(4096)))
    rx.close()
    assert [g["cmd"] for g in got] == ["go_home", "volume_set"]
    print("self-test OK: %d маршрутов, 404, UDP" % len(routes))
    return 0


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--port", type=int, default=8080)
    ap.add_argument("--baseline", default=str(BASELINE))
    ap.add_argument("--set", action="append", default=[], metavar="ROUTE_ID:PATH=JSON")
    ap.add_argument("--udp-scenario")
    ap.add_argument("--udp-mode", choices=["direct", "adb"], default="adb")
    ap.add_argument("--serial")
    ap.add_argument("--self-test", action="store_true")
    a = ap.parse_args(argv)
    if a.self_test:
        return self_test()
    routes = apply_overrides(load_routes(a.baseline), a.set)
    srv = start_http(a.port, routes)
    print("daemon_stub: http://%s:%d, маршрутов: %d" % (BIND, srv.server_address[1], len(routes)), flush=True)
    if a.udp_scenario:
        items = load_udp_scenario(a.udp_scenario)
        threading.Thread(target=run_udp_scenario, args=(items, lambda m: send_udp(m, a.udp_mode, serial=a.serial)),
                         daemon=True).start()
    try:
        while True:
            time.sleep(3600)
    except KeyboardInterrupt:
        return 0


if __name__ == "__main__":
    sys.exit(main())
