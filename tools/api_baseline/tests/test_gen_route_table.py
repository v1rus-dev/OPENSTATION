import hashlib
import os
import subprocess
import sys
import tempfile
import unittest
from unittest import mock

from tools.api_baseline import extract_routes as er
from tools.api_baseline import gen_route_table as gen


class GenRouteTableTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.routes = er.extract(er.REPO, "a78d326")
        cls.policy = er.load_policy()
        cls.text = gen.render(cls.routes, cls.policy)

    def entries(self):
        return [l for l in self.text.splitlines() if l.startswith("{")]

    def test_entry_count_and_shape(self):
        self.assertEqual(97, len(self.entries()))
        for l in self.entries():
            self.assertRegex(l, r'^\{"[A-Z]+", "/api/[^"]*", "(exact|prefix)", "[a-z0-9_]+", "[a-z:_,]+", '
                                r'"[a-z:_]+", \d+ULL, (true|false)\},$')

    def test_values_come_from_policy(self):
        line = [l for l in self.entries() if '"post_apps_install"' in l][0]
        self.assertIn('"admin", "yes", 167772160ULL, true}', line)
        line = [l for l in self.entries() if '"get_status"' in l][0]
        self.assertIn('"read", "no", 2097152ULL, false}', line)

    def test_cpp_string_escaping(self):
        self.assertEqual(r'"a\"b\\c\?\?="', gen.cpp_str('a"b\\c??='))
        self.assertEqual(r'"\320\237"', gen.cpp_str("П"))
        self.assertEqual('"plain/path_1"', gen.cpp_str("plain/path_1"))

    def test_deterministic_sha256(self):
        with tempfile.TemporaryDirectory() as d:
            digests = []
            for name in ("a.inc", "sub/b.inc"):
                out = os.path.join(d, name)
                subprocess.run([sys.executable, "-m", "tools.api_baseline.gen_route_table", "--out", out],
                               cwd=er.REPO, check=True)
                with open(out, "rb") as fh:
                    digests.append(hashlib.sha256(fh.read()).hexdigest())
            self.assertEqual(digests[0], digests[1])
            self.assertEqual(hashlib.sha256(self.text.encode("utf-8")).hexdigest(), digests[0])

    def test_extra_or_missing_route_id_is_an_error(self):
        missing = dict(self.policy)
        missing.pop("post_config")
        with self.assertRaises(er.PolicyError):
            gen.render(self.routes, missing)
        extra = dict(self.policy, not_a_route=self.policy["get_status"])
        with self.assertRaises(er.PolicyError):
            gen.render(self.routes, extra)

    def test_cli_exits_nonzero_and_writes_nothing_on_bad_policy(self):
        with tempfile.TemporaryDirectory() as d:
            out = os.path.join(d, "x.inc")
            with mock.patch.object(er, "load_policy", return_value={}):
                with self.assertRaises(SystemExit) as cm:
                    gen.main(["--out", out])
            self.assertNotEqual(0, cm.exception.code)
            self.assertIn("no policy entry", str(cm.exception.code))
            self.assertFalse(os.path.exists(out))


if __name__ == "__main__":
    unittest.main()
