#pragma once

#include <array>
#include <cstdint>
#include <mutex>
#include <string>
#include <vector>
#include "utils/json_min.hpp"
#include "security/secrets_store.hpp"

namespace openstation {

// Cut to at most max_bytes without splitting a UTF-8 sequence.
inline void utf8_truncate(std::string& s, size_t max_bytes) {
    if (s.size() <= max_bytes) return;
    size_t n = max_bytes;
    while (n > 0 && (static_cast<unsigned char>(s[n]) & 0xC0) == 0x80) --n;
    s.resize(n);
}

// 10 ISO EQ center frequencies: 31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000 Hz
void apply_eq_preset_defaults(const std::string& preset,
                              std::array<float, 10>& out_bands,
                              int& out_bass_boost);

struct LedRingConfig {
    std::string mode = "rainbow";  // off, solid, breathe, spinner, rainbow, music, voice
    std::string color = "#00d4ff";
    std::string secondary_color = "#7c3aed";
    int brightness = 160;          // 0..255 manual floor/level
    bool auto_brightness = true;   // ltr308als01 adaptive
    int min_auto_brightness = 18;
    int max_auto_brightness = 255;
    int speed = 55;                // 1..100
    int ring_offset = 0;           // 0..23 LED index calibration
    bool clockwise = true;
    bool bgr_order_override = false; // auto-detected via FBIOGET_VSCREENINFO by default
};

struct LedScreenConfig {
    std::string mode = "clock";          // off, clock, text, spectrum, snake
    std::string clock_style = "classic"; // classic, minimal, bold, seconds, binary, neon, retro, matrix
    std::string visualizer_style = "pulse_bars"; // pulse_bars, beat_wave, bass_nova, mirror_meter, spark_burst, vu_plasma, track_title, stock_wave, stock_pads, stock_bricks, stock_fluid
    bool auto_music_visualizer = true;   // smooth auto morph orb + LED screen when music plays
    std::string text = "OPEN STATION MAX";
    std::string color = "#ffffff";
    int brightness = 100;                // 0..100 or max_brightness
    bool auto_brightness = true;
    int scroll_speed = 45;
};

struct AudioConfig {
    std::string output_route = "auto"; // auto, speakers, headphones, both, hdmi
    int woofer_volume = 169;           // live mirror of current SY6045S 2-002b register (0..255)
    int tweeters_volume = 169;         // live mirror of current SY6045S 2-002a register (0..255)
    int headphone_volume = 180;        // live mirror of current ES8156 DAC register (0..255)
    int woofer_trim = 0;               // -40..+40 half-dB relative balance offset (-20..+20 dB)
    int tweeters_trim = 0;             // -40..+40 half-dB relative balance offset (-20..+20 dB)
    int headphone_trim = 0;            // -40..+40 half-dB relative balance offset (-20..+20 dB)
    bool woofer_eq = true;
    bool woofer_drc = true;
    bool tweeters_eq = true;
    bool tweeters_drc = true;
    std::string eq_preset = "balanced"; // flat, balanced, bass_boost, vocal, night, rock, electronic, custom
    std::array<float, 10> eq_bands = {2.0f, 1.5f, 0.5f, 0.0f, 0.0f, 0.5f, 1.0f, 1.5f, 1.5f, 1.0f}; // dB -12..+12
    int bass_boost = 30;               // 0..100%
    int pdm_gain = 2;                  // 0..8 (2 = stock default from /vendor/etc/mixer_paths_tv.xml)
    int pdm_filter = 1;                // 0..4
    bool loopback_enable = true;
    bool aec_enable = true;
    bool ns_enable = true;
    int mic_sensitivity = 85;          // 10..100% far-field mic & wake-word sensitivity
    int startup_volume = 2;            // 0..100% volume at daemon start, ramps to the target on first sound
    bool mic_muted = false;
    std::string capture_mode = "aaudio"; // aaudio (stock 1ch 16k libyandexvqe hardware DSP) or alsa_16ch
    int primary_mic_channel = -1;      // 0..15 or -1 = 7-mic array beamform average
    int loopback_channel = 8;          // reference channel in 16ch frame (calibrated empirically)
};

struct LocationConfig {
    bool auto_detect = true;
    std::string city;                  // Manual override if non-empty
    double lat = 0.0;
    double lon = 0.0;
    std::string resolved_city;
    std::string resolved_country;
    int64_t resolved_epoch = 0;
};

struct InputConfig {
    bool rotary_invert = false;
    int rotary_step = 1;                  // volume steps per detent
    std::string action_short = "assistant"; // assistant, wyoming, play_pause, next, prev, mic_mute, led_cycle, bt_toggle, launcher, stop_alarm, vol_up, vol_down, none
    std::string action_long = "led_cycle";
    std::string remote_short = "assistant"; // assistant, play_pause, next, prev, mic_mute, led_cycle, bt_toggle, launcher, stop_alarm, vol_up, vol_down, none
    std::string remote_long = "next";       // + push_to_talk
    std::string remote_double = "play_pause";
    std::string remote_left_long = "prev";
    std::string remote_right_long = "next";
    std::string remote_back_long = "stop_alarm";
    std::string remote_play_double = "next";
};

struct AssistantConfig {
    bool enabled = true;
    std::string mode = "gemini"; // gemini, wyoming, off
    std::string name = "\xD0\x90\xD0\xBB\xD0\xB8\xD1\x81\xD0\xB0"; // Алиса (dynamic custom wake & persona name)
    std::string wake_phrase = "alisa"; // alisa or yandex (stock Yandex spotter only)
    std::string gemini_api_key;
    std::string gemini_model = "gemini-3.8-live";
    bool quick_commands = true;
    std::string gemini_proxy_host = "smart-auto"; // Automatic SNI route fallback on geo-block (1007)
    std::string voice_name = "Aoede";
    std::string system_prompt =
        "Ты — девушка, голосовая помощница Алиса на умной колонке Яндекс Станция Макс с открытой прошивкой OpenStation Max (живой доступ в интернет). "
        "Говори о себе исключительно в женском роде («я готова», «я нашла», «я включила», «я сделала»). "
        "Отвечай по-русски живо, дружелюбно, естественно и кратко (1-3 предложения, если не просят подробнее). "
        "Обязательно используй локальные инструменты: web_search, get_weather, fetch_url и http_request для погоды, новостей, курсов валют, любых фактов и умного дома; "
        "system_info, device_power, set_volume, set_eq_preset, set_audio_route, play_sound, set_mic_mute, set_led_ring, set_led_screen, "
        "show_screen_banner, manage_timer, tv_hdmi_cec, remote_control, type_text, music_control, manage_apps и mqtt_publish для полного управления колонкой и Android TV.";
    bool wake_word_enabled = true;
    std::string kws_keywords = "\xE2\x96\x81\xD0\xB0 \xD0\xBB\xD0\xB8 \xD1\x81\xD0\xB0 @\xD0\xB0\xD0\xBB\xD0\xB8\xD1\x81\xD0\xB0";
    float kws_threshold = 0.20f;
    float kws_score = 1.5f;
    int kws_threads = 1;
    bool chime_enabled = true;
    bool google_search = false;
    bool agent_mode = false; // M0: opt-in only; old installs are reset once by agent_mode_reset_v1
    bool echo_guard = true;
    bool free_barge_in = false;
    bool quiet_whisper_reply = false;
    int pre_roll_ms = 450;
    int follow_up_sec = 4;
    int max_session_sec = 120;
    int vad_silence_ms = 900;
    std::vector<std::string> memory_notes;
};

struct WyomingConfig {
    bool enabled = false; // M0 AC-5: LAN-exposed listener is opt-in
    int port = 10700;
    std::string device_name = "Station Max";
    bool always_stream = false;       // true for HA openWakeWord continuous stream, false for VAD/Button
    int vad_threshold = 450;          // RMS threshold for VAD
    int mic_sample_rate = 16000;
};

struct MqttConfig {
    bool enabled = false;
    std::string host = "192.168.1.10";
    int port = 1883;
    std::string username;
    std::string password;
    std::string base_topic = "openstation/station_max";
    bool discovery = true;
};

// AC-7: OTA comes from the fork by default; the pre-fork upstream repo is migrated once (ota_repo_fork_v1).
inline constexpr const char* kTrustedOtaRepo = "v1rus-dev/OPENSTATION";
inline constexpr const char* kLegacyOtaRepo = "Olegu621/OPENSTATION";
// Pure. /api/status.ota.repoTrusted: only the fork itself is trusted; a user-chosen repo is kept as is.
inline bool ota_repo_trusted(const std::string& repo) { return repo == kTrustedOtaRepo; }

struct OtaConfig {
    bool auto_check = true;
    bool sync_bootanimation = true;
    std::string repo = kTrustedOtaRepo;
    std::string branch = "main";
};

struct NetworkConfig {
    bool wifi_adb_enabled = false; // M0 AC-4: ADB over TCP is opt-in
    int wifi_adb_port = 5555;
    bool wifi_power_save_off = true;
};

struct AlarmEntry {
    int id = 0;
    std::string time = "07:00";        // HH:MM local time (normalized, zero-padded)
    std::array<bool, 7> days{};        // Mon..Sun; all false = one-shot
    std::string label;
    bool enabled = true;
    std::string sound = "chime";       // wave, calm, chime
};

struct HomeAssistantConfig {
    std::string url;   // e.g. http://192.168.1.10:8123 (no trailing slash)
    std::string token; // long-lived access token; never exposed via status JSON
};

struct SecurityConfig {
    std::vector<std::string> migrations;       // ids of one-shot security migrations already applied
    std::string legacy_loopback_auth = "off";  // consumed by the HTTP auth task (later in M0)
    int rc_local_migration_attempts = 0;       // attempts of the rc_local_adb_gate_v1 migration (max 3)
};

struct UiConfig {
    std::string last_run_version;         // firmware version of the previous start ("" = unknown/legacy)
    bool security_notice_shown = false;   // upgrade notice acknowledged by the user
    bool upgrade_notice_armed = false;    // set on an upgrade; keeps `pending` true across restarts until acknowledged
    bool wyoming_disabled_by_migration = false; // wyoming_disable_v1 switched an enabled Wyoming off (tells the notice how to undo it)
};

struct DaemonConfig {
    std::string path = "/data/local/openstation/config.json";
    int web_port = 8080;
    std::string device_hostname = "station-max";
    bool setup_completed = false;
    LedRingConfig led_ring;
    LedScreenConfig led_screen;
    AudioConfig audio;
    LocationConfig location;
    InputConfig input;
    AssistantConfig assistant;
    WyomingConfig wyoming;
    MqttConfig mqtt;
    OtaConfig ota;
    NetworkConfig network;
    std::vector<AlarmEntry> alarms;
    HomeAssistantConfig home_assistant;
    SecurityConfig security;
    UiConfig ui;

