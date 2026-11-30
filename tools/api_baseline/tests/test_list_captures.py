import unittest

from tools.api_baseline import list_captures as lc

FIXTURE = r'''
namespace {
constexpr const char* kFirmwareVersion = "1.0";
}  // namespace

int main(int argc, char** argv) {
    DaemonConfig cfg;
    std::mutex cfg_mu;
    std::atomic<int> volume{10};
    std::string note = "x.y";       // "volume" in a string/comment must not count: volume
    auto save_cfg = [&](const DaemonConfig& c) { c.save(); };
    struct Local { int a; };
    static constexpr const char* kFlag = "/f";
    if (argc > 1) { int inner = 1; }
    Led leds;
    auto h_a = [&](const HttpRequest& req) -> HttpResponse {
        std::lock_guard<std::mutex> lk(cfg_mu);
        save_cfg(cfg);
        return HttpResponse::json(kFirmwareVersion);
    };
    auto h_b = [&](const HttpRequest& req) -> HttpResponse {
        int cfg = 3;                    // shadows main's cfg
        auto leds2 = leds.mode;         // member access of a captured local
        x.volume = 1;                   // member named like a local is not a capture
        const char* s = "cfg_mu volume";
        return HttpResponse::json(std::to_string(cfg) + (a == b ? "x" : "y"));
    };
    auto h_c = [&](const HttpRequest&, bool snooze) -> HttpResponse { return snooze ? kFlag : note; };
    auto h_d = [&](const HttpRequest& req, const json::Value& v, const auto& json_err) -> HttpResponse {
        return json_err(std::string(volume.load()) + req.path);
    };
    return 0;
}
'''


class ListCapturesTest(unittest.TestCase):
    def setUp(self):
        self.res, self.known = lc.captures(FIXTURE)

    def test_main_locals_and_constants(self):
        for name in ("cfg", "cfg_mu", "volume", "note", "save_cfg", "Local", "kFlag", "leds", "kFirmwareVersion"):
            self.assertIn(name, self.known)
        self.assertEqual(self.known["save_cfg"], "lambda")
        self.assertNotIn("inner", self.known)   # declared in a nested block, not top level
        self.assertNotIn("h_a", self.known)     # handlers are not data

    def test_captures_of_plain_handler(self):
        self.assertEqual(self.res["h_a"]["captures"], ["cfg", "cfg_mu", "kFirmwareVersion", "save_cfg"])

    def test_shadow_member_access_and_literals_ignored(self):
        r = self.res["h_b"]
        self.assertEqual(r["captures"], ["leds"])
        self.assertEqual(r["shadowed"], ["cfg"])

    def test_parameters_and_flag_handlers(self):
        self.assertEqual(self.res["h_c"]["captures"], ["kFlag", "note"])
        self.assertEqual(self.res["h_d"]["captures"], ["volume"])


if __name__ == "__main__":
    unittest.main()
