"""T-7: one canonical rc_local block (scripts/templates/rc_local_block.sh) shared by the scripts and the daemon."""
import hashlib
import re
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

from scripts.tests._rc_template import GATE_HEADER, ROOT, TEMPLATE, gate_line_numbers

DEPLOY = ROOT / "scripts" / "deploy.ps1"
BUILD_IMAGES = ROOT / "scripts" / "build_service_images.ps1"
EMBED = ROOT / "daemon" / "tools" / "embed_text.py"
PS_TEMPLATE_REF = re.compile(r"templates[\\/]rc_local_block\.sh")


def read(p):
    return p.read_text(encoding="utf-8-sig")


class TemplateReferenceTest(unittest.TestCase):
    def test_both_scripts_use_the_template(self):
        for p in (DEPLOY, BUILD_IMAGES):
            self.assertRegex(read(p), PS_TEMPLATE_REF, p.name)

    def test_no_inline_daemon_blocks_in_scripts(self):
        # Only search markers inside the remote insertion script (inside a case pattern) may remain.
        for p in (DEPLOY, BUILD_IMAGES):
            for n, line in enumerate(read(p).splitlines(), 1):
                self.assertNotEqual(line.strip(), "# --- OPENSTATION DAEMON START ---", f"{p.name}:{n}")
                self.assertNotEqual(line.strip(), "# --- OPENSTATION DAEMON END ---", f"{p.name}:{n}")
        self.assertNotIn("cat <<'EOF' > /data/local/openstation/rc_block.sh", read(DEPLOY))
        self.assertNotIn("$rcBlock = @'", read(BUILD_IMAGES))

    def test_template_has_markers_and_lf_only(self):
        raw = TEMPLATE.read_bytes()
        self.assertNotIn(b"\r", raw)
        text = raw.decode("utf-8")
        self.assertEqual(text.splitlines()[0], "# --- OPENSTATION DAEMON START ---")
        self.assertEqual(text.splitlines()[-1], "# --- OPENSTATION DAEMON END ---")

    def test_template_syntax(self):
        r = subprocess.run(["sh", "-n", str(TEMPLATE)], capture_output=True, text=True)
        self.assertEqual(r.returncode, 0, r.stderr)

    def test_rom_seed_is_guarded_by_existence_check(self):
        self.assertIn('if [ -d "$OS_SYS" ]; then', TEMPLATE.read_text(encoding="utf-8"))


class EmbedTest(unittest.TestCase):
    def test_inc_hash_matches_template(self):
        with tempfile.TemporaryDirectory() as d:
            out = Path(d) / "generated" / "rc_local_block.inc"
            r = subprocess.run([sys.executable, "-I", str(EMBED), str(TEMPLATE), str(out)], capture_output=True, text=True)
            self.assertEqual(r.returncode, 0, r.stderr)
            inc = out.read_text(encoding="utf-8")
        want = hashlib.sha256(TEMPLATE.read_bytes()).hexdigest()
        self.assertEqual(inc.splitlines()[0], f"// sha256: {want}")
        # the literal carries the template verbatim
        self.assertIn(TEMPLATE.read_text(encoding="utf-8"), inc)

    def test_inc_is_not_stored_in_repo(self):
        # generated copies only live under build directories
        tracked = subprocess.run(["git", "ls-files", "*rc_local_block.inc"], cwd=ROOT, capture_output=True, text=True)
        self.assertEqual(tracked.stdout.strip(), "")

    def test_embed_rejects_cr(self):
        with tempfile.TemporaryDirectory() as d:
            src = Path(d) / "crlf.sh"
            src.write_bytes(b"echo a\r\n")
            r = subprocess.run([sys.executable, "-I", str(EMBED), str(src), str(Path(d) / "o.inc")], capture_output=True)
            self.assertNotEqual(r.returncode, 0)


