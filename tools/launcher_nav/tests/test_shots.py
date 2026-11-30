import unittest

from tools.launcher_nav import shots


class ShotsTest(unittest.TestCase):
    def test_parse_entries_skips_blank_and_comments(self):
        self.assertEqual(shots.parse_entries("l0-a\n\n# x\nl1-b # c\n"), ["l0-a", "l1-b"])

    def test_parse_entries_rejects_duplicates_and_bad_ids(self):
        with self.assertRaises(ValueError):
            shots.parse_entries("l0-a\nl0-a\n")
        with self.assertRaises(ValueError):
            shots.parse_entries("L0 a\n")

    def test_phase_filter(self):
        ids = ["l0-a", "l1-b", "l1-c"]
        self.assertEqual(shots.phase_entries(ids, "l1"), ["l1-b", "l1-c"])
        self.assertEqual(shots.phase_entries(ids, "all"), ids)

    def test_start_args_modes(self):
        root = shots.start_args("l0-a", "root")
        self.assertEqual(root[:2], ["am", "start"])
        self.assertIn("l0-a", root)
        self.assertEqual(shots.start_args("l0-a", "run-as")[:2], ["run-as", "com.openstation.launcher"])
        with self.assertRaises(ValueError):
            shots.start_args("l0-a", "x")

    def test_repo_entries_are_valid(self):
        ids = shots.parse_entries(shots.ENTRIES.read_text(encoding="utf-8"))
        self.assertTrue(ids)


if __name__ == "__main__":
    unittest.main()
