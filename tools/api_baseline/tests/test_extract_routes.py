import os
import re
import subprocess
import sys
import tempfile
import unittest

from tools.api_baseline import extract_routes as er

FIXTURE = '''
    [&](const HttpRequest& req) -> HttpResponse {
        if (req.method == "GET" && req.path == "/api/status") { return a; }
        if (req.path == "/api/dispatch" || req.path.rfind("/api/sub/", 0) == 0) {
            if (req.path == "/api/sub/x") { return b; }
        }
        if (req.path == "/api/items" && req.method == "GET") { return c; }
        if (req.path.rfind("/api/plug/", 0) == 0 && req.method == "POST") {
            if (req.path == "/api/plug/install") { return d; }
            if (req.path == "/api/plug/a" || req.path == "/api/plug/b") { return e; }
        }
        if (req.path == "/api/timers" || req.path == "/api/timers/cancel") { return f; }
        if (req.method == "POST" && (req.path == "/api/x/stop" || req.path == "/api/x/snooze")) { return g; }
        if (req.method == "GET" && req.path == "/api/dup") { return h; }
        if (req.path == "/api/dup") { nested(); }
        if (x.path != "/api/not_a_route") { }
    }
'''

SPOTIFY = '''
    if (request.method == "GET" && request.path == "/api/s/status") return 1;
    if (request.method != "POST") return error();
    if (request.path == "/api/s/login") return 2;
'''


class ExtractTextTest(unittest.TestCase):
    def pairs(self, text):
        return {(r["method"], r["path"], r["kind"]) for r in er.extract_text(text, "f.cpp")}

    def test_exact_and_prefix_with_methods(self):
        got = self.pairs(FIXTURE)
        self.assertIn(("GET", "/api/status", "exact"), got)
        self.assertIn(("GET", "/api/items", "exact"), got)
        self.assertIn(("POST", "/api/plug/", "prefix"), got)
        self.assertIn(("ANY", "/api/sub/", "prefix"), got)

    def test_inherited_and_overridden_methods(self):
        got = self.pairs(FIXTURE)
        for p in ("/api/plug/install", "/api/plug/a", "/api/plug/b", "/api/x/stop", "/api/x/snooze"):
            self.assertIn(("POST", p, "exact"), got)
        self.assertIn(("GET", "/api/timers", "exact"), got)
        self.assertIn(("POST", "/api/timers", "exact"), got)
        self.assertIn(("POST", "/api/timers/cancel", "exact"), got)

    def test_delegated_nested_and_negative_paths_skipped(self):
        got = self.pairs(FIXTURE)
        self.assertNotIn(("ANY", "/api/dispatch", "exact"), got)
        self.assertNotIn(("ANY", "/api/sub/x", "exact"), got)
        self.assertNotIn(("ANY", "/api/dup", "exact"), got)
        self.assertEqual(1, sum(1 for g in got if g[1] == "/api/dup"))
        self.assertFalse(any(g[1] == "/api/not_a_route" for g in got))

    def test_post_only_guard(self):
        got = self.pairs(SPOTIFY)
        self.assertIn(("GET", "/api/s/status", "exact"), got)
        self.assertIn(("POST", "/api/s/login", "exact"), got)

    def test_route_id(self):
        r = dict(method="GET", path="/api/system/dns/latency", kind="exact")
        self.assertEqual("get_system_dns_latency", er.route_id(r))
        r = dict(method="ANY", path="/api/music/spotify/", kind="prefix")
        self.assertEqual("any_music_spotify_prefix", er.route_id(r))