class AdbTcpGateTest(unittest.TestCase):
    def setUp(self):
        self.lines = TEMPLATE.read_text(encoding="utf-8").splitlines()

    def test_every_tcp_line_is_inside_the_marker_gate(self):
        gated = gate_line_numbers(self.lines)
        self.assertTrue(gated, "gate block not found")
        bad = [f"{n}: {l.strip()}" for n, l in enumerate(self.lines, 1)
               if re.search(r"5555|adb\.tcp\.port", l) and n not in gated]
        self.assertEqual(bad, [])
        # the gate really contains the TCP setup, including the watchdog repair path
        self.assertGreaterEqual(sum(1 for n in gated if "5555" in self.lines[n - 1]), 6)

    def test_gate_header_is_unique(self):
        self.assertEqual(sum(1 for l in self.lines if l.strip() == GATE_HEADER), 1)

    def test_watchdog_loop_only_calls_gated_function(self):
        text = "\n".join(self.lines)
        self.assertIn("ensure_adb_props_and_gadget\n    sleep 10", text)

    def test_legacy_negative_marker_is_gone(self):
        self.assertNotIn("wifi_adb_disabled", "\n".join(self.lines))

    def _run_guard(self, with_marker):
        """Executes ensure_adb_props_and_gadget under stubbed getprop/setprop and returns the setprop log."""
        text = "\n".join(self.lines)
        start = text.index("  is_usb_adb_ok() {")
        end = text.index("  disable_wifi_power_save() {")
        funcs = text[start:end]
        start = text.index("  ensure_adb_props_and_gadget() {")
        end = text.index("  apply_setting_if_needed() {")
        funcs += text[start:end]
        with tempfile.TemporaryDirectory() as d:
            data = Path(d) / "data"
            data.mkdir()
            if with_marker:
                (data / "adb_tcp_enabled").write_text("")
            (data / "pause_usb_guard").write_text("")  # stops the repair loop after the property block
            log = Path(d) / "log"
            funcs = funcs.replace("/data/local/openstation", str(data))
            script = (
                f'LOG="{log}"\n'
                'getprop() { echo ""; }\n'
                'setprop() { echo "setprop $*" >> "$LOG"; }\n'
                'start() { echo "start $*" >> "$LOG"; }\n'
                'stop() { echo "stop $*" >> "$LOG"; }\n'
                'sleep() { :; }\n'
                + funcs + "\nensure_adb_props_and_gadget\n: >> \"$LOG\"\n"
            )
            r = subprocess.run(["sh", "-c", script], capture_output=True, text=True, timeout=30)
            self.assertEqual(r.returncode, 0, r.stderr)
            return log.read_text()

    def test_guard_does_not_enable_tcp_without_marker(self):
        out = self._run_guard(with_marker=False)
        self.assertNotIn("5555", out)
        self.assertNotIn("adb.tcp.port", out)

    def test_guard_enables_tcp_with_marker(self):
        out = self._run_guard(with_marker=True)
        self.assertIn("setprop persist.adb.tcp.port 5555", out)
        self.assertIn("setprop service.adb.tcp.port 5555", out)


class ImageAndConfigModeTest(unittest.TestCase):
    def test_images_do_not_write_adb_tcp_props(self):
        for n, line in enumerate(read(BUILD_IMAGES).splitlines(), 1):
            self.assertFalse(re.search(r"printf\s.*adb\.tcp\.port=", line), f"build_service_images.ps1:{n}")
            self.assertNotIn("adb.tcp.port=5555", line)

    def test_config_json_is_never_chmod_644(self):
        pat = re.compile(r"chmod\s+(0?644|a\+r\S*|0?666)\s+\S*config\.json")
        for p in (DEPLOY, BUILD_IMAGES, TEMPLATE):
            for n, line in enumerate(read(p).splitlines(), 1):
                self.assertIsNone(pat.search(line), f"{p.name}:{n}")
        self.assertIn('chmod 600 "$OS_DATA/config.json"', TEMPLATE.read_text(encoding="utf-8"))
        self.assertRegex(read(DEPLOY), r"chmod 600 /data/local/openstation/config\.json")


class DeployScriptTest(unittest.TestCase):
    def setUp(self):
        self.text = read(DEPLOY)

    def test_no_lan_web_remote_hints(self):
        self.assertNotIn(":8080", self.text)
        self.assertNotIn("station-max.local", self.text)

    def test_keep_wifi_adb_switch(self):
        self.assertRegex(self.text, r"\[switch\]\$KeepWifiAdb")
        self.assertRegex(self.text, r"wifiAdbEnabled\s*=\s*\$true")
        self.assertIn("touch /data/local/openstation/adb_tcp_enabled", self.text)

    def test_tcp_probe_only_with_keep_wifi_adb(self):
        i = self.text.index("$tcpProbeSnippet = @'")
        guard = self.text[:i].rsplit("\n", 3)
        self.assertTrue(any("if ($KeepWifiAdb)" in g for g in guard))
        # the probe script itself defaults to OK and gets the check injected
        self.assertIn("tcp5555_ok=1\n__TCP_PROBE__", self.text.replace("\r\n", "\n"))

    def test_deploy_does_not_force_tcp_props(self):
        for n, line in enumerate(self.text.splitlines(), 1):
            self.assertFalse(re.search(r"setprop\s+(persist|service)\.adb\.tcp\.port\s+5555", line), f"deploy.ps1:{n}")

    def test_gemini_key_goes_to_secrets_json_0600(self):
        t = self.text
        self.assertNotRegex(t, r"geminiApiKey\s*=\s*\$")
        self.assertNotIn('-NotePropertyName "geminiApiKey"', t)
        self.assertIn("gemini_api_key", t)
        self.assertRegex(t, r"umask 077 && echo \$b64 \| base64 -d > \$tmp && chmod 600 \$tmp && mv -f \$tmp /data/local/openstation/secrets\.json")


if __name__ == "__main__":
    unittest.main()
