import os
import re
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
    """The committed docs/api/legacy-routes.md must match the extractor output."""

    def setUp(self):
        self.routes = er.extract()
        with open(os.path.join(er.REPO, "docs/api/legacy-routes.md"), encoding="utf-8") as fh:
            self.rows = [[c.strip() for c in l.strip().strip("|").split("|")]
                         for l in fh if re.match(r"\| (GET|POST|ANY) ", l)]

    def test_route_sets_equal(self):
        self.assertEqual({(r["method"], r["path"]) for r in self.routes},
                         {(row[0], row[1].strip("`")) for row in self.rows})
        self.assertEqual(len(self.routes), len(self.rows))

    def test_columns_filled(self):
        for row in self.rows:
            self.assertEqual(10, len(row), row)
            self.assertTrue(row[3] and row[4] and row[5], row)  # route_id, callers, baseline
            self.assertTrue(row[5] == "yes" or row[5].startswith("no"), row)
            self.assertEqual(["M1-plan"] * 4, row[6:], row)

    def test_route_ids_unique(self):
        ids = [row[3] for row in self.rows]
        self.assertEqual(len(ids), len(set(ids)))

    def test_known_counts(self):
        self.assertGreaterEqual(len(self.routes), 90)


if __name__ == "__main__":
    unittest.main()