class LegacyRoutesTableTest(unittest.TestCase):
    """The committed docs/api/legacy-routes.md must match the extractor output for a78d326."""

    @classmethod
    def setUpClass(cls):
        cls.routes = er.extract(er.REPO, "a78d326")
        cls.policy = er.load_policy()
        with open(os.path.join(er.REPO, "docs/api/legacy-routes.md"), encoding="utf-8") as fh:
            cls.text = fh.read()
        cls.rows = [[c.strip() for c in l.strip().strip("|").split("|")]
                    for l in cls.text.splitlines() if re.match(r"\| (GET|POST|ANY) ", l)]

    def test_markdown_byte_equal_to_extractor_output(self):
        out = subprocess.run([sys.executable, "-m", "tools.api_baseline.extract_routes", "--rev", "a78d326",
                              "--markdown"], cwd=er.REPO, check=True, capture_output=True).stdout
        with open(os.path.join(er.REPO, "docs/api/legacy-routes.md"), "rb") as fh:
            self.assertEqual(fh.read(), out)

    def test_route_sets_equal(self):
        self.assertEqual({(r["method"], r["path"]) for r in self.routes},
                         {(row[0], row[1].strip("`")) for row in self.rows})
        self.assertEqual(len(self.routes), len(self.rows))

    def test_known_counts(self):
        self.assertEqual(97, len(self.routes))
        self.assertEqual(95, sum(1 for r in self.routes if r["kind"] == "exact"))
        self.assertEqual(2, sum(1 for r in self.routes if r["kind"] == "prefix"))

    def test_columns_filled_from_policy(self):
        self.assertNotIn("M1-plan", self.text)
        for row in self.rows:
            self.assertEqual(10, len(row), row)
            self.assertTrue(all(row[3:]), row)
            self.assertTrue(row[5] == "yes" or row[5].startswith("no"), row)
            e = self.policy[row[3].strip("`")]
            self.assertEqual("`%s`" % e["scope"], row[6])
            self.assertEqual(e["step_up"], row[7])
            self.assertEqual(e["local_token"], row[8])
            self.assertTrue(row[9].startswith(e["web_token"]), row)

    def test_route_ids_unique(self):
        ids = [row[3] for row in self.rows]
        self.assertEqual(len(ids), len(set(ids)))

    def test_policy_covers_exactly_the_table(self):
        self.assertEqual({er.route_id(r) for r in self.routes}, set(self.policy))
        er.validate_policy(self.routes, self.policy)

    def test_policy_missing_or_extra_entry_is_rejected(self):
        missing = dict(self.policy)
        missing.pop("get_status")
        with self.assertRaisesRegex(er.PolicyError, "no policy entry for route_id get_status"):
            er.validate_policy(self.routes, missing)
        extra = dict(self.policy, bogus_route=self.policy["get_status"])
        with self.assertRaisesRegex(er.PolicyError, "bogus_route"):
            er.validate_policy(self.routes, extra)

    def test_policy_incomplete_entry_is_rejected(self):
        broken = {k: dict(v) for k, v in self.policy.items()}
        del broken["get_status"]["scope"]
        broken["post_config"]["step_up"] = "maybe"
        with self.assertRaises(er.PolicyError) as cm:
            er.validate_policy(self.routes, broken)
        self.assertIn("get_status: missing scope", str(cm.exception))
        self.assertIn("post_config: invalid step_up", str(cm.exception))

    def test_every_mutating_admin_route_requires_step_up(self):
        # Inversion of AC-29 at the data level: the only admin routes without step-up are GET /api/logs
        # (explicit spec exception) and nothing else; predicate:* is accepted (ota_check_repo & co).
        for r in self.routes:
            e = self.policy[er.route_id(r)]
            if e["scope"] == "admin" and e["step_up"] == "no":
                self.assertEqual(("GET", "/api/logs"), (r["method"], r["path"]))

    def test_body_limits(self):
        for rid, e in self.policy.items():
            if rid == "post_apps_install":
                self.assertEqual((160 * 1024 * 1024, True), (e["body_limit"], e["body_file"]))
            elif rid == "post_bootanim_upload":
                self.assertEqual((24 * 1024 * 1024, False), (e["body_limit"], e["body_file"]))
            else:
                self.assertEqual((2097152, False), (e["body_limit"], e["body_file"]), rid)

    def test_web_message_for_admin_routes_called_from_web(self):
        cm = er.callers(self.routes, er.REPO, "a78d326")
        for r in self.routes:
            e = self.policy[er.route_id(r)]
            if e["scope"] == "admin" and "web" in cm[(r["method"], r["path"])]:
                self.assertEqual("403-with-message", e["web_token"])
                self.assertTrue(e["web_message"].startswith("Настройки → "), er.route_id(r))

    def test_local_admin_routes_are_admin_and_allowed(self):
        for rid, e in self.policy.items():
            if e["local_admin"]:
                self.assertTrue(e["scope"] == "admin" or e["scope"].startswith("predicate:"), rid)
                self.assertNotEqual("403", e["local_token"], rid)

    def test_owner_decisions_r1_review(self):
        # Owner decisions 2026-11-30: dns -> native token allowed, local_admin without step-up (local_token allowed);
        # wifi_adb -> native token allowed but always with step-up (local_token step-up). Both keep step_up=yes for other tokens.
        dns, adb = self.policy["post_system_dns"], self.policy["post_system_wifi_adb"]
        self.assertEqual(("admin", "yes", "allowed", True), (dns["scope"], dns["step_up"], dns["local_token"], dns["local_admin"]))
        self.assertEqual(("admin", "yes", "step-up", True), (adb["scope"], adb["step_up"], adb["local_token"], adb["local_admin"]))

    def test_assistant_trigger_scope_is_any_of_control_spotter(self):
        self.assertEqual("control,spotter", self.policy["post_assistant_trigger"]["scope"])
        for ok in ("control,spotter", "read", "predicate:config_keys"):
            self.assertTrue(er.SCOPE_RE.match(ok), ok)
        for bad in ("control,", ",spotter", "control,bogus", "control spotter", "control|spotter", "predicate:a,read"):
            self.assertFalse(er.SCOPE_RE.match(bad), bad)

    def test_rev_reads_git_not_working_tree(self):
        with tempfile.TemporaryDirectory() as d:
            subprocess.run(["git", "init", "-q", d], check=True)
            for rel, body in (("daemon/src/main.cpp", 'if (req.method == "GET" && req.path == "/api/x") {}\n'),
                              ("daemon/src/net/spotify_music.cpp", "\n")):
                os.makedirs(os.path.dirname(os.path.join(d, rel)), exist_ok=True)
                with open(os.path.join(d, rel), "w") as fh:
                    fh.write(body)
            subprocess.run(["git", "-C", d, "add", "."], check=True)
            subprocess.run(["git", "-C", d, "-c", "user.name=t", "-c", "user.email=t@t", "-c", "commit.gpgsign=false",
                            "commit", "-qm", "x"], check=True)
            with open(os.path.join(d, "daemon/src/main.cpp"), "w") as fh:
                fh.write("// route table moved out\n")  # working tree no longer has the route
            self.assertEqual([("GET", "/api/x")], [(r["method"], r["path"]) for r in er.extract(d, "HEAD")])


if __name__ == "__main__":
    unittest.main()
