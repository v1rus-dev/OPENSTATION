import tempfile
import unittest
from pathlib import Path
from unittest import mock

from tools.launcher_build import check_dex as cd

PACKAGES = (
    "P d 4\t11\t322\t<TOTAL>\n"
    "P d 4\t4\t266\tcom.openstation.launcher\n"
    "C d 2\t2\t156\tcom.openstation.launcher.MainActivity\n"
    "M d 1\t1\t78\tcom.openstation.launcher.MainActivity void onCreate(android.os.Bundle)\n"
    "C d 2\t2\t110\tcom.openstation.launcher.StationAudioService\n"
)
KT = "package com.openstation.launcher\n\nclass MainActivity : A()\nprivate data class Foo(val a: Int)\nobject Bar\ninterface Baz\n"


class DexClassesTest(unittest.TestCase):
    def test_only_classes(self):
        self.assertEqual(cd.dex_classes(PACKAGES), {
            "com.openstation.launcher.MainActivity", "com.openstation.launcher.StationAudioService"})


class LegacyClassesTest(unittest.TestCase):
    def test_declarations(self):
        with tempfile.TemporaryDirectory() as d:
            Path(d, "A.kt").write_text(KT)
            Path(d, "readme.txt").write_text("class Nope")
            self.assertEqual(cd.legacy_classes(d), {
                "com.openstation.launcher." + n for n in ("MainActivity", "Foo", "Bar", "Baz")})


class ViolationsTest(unittest.TestCase):
    def test_shared_components_allowed(self):
        legacy = {"com.openstation.launcher.MainActivity", "com.openstation.launcher.StationAudioService"}
        self.assertEqual(cd.violations(legacy, cd.dex_classes(PACKAGES)), [])

    def test_foreign_class_flagged(self):
        legacy = {"com.openstation.launcher.YandexMusicApi"}
        dex = {"com.openstation.launcher.YandexMusicApi"}
        self.assertEqual(cd.violations(legacy, dex), ["com.openstation.launcher.YandexMusicApi"])


class MainTest(unittest.TestCase):
    def run_main(self, dex_out):
        with tempfile.TemporaryDirectory() as d:
            Path(d, "A.kt").write_text(KT + "class YandexMusicApi\n")
            proc = mock.Mock(returncode=0, stdout=dex_out, stderr="")
            with mock.patch.object(cd.subprocess, "run", return_value=proc):
                return cd.main(["--apk", "x", "--legacy-src", d, "--apkanalyzer", "aa"])

    def test_clean(self):
        self.assertEqual(self.run_main(PACKAGES), 0)

    def test_dirty(self):
        self.assertEqual(self.run_main(PACKAGES + "C d 1\t1\t1\tcom.openstation.launcher.YandexMusicApi\n"), 1)


if __name__ == "__main__":
    unittest.main()
