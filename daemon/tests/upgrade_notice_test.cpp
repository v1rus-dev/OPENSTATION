// Daemon side of the post-upgrade notice (T-12a, AC-8): plan, HDMI HPD parsing, phrase lookup, WAV parsing.
#include "hw/hdmi_hpd.hpp"
#include "hw/led_glyphs_m0.hpp"
#include "hw/wav_pcm.hpp"
#include "system/upgrade_notice.hpp"

#include <cassert>
#include <cstdio>
#include <cstring>
#include <map>
#include <set>
#include <string>
#include <vector>

using namespace openstation;

namespace {
std::vector<uint8_t> make_wav(int rate, int ch, int bits, int format, const std::vector<int16_t>& pcm,
                              bool extra_chunk = false) {
    std::vector<uint8_t> b;
    auto put32 = [&](uint32_t v) { for (int i = 0; i < 4; ++i) b.push_back((v >> (8 * i)) & 0xff); };
    auto put16 = [&](uint32_t v) { for (int i = 0; i < 2; ++i) b.push_back((v >> (8 * i)) & 0xff); };
    auto tag = [&](const char* t) { b.insert(b.end(), t, t + 4); };
    tag("RIFF"); put32(0); tag("WAVE");
    if (extra_chunk) { tag("LIST"); put32(3); b.push_back(1); b.push_back(2); b.push_back(3); b.push_back(0); } // odd size + pad
    tag("fmt "); put32(16); put16(format); put16(ch); put32(rate); put32(rate * ch * bits / 8); put16(ch * bits / 8); put16(bits);
    tag("data"); put32(static_cast<uint32_t>(pcm.size() * 2));
    for (int16_t s : pcm) put16(static_cast<uint16_t>(s));
    return b;
}
} // namespace

int main() {
    // --- plan: LED only on an upgrade boot; phrases only without a (known) TV ---
    {
        auto p = plan_upgrade_notice(false, TvPresence::Absent, true, true);   // fresh install / restart
        assert(!p.led_lock && !p.phrase_web_remote && !p.phrase_reboot);
        p = plan_upgrade_notice(true, TvPresence::Present, true, true);        // TV attached: LED only
        assert(p.led_lock && !p.phrase_web_remote && !p.phrase_reboot);
        p = plan_upgrade_notice(true, TvPresence::Absent, false, false);       // no TV, no reboot needed
        assert(p.led_lock && p.phrase_web_remote && !p.phrase_reboot);
        p = plan_upgrade_notice(true, TvPresence::Absent, true, false);        // rebootHint
        assert(p.phrase_web_remote && p.phrase_reboot);
        p = plan_upgrade_notice(true, TvPresence::Unknown, false, true);       // adbTcpResidual, HPD unreadable
        assert(p.phrase_web_remote && p.phrase_reboot);
    }

    // --- HPD parsing / probing ---
    assert(parse_hpd_text("1\n") == TvPresence::Present);
    assert(parse_hpd_text(" connected ") == TvPresence::Present);
    assert(parse_hpd_text("HDMI=1") == TvPresence::Present);
    assert(parse_hpd_text("0") == TvPresence::Absent);
    assert(parse_hpd_text("Disconnected\n") == TvPresence::Absent);
    assert(parse_hpd_text("") == TvPresence::Unknown);
    assert(parse_hpd_text("unknown") == TvPresence::Unknown);
    {
        std::map<std::string, std::string> fs;
        auto rd = [&](const std::string& p, std::string& out) {
            auto it = fs.find(p);
            if (it == fs.end()) return false;
            out = it->second;
            return true;
        };
        assert(probe_tv_presence(rd) == TvPresence::Unknown);                  // no node (emulator)
        fs["/sys/class/switch/hdmi/state"] = "garbage";
        assert(probe_tv_presence(rd) == TvPresence::Unknown);                  // unreadable value is skipped
        fs["/sys/class/drm/card0-HDMI-A-1/status"] = "disconnected\n";
        assert(probe_tv_presence(rd) == TvPresence::Absent);
        fs["/sys/class/amhdmitx/amhdmitx0/hpd_state"] = "1";
        assert(probe_tv_presence(rd) == TvPresence::Present);                  // earlier node wins
    }

    // --- phrase lookup: ROM copy first, /data override second, "" when missing (-> phrase_missing) ---
    {
        std::set<std::string> files;
        auto ex = [&](const std::string& p) { return files.count(p) > 0; };
        assert(find_phrase("web_remote_disabled.wav", ex).empty());
        files.insert("/data/local/openstation/phrases/web_remote_disabled.wav");
        assert(find_phrase("web_remote_disabled.wav", ex) == "/data/local/openstation/phrases/web_remote_disabled.wav");
        files.insert("/system/openstation/phrases/web_remote_disabled.wav");
        assert(find_phrase("web_remote_disabled.wav", ex) == "/system/openstation/phrases/web_remote_disabled.wav");
    }

    // --- WAV parsing (play_wav_asset input) ---
    {
        WavPcm w;
        const auto ok = make_wav(22050, 1, 16, 1, {1, -2, 300, -400});
        assert(parse_wav_pcm16(ok.data(), ok.size(), w));
        assert(w.sample_rate == 22050 && w.channels == 1 && w.frames() == 4 && w.samples[1] == -2 && w.samples[3] == -400);
        const auto st = make_wav(48000, 2, 16, 1, {1, 2, 3, 4}, /*extra_chunk=*/true);
        assert(parse_wav_pcm16(st.data(), st.size(), w));
        assert(w.channels == 2 && w.frames() == 2 && w.samples[3] == 4);
        auto trunc = ok;
        trunc.resize(trunc.size() - 3);                                        // truncated data: whole frames only
        assert(parse_wav_pcm16(trunc.data(), trunc.size(), w) && w.frames() == 2);
        const auto f8 = make_wav(8000, 1, 8, 1, {1, 2});
        assert(!parse_wav_pcm16(f8.data(), f8.size(), w));                     // not 16-bit
        const auto fl = make_wav(16000, 1, 16, 3, {1, 2});
        assert(!parse_wav_pcm16(fl.data(), fl.size(), w));                     // not PCM
        const auto empty = make_wav(16000, 1, 16, 1, {});
        assert(!parse_wav_pcm16(empty.data(), empty.size(), w));
        assert(!parse_wav_pcm16(ok.data(), 8, w));
        std::vector<uint8_t> junk(64, 'x');
        assert(!parse_wav_pcm16(junk.data(), junk.size(), w));
    }

    // --- lock glyph is a 25x16 mask ---
    {
        size_t rows = 1, col = 0;
        for (const char* p = kLockGlyph25x16; *p; ++p) {
            if (*p == '|') { assert(col == 25); ++rows; col = 0; } else { ++col; }
        }
        assert(col == 25 && rows == 16);
    }

    std::puts("upgrade_notice_test: ALL PASSED");
    return 0;
}
