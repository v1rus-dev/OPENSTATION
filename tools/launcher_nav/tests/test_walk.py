import json
import unittest

from tools.launcher_nav import walk

DUMP = """<?xml version='1.0' encoding='UTF-8'?>
<hierarchy rotation="0">
  <node resource-id="" class="android.widget.FrameLayout" focused="false">
    <node resource-id="screen-home" focused="false"/>
    <node resource-id="com.openstation.launcher:id/tile.music" focused="true"/>
    <node resource-id="tile.apps" focused="false"/>
  </node>
</hierarchy>"""


class WalkTest(unittest.TestCase):
    def test_ids_and_focus(self):
        ids, focused = walk.ids_in_dump(DUMP)
        self.assertEqual(ids, {"screen-home", "tile.music", "tile.apps"})
        self.assertEqual(focused, {"tile.music"})

    def test_expect_match_and_mismatch(self):
        self.assertEqual(walk.check_expect(DUMP, {"screen": "screen-home", "focus": "tile.music"}), [])
        self.assertEqual(len(walk.check_expect(DUMP, {"screen": "screen-apps"})), 1)
        self.assertEqual(len(walk.check_expect(DUMP, {"focus": "tile.apps"})), 1)

    def test_key_commands(self):
        self.assertEqual(walk.key_command({"key": "DPAD_RIGHT"}), ["input", "keyevent", "KEYCODE_DPAD_RIGHT"])
        self.assertEqual(walk.key_command({"longpress": "DPAD_CENTER"})[:3], ["input", "keyevent", "--longpress"])
        self.assertIsNone(walk.key_command({"expect": {}}))

    def test_home_key_is_forbidden(self):
        with self.assertRaises(ValueError):
            walk.validate_routes({"routes": [{"name": "x", "steps": [{"key": "HOME"}]}]})

    def test_repo_routes_valid(self):
        data = walk.validate_routes(json.loads(walk.ROUTES.read_text(encoding="utf-8")))
        self.assertTrue(data["routes"])
        for r in data["routes"]:
            self.assertTrue(r["steps"])


if __name__ == "__main__":
    unittest.main()
