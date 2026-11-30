import tempfile
import unittest
from pathlib import Path

from tools.launcher_build import check_modules as cm


def section(project, config, lines):
    return f"------\nProject '{project}'\n------\n\n{config} - Compile classpath.\n" + "\n".join(lines) + "\n\n"


def graph(app_compile=(":design", ":daemon", ":player-api"), app_runtime=(":design", ":daemon", ":player-api", ":player"),
          player=(":daemon", ":player-api"), player_modules=(), libs=None):
    def deps(projects, modules=()):
        out = [f"+--- project '{p}'" if i < len(projects) else "" for i, p in enumerate(projects)]
        out += [f"+--- {m}:1.0" for m in modules]
        return out

    text = ""
    for config, projects in ((cm.COMPILE, app_compile), (cm.RUNTIME, app_runtime)):
        text += section(":app", config, deps(projects))
    for config in (cm.COMPILE, cm.RUNTIME):
        text += section(":player", config, deps(player, player_modules))
    for module in cm.LIBRARIES:
        for config in (cm.COMPILE, cm.RUNTIME):
            text += section(module, config, deps((libs or {}).get(module, ())))
    return cm.parse_dependencies(text)


class ParseTest(unittest.TestCase):
    def test_parse_real_shape(self):
        text = (
            "Project ':app'\n\nreleaseCompileClasspath - Compile classpath for '/release'.\n"
            "+--- org.jetbrains.kotlin:kotlin-stdlib:2.4.21\n|    \\--- org.jetbrains:annotations:13.0\n"
            "+--- project ':design'\n|    \\--- org.jetbrains.kotlin:kotlin-stdlib:2.4.21 (*)\n"
            "\\--- project :player-api\n"
        )
        d = cm.parse_dependencies(text)[(":app", "releaseCompileClasspath")]
        self.assertEqual(d["projects"], {":design", ":player-api"})
        self.assertIn("org.jetbrains.kotlin:kotlin-stdlib", d["modules"])


class GraphTest(unittest.TestCase):
    def test_ok(self):
        self.assertEqual(cm.check_graph(graph()), [])

    def test_player_on_app_compile(self):
        problems = cm.check_graph(graph(app_compile=(":design", ":daemon", ":player-api", ":player")))
        self.assertTrue(any("compile classpath :app" in p for p in problems))

    def test_player_missing_in_runtime(self):
        problems = cm.check_graph(graph(app_runtime=(":design", ":daemon", ":player-api")))
        self.assertTrue(any("runtime classpath" in p for p in problems))

    def test_compose_in_player(self):
        problems = cm.check_graph(graph(player_modules=("androidx.compose.ui:ui",)))
        self.assertTrue(any("Compose" in p for p in problems))

    def test_player_depends_on_design(self):
        problems = cm.check_graph(graph(player=(":daemon", ":design")))
        self.assertTrue(any(":design" in p for p in problems))

    def test_library_depends_on_app(self):
        problems = cm.check_graph(graph(libs={":daemon": (":app",)}))
        self.assertTrue(any(":daemon" in p and ":app" in p for p in problems))

    def test_missing_data_is_reported(self):
        self.assertTrue(cm.check_graph({}))


class LiteralsTest(unittest.TestCase):
    def test_daemon_main_allowed_elsewhere_not(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            main = root / "launcher-next/daemon/src/main/java"
            main.mkdir(parents=True)
            (main / "E.kt").write_text('const val HOST = "127.0.0.1"\n')
            other = root / "launcher-next/app/src/main"
            other.mkdir(parents=True)
            (other / "A.kt").write_text('val url = "http://x:8080/api"\n')
            build = root / "launcher-next/app/build"
            build.mkdir()
            (build / "gen.kt").write_text("127.0.0.1\n")
            test = root / "launcher-next/daemon/src/test"
            test.mkdir(parents=True)
            (test / "T.kt").write_text("val p = 8086\n")
            found = cm.scan_literals(root)
        self.assertEqual(len(found), 2, found)
        self.assertTrue(any("A.kt" in f for f in found))
        self.assertTrue(any("T.kt" in f for f in found))


if __name__ == "__main__":
    unittest.main()
