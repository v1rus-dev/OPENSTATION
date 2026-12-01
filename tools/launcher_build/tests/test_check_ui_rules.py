import unittest

from tools.launcher_build import check_ui_rules as r

APP = r.APP_ONLY + r.ALL


class CheckUiRulesTest(unittest.TestCase):
    def hits(self, code, rules=APP):
        return [name for _, name, _ in r.scan_text(code, rules)]

    def test_color_literal_and_numeric_sp_found(self):
        self.assertEqual(self.hits("val c = Color(0xFF0B0A09)"), ["Color(0x"])
        self.assertEqual(self.hits("fontSize = 14.sp"), ["числовой .sp"])
        self.assertEqual(self.hits("x = 1.5.sp"), ["числовой .sp"])

    def test_heavy_effects_found(self):
        for code, name in [("Modifier.blur(4.dp)", "blur("), ("RenderEffect.createBlur()", "RenderEffect"),
                           ("Modifier.shadow(2.dp)", "shadow("), ("tonalElevation = 1.dp", "elevation")]:
            self.assertIn(name, self.hits(code), code)

    def test_comments_are_ignored(self):
        self.assertEqual(self.hits("// Color(0xFF) blur(\n/* shadow( */\nval a = 1"), [])

    def test_variables_named_like_sp_not_flagged(self):
        self.assertEqual(self.hits("val a = unit.sp(26f); val b = it.fsp"), [])

    def test_design_may_use_colors_and_sp(self):
        self.assertEqual(self.hits("Color(0xFF) 3.sp", r.ALL), [])

    def test_repository_is_clean(self):
        self.assertEqual(r.scan_repo(), [])

    def test_builtin_wallpapers_ok_in_repository(self):
        self.assertEqual(r.scan_wallpapers(), [])

    def test_wallpapers_too_few_and_too_heavy(self):
        import tempfile
        from pathlib import Path
        with tempfile.TemporaryDirectory() as d:
            root = Path(d)
            res = root / "app/src/main/res/drawable-nodpi"
            res.mkdir(parents=True)
            for i in range(3):
                (res / ("wall_builtin_%d.webp" % i)).write_bytes(b"x")
            self.assertEqual(len(r.scan_wallpapers(root)), 1)
            (res / "wall_builtin_9.webp").write_bytes(b"x" * (r.MAX_WALLPAPER_BYTES + 1))
            self.assertEqual(len(r.scan_wallpapers(root)), 1)  # теперь четыре файла, но один тяжёлый


if __name__ == "__main__":
    unittest.main()
