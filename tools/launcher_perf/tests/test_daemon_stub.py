import http.client
import json
import socket
import tempfile
import unittest
from pathlib import Path

from tools.launcher_perf import daemon_stub as ds


class DaemonStubTest(unittest.TestCase):
    def test_baseline_routes_loaded(self):
        r = ds.load_routes()
        self.assertIn(("GET", "/api/status"), r)
        self.assertNotIn(("GET", "/api/__unknown__"), r)

    def test_server_answers_and_404(self):
        log = []
        srv = ds.start_http(0, ds.load_routes(), log)
        try:
            self.assertEqual(srv.server_address[0], "127.0.0.1")
            port = srv.server_address[1]
            c = http.client.HTTPConnection("127.0.0.1", port, timeout=5)
            c.request("GET", "/api/status?a=1")
            r = c.getresponse()
            self.assertEqual(r.status, 200)
            self.assertIn("alarms", json.loads(r.read()))
            c = http.client.HTTPConnection("127.0.0.1", port, timeout=5)
            c.request("POST", "/api/music/state", body=b"{}")
            self.assertEqual(c.getresponse().status, 404)  # POST отсутствует в baseline
            c = http.client.HTTPConnection("127.0.0.1", port, timeout=5)
            c.request("GET", "/nope")
            self.assertEqual(c.getresponse().status, 404)
        finally:
            srv.shutdown()
            srv.server_close()
        self.assertEqual([x[2] for x in log], [200, 404, 404])

    def test_udp_scenario_validation_and_order(self):
        with tempfile.TemporaryDirectory() as d:
            p = Path(d) / "s.json"
            p.write_text(json.dumps([{"at": 2, "msg": {"cmd": "b"}}, {"at": 1, "msg": {"cmd": "a"}}]))
            items = ds.load_udp_scenario(p)
            self.assertEqual([i["msg"]["cmd"] for i in items], ["a", "b"])
            p.write_text(json.dumps([{"at": 1, "msg": {"x": 1}}]))
            with self.assertRaises(ValueError):
                ds.load_udp_scenario(p)

    def test_scenario_timing_uses_injected_clock(self):
        slept, sent, t = [], [], [0.0]

        def sleep(s):
            slept.append(s)
            t[0] += s

        ds.run_udp_scenario([{"at": 1.0, "msg": {"cmd": "a"}}, {"at": 1.5, "msg": {"cmd": "b"}}], sent.append, sleep, lambda: t[0])
        self.assertEqual(sent, [{"cmd": "a"}, {"cmd": "b"}])
        self.assertEqual(slept, [1.0, 0.5])

    def test_udp_direct_and_adb_command(self):
        rx = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        rx.bind(("127.0.0.1", 0))
        rx.settimeout(3)
        ds.send_udp({"cmd": "go_home"}, "direct", port=rx.getsockname()[1])
        self.assertEqual(json.loads(rx.recv(100)), {"cmd": "go_home"})
        rx.close()
        cmd = ds.adb_udp_command({"cmd": "x'y"})
        self.assertIn("toybox nc -u", cmd)
        self.assertIn("127.0.0.1 8086", cmd)

    def test_overrides(self):
        r = ds.apply_overrides(ds.load_routes(), ["get_status:config.setupCompleted=true"])
        self.assertIs(r[("GET", "/api/status")]["body"]["config"]["setupCompleted"], True)
        for bad in ("get_status:config.nope=1", "nope:a=1", "get_status"):
            with self.assertRaises(ValueError):
                ds.apply_overrides(ds.load_routes(), [bad])

    def test_self_test(self):
        self.assertEqual(ds.self_test(), 0)


if __name__ == "__main__":
    unittest.main()
