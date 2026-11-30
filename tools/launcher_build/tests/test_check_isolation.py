import tempfile
import unittest
from pathlib import Path
from unittest import mock

from tools.launcher_build import check_isolation as ci

PROGRESS = """# P
## Журнал заморозки

Коммит заморозки: `abc1234`.
- `1111111` · критичное исправление · нет

## Learnings
- `2222222` в другом разделе
"""


class GradleTextTest(unittest.TestCase):
    def test_clean(self):
        self.assertEqual(ci.check_gradle_text("a", 'include(":app")\nproject(":design")'), [])

    def test_include_build(self):
        self.assertEqual(len(ci.check_gradle_text("a", 'includeBuild("../x")')), 1)

    def test_srcdir_legacy(self):
        self.assertEqual(len(ci.check_gradle_text("a", 'srcDir("../launcher/app/src/main/java")')), 1)

    def test_project_legacy(self):
        self.assertEqual(len(ci.check_gradle_text("a", 'implementation(project(":x", "../launcher/app"))')), 1)

    def test_launcher_next_ref_is_ok(self):
        self.assertEqual(ci.check_gradle_text("a", 'file("../launcher-next/x")'), [])

    def test_comments_ignored(self):
        self.assertEqual(ci.check_gradle_text("a", '// includeBuild("../launcher")\n/* ../launcher */'), [])


class FilesTest(unittest.TestCase):
    def test_scans_tree_and_skips_build(self):
        with tempfile.TemporaryDirectory() as d:
            base = Path(d) / "launcher-next"
            (base / "app").mkdir(parents=True)
            (base / "app" / "build").mkdir()
            (base / "settings.gradle.kts").write_text('includeBuild("../other")')
            (base / "app" / "build.gradle.kts").write_text("plugins {}")
            (base / "app" / "build" / "x.gradle.kts").write_text("../launcher")
            problems = ci.check_gradle_files(d)
            self.assertEqual(len(problems), 1)
            self.assertIn("settings.gradle.kts", problems[0])


class JournalTest(unittest.TestCase):
    def test_journal_section_only(self):
        j = ci.journal_text(PROGRESS)
        self.assertIn("1111111", j)
        self.assertNotIn("2222222", j)

    def test_unlogged(self):
        j = ci.journal_text(PROGRESS)
        full_ok = "1111111" + "a" * 33
        full_bad = "3333333" + "b" * 33
        self.assertEqual(ci.unlogged_commits([full_ok, full_bad], j), [full_bad])

    def test_freeze_mode_with_fake_git_log(self):
        with tempfile.TemporaryDirectory() as d:
            (Path(d) / "launcher-next").mkdir()
            p = Path(d) / ci.PROGRESS
            p.parent.mkdir(parents=True)
            p.write_text(PROGRESS, encoding="utf-8")
            fake = ["1111111" + "a" * 33, "3333333" + "b" * 33]
            with mock.patch.object(ci, "commits_after_freeze", return_value=fake):
                self.assertEqual(ci.main(["--freeze", "HEAD"], root=d), 1)
            with mock.patch.object(ci, "commits_after_freeze", return_value=fake[:1]):
                self.assertEqual(ci.main(["--freeze", "HEAD"], root=d), 0)


if __name__ == "__main__":
    unittest.main()