    // Set by load(): state of secrets.json and whether config.json still carried secrets (legacy
    // layout). Consumed by migrate_secrets(); not serialized.
    SecretsFileState secrets_file_state = SecretsFileState::Absent;
    bool legacy_secrets_in_config = false;

    // Without secrets (geminiApiKey / mqtt.password / homeAssistant.token are omitted): used for
    // save() and for status. Secrets live in secrets.json (AC-6).
    json::Value to_json() const;
    // to_json() plus the secrets. Only for the migration export / rollback; never for save or API.
    json::Value to_json_with_secrets() const;
    // Status/API view: to_json() with secrets blanked and the `...Set` flags added.
    json::Value to_public_json() const;
    Secrets secrets() const { return Secrets{assistant.gemini_api_key, mqtt.password, home_assistant.token}; }
    void apply_secrets(const Secrets& s) {
        assistant.gemini_api_key = s.gemini_api_key;
        mqtt.password = s.mqtt_password;
        home_assistant.token = s.ha_token;
    }
    std::string secrets_path() const;  // secrets.json next to config.json
    void from_json(const json::Value& v);
    void sanitize_and_validate();
    // Parses config.json (false when absent/unparsable), then overlays secrets.json when valid.
    bool load();
    // Writes secrets.json (only when it differs from the stored one) and then config.json, both via
    // save_atomic. False when either write was refused or failed; config.json is not written then.
    bool save() const;
};

// Gemini proxy hosts that may receive the stored API key without re-entering it:
// "" (direct), "smart-auto", "ai-pool.comss.one" (values derived from proxy_selector.cpp).
const std::vector<std::string>& builtin_gemini_proxies();
bool is_builtin_gemini_proxy(const std::string& host);

// Pure. AC-6 destination binding: erases a secret when its destination changed between `before`
// and `after` and the request `incoming` did not pass a new value for it (absent or empty = not
// passed). Compares normalized values (trim, lower-case host, no trailing dot, default port).
//   mqtt.host/port -> mqtt.password; homeAssistant.url -> token;
//   assistant.geminiProxyHost -> API key, only when the new host is not a built-in one.
// `after` must already hold the result of from_json(incoming).
void apply_secret_bindings(const DaemonConfig& before, DaemonConfig& after, const json::Value& incoming);

// Pure. /api/assistant/test: true when the body names a Gemini proxy that is neither built-in nor
// the stored one, but carries no API key, so the stored key must not be sent there.
bool gemini_probe_requires_key(const std::string& stored_proxy, const json::Value& body);

struct SecretsMigrationResult {
    bool ok = true;            // false: refused (symlinked dir, failed owner fix) or a write failed
    bool imported = false;     // secrets moved from config.json into secrets.json
    bool corrupt = false;      // secrets.json was corrupt (quarantined, `secrets_corrupt` audited)
};
// Boot-time secrets migration (AC-6), runs on EVERY start (it moves data, not policy, so it is not
// gated by is_upgrade) and is idempotent. See the state table in the plan (§7).
SecretsMigrationResult migrate_secrets(DaemonConfig& cfg);

// Numeric dotted-version comparison ("1.6.5" < "1.6.47" < "1.10.0"); missing parts count as 0,
// non-numeric parts as 0. Pure.
bool version_lt(const std::string& a, const std::string& b);

// existing_install = config loaded OR secrets file present OR legacy firmware marker present.
// A corrupt config.json on a live station (load() false) is thus still an existing install.
bool detect_existing_install(bool loaded_cfg, const std::string& secrets_path, const std::string& legacy_marker_path);

// Pure: an upgrade needs an existing install and an unknown or older last_run_version.
bool is_upgrade(bool existing_install, const std::string& last_run_version, const std::string& current_version);

// Pure. /api/status.upgradeNotice.pending: an upgrade armed the notice and the user has not acknowledged it.
// The armed flag is persisted, so a restart before the acknowledgement keeps the notice pending.
inline bool upgrade_notice_pending(const UiConfig& ui) { return ui.upgrade_notice_armed && !ui.security_notice_shown; }
// Pure. /api/status.upgradeNotice.wyomingDisabledByMigration: the migration turned Wyoming off and it is still off
// (a manual re-enable makes the "how to turn it back on" hint pointless).
inline bool wyoming_disabled_by_migration(const DaemonConfig& cfg) {
    return cfg.ui.wyoming_disabled_by_migration && !cfg.wyoming.enabled;
}
// Pure. Arms the notice on an upgrade unless it was already acknowledged (later updates do not re-show it).
inline void arm_upgrade_notice(UiConfig& ui, bool upgrade) {
    if (upgrade && !ui.security_notice_shown) ui.upgrade_notice_armed = true;
}

// Ids of the one-shot security migrations implemented so far. Later M0 tasks append their ids
// (ota_repo_fork_v1, rc_local_adb_gate_v1, ...) together with the migration itself.
const std::vector<std::string>& security_migration_ids();

// Runs the pure config-rewrite security migrations. Only acts when `upgrade`; each is idempotent
// via cfg.security.migrations. On a fresh install (!upgrade) nothing is changed except that every
// id is recorded as applied, so a later upgrade does not repeat them. Returns the ids applied
// this call (empty on fresh install / re-run). The caller saves the config.
std::vector<std::string> run_security_migrations(DaemonConfig& cfg, bool upgrade);

} // namespace openstation
