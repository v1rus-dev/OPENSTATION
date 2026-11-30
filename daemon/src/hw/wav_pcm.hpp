#pragma once
// Minimal RIFF/WAVE reader: PCM 16-bit only (what the phrase assets use).
#include <algorithm>
#include <cstddef>
#include <cstdint>
#include <cstring>
#include <vector>

namespace openstation {

struct WavPcm {
    int sample_rate = 0;
    int channels = 0;
    std::vector<int16_t> samples; // interleaved
    size_t frames() const { return channels > 0 ? samples.size() / static_cast<size_t>(channels) : 0; }
};

inline bool parse_wav_pcm16(const uint8_t* d, size_t n, WavPcm& out) {
    auto u16 = [&](size_t o) { return static_cast<uint32_t>(d[o]) | (static_cast<uint32_t>(d[o + 1]) << 8); };
    auto u32 = [&](size_t o) { return u16(o) | (u16(o + 2) << 16); };
    if (!d || n < 12 || std::memcmp(d, "RIFF", 4) != 0 || std::memcmp(d + 8, "WAVE", 4) != 0) return false;
    bool have_fmt = false;
    int rate = 0, ch = 0;
    size_t pos = 12;
    while (pos + 8 <= n) {
        const size_t len = u32(pos + 4);
        const size_t body = pos + 8;
        if (std::memcmp(d + pos, "fmt ", 4) == 0) {
            if (len < 16 || body + 16 > n) return false;
            const uint32_t format = u16(body), bits = u16(body + 14);
            ch = static_cast<int>(u16(body + 2));
            rate = static_cast<int>(u32(body + 4));
            if (format != 1 || bits != 16 || ch < 1 || ch > 2 || rate < 8000 || rate > 192000) return false;
            have_fmt = true;
        } else if (std::memcmp(d + pos, "data", 4) == 0) {
            if (!have_fmt) return false;
            const size_t avail = body > n ? 0 : n - body;
            const size_t frame_bytes = 2u * static_cast<size_t>(ch);
            const size_t bytes = std::min(len, avail) / frame_bytes * frame_bytes;
            if (bytes == 0) return false;
            out.sample_rate = rate;
            out.channels = ch;
            out.samples.resize(bytes / 2);
            for (size_t i = 0; i < bytes / 2; ++i) out.samples[i] = static_cast<int16_t>(u16(body + 2 * i));
            return true;
        }
        pos = body + len + (len & 1u); // chunks are word-aligned
        if (pos < body) return false;
    }
    return false;
}

} // namespace openstation
