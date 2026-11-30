import tempfile
import unittest
from pathlib import Path
from unittest import mock

from tools.launcher_build import verify_apk_signer as v

SHA = "ab" * 32
SHA_COLON = ":".join(["AB"] * 32)


def certs(dn, sha=SHA):
    return (f"Signer #1 certificate DN: {dn}\nSigner #1 certificate SHA-256 digest: {sha}\n"
            "Signer #1 certificate SHA-1 digest: 00\n")


class ParseTest(unittest.TestCase):
    def test_parse(self):
        self.assertEqual(v.parse_certs(certs("CN=Fork, O=X")), ("CN=Fork, O=X", SHA))

    def test_parse_colon_upper(self):
        self.assertEqual(v.parse_certs(certs("CN=A", SHA_COLON))[1], SHA)

    def test_parse_empty(self):
        with self.assertRaises(ValueError):
            v.parse_certs("")


class CheckTest(unittest.TestCase):
    def test_debug_rejected(self):
        self.assertFalse(v.check("next", "C=US, O=Android, CN=Android Debug", SHA, SHA)[0])

    def test_ci_key_rejected(self):
        self.assertFalse(v.check("next", "CN=OpenStation CI (disposable)", SHA, SHA)[0])

    def test_mismatch_rejected(self):
        self.assertFalse(v.check("next", "CN=Fork", SHA, "cd" * 32)[0])

    def test_match_ok(self):
        self.assertTrue(v.check("next", "CN=Fork", SHA, SHA)[0])

    def test_no_cert_file_rejected_with_message(self):
        ok, msgs = v.check("next", "CN=Fork", SHA, None)
        self.assertFalse(ok)
        self.assertIn("release-cert.sha256", "\n".join(msgs))

    def test_legacy_debug_warns_but_ok(self):
        ok, msgs = v.check("legacy", "CN=Android Debug", SHA, None)
        self.assertTrue(ok)
        self.assertIn("ПРЕДУПРЕЖДЕНИЕ", "\n".join(msgs))

    def test_legacy_real_key_no_warning(self):
        ok, msgs = v.check("legacy", "CN=Fork", SHA, None)
        self.assertTrue(ok)
        self.assertNotIn("ПРЕДУПРЕЖДЕНИЕ", "\n".join(msgs))


class ReadExpectedTest(unittest.TestCase):
    def test_missing_none(self):
        self.assertIsNone(v.read_expected("/nonexistent/release-cert.sha256"))

    def test_value_normalised(self):
        with tempfile.TemporaryDirectory() as d:
            p = Path(d, "c")
            p.write_text(SHA_COLON + "  # fork\n")
            self.assertEqual(v.read_expected(p), SHA)

    def test_empty_is_error(self):
        with tempfile.TemporaryDirectory() as d:
            p = Path(d, "c")
            p.write_text("\n")
            with self.assertRaises(ValueError):
                v.read_expected(p)


class MainTest(unittest.TestCase):
    def run_main(self, mode, out, rc=0, expected=SHA):
        with tempfile.TemporaryDirectory() as d:
            cf = Path(d, "c")
            if expected:
                cf.write_text(expected)
            proc = mock.Mock(returncode=rc, stdout=out, stderr="")
            with mock.patch.object(v.subprocess, "run", return_value=proc):
                return v.main(["--mode", mode, "--apk", "x.apk", "--apksigner", "as", "--cert-file", str(cf)])

    def test_next_match(self):
        self.assertEqual(self.run_main("next", certs("CN=Fork")), 0)

    def test_next_debug(self):
        self.assertEqual(self.run_main("next", certs("CN=Android Debug")), 1)

    def test_next_no_file(self):
        self.assertEqual(self.run_main("next", certs("CN=Fork"), expected=None), 1)

    def test_legacy_debug_ok(self):
        self.assertEqual(self.run_main("legacy", certs("CN=Android Debug"), expected=None), 0)

    def test_apksigner_failure(self):
        self.assertEqual(self.run_main("next", "", rc=1), 1)


if __name__ == "__main__":
    unittest.main()
