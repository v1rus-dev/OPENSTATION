// AC-6 end to end: secrets migration state table, crash recovery, directory ownership and the
// canary corpus (daemon/tests/vectors/canaries.json): no canary value may reach logs, audit.log,
// config.json, temp files or the status/config JSON.
#include "config.hpp"
#include "security/audit_log.hpp"
#include "security/secrets_store.hpp"
#include "utils/logger.hpp"

#include <algorithm>
#include <cassert>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <dirent.h>
#include <fstream>
#include <functional>
#include <map>
#include <mutex>
#include <string>
#include <sys/stat.h>
#include <unistd.h>
#include <vector>

using namespace openstation;

namespace {

struct Canaries {
    std::string gemini, mqtt, ha;
    json::Value body;
    std::vector<std::string> all;  // every canary value, incl. those inside the request body
};

std::string slurp(const std::string& p) {
    std::ifstream f(p, std::ios::binary);
    return std::string((std::istreambuf_iterator<char>(f)), std::istreambuf_iterator<char>());
}

Canaries load_canaries() {
    json::Value v;
    const bool ok = json::Parser::parse(slurp(std::string(OPENSTATION_TEST_VECTORS_DIR) + "/canaries.json"), v);
    assert(ok && v.is_obj());
    Canaries c;
    c.gemini = v.get("gemini_api_key")->as_str();
    c.mqtt = v.get("mqtt_password")->as_str();
    c.ha = v.get("ha_token")->as_str();
    c.body = *v.get("post_config_body");
    c.all = {c.gemini, c.mqtt, c.ha, c.body.get("assistant")->get("geminiApiKey")->as_str(),
             c.body.get("mqtt")->get("password")->as_str(), c.body.get("homeAssistant")->get("token")->as_str()};
    for (const auto& s : c.all) assert(s.size() > 16);
    return c;
}

std::string make_dir() {
    char t[] = "/tmp/canary_logs_test_XXXXXX";
    assert(mkdtemp(t));
    return t;
}

void put(const std::string& p, const std::string& body, mode_t mode = 0666) {
    std::ofstream(p, std::ios::binary) << body;
    chmod(p.c_str(), mode);
}

unsigned mode_of(const std::string& p) {
    struct stat st {};
    assert(::stat(p.c_str(), &st) == 0);
    return st.st_mode & 07777;
}

bool exists(const std::string& p) {
    struct stat st {};
    return ::lstat(p.c_str(), &st) == 0;
}

std::vector<std::string> names(const std::string& dir) {
    std::vector<std::string> out;
    DIR* d = opendir(dir.c_str());
    while (const dirent* e = readdir(d)) {
        const std::string n = e->d_name;
        if (n != "." && n != "..") out.push_back(n);
    }
    closedir(d);
    std::sort(out.begin(), out.end());
    return out;
}

bool contains_any(const std::string& hay, const std::vector<std::string>& needles) {
    for (const auto& n : needles) if (hay.find(n) != std::string::npos) return true;
    return false;
}

void rm_rf(const std::string& dir) {
    for (const auto& n : names(dir)) unlink((dir + "/" + n).c_str());
    rmdir(dir.c_str());
}

// Captures every Logger line for the leak check.
std::mutex g_log_mu;
std::string g_log;

void clear_hooks() { secrets_test_hooks() = SecretsTestHooks{}; }

struct Env {
    std::string dir, cfg, sec, audit;
    explicit Env() {
        dir = make_dir();
        cfg = dir + "/config.json";
        sec = dir + "/secrets.json";
        audit = dir + "/audit.log";
        audit_set_path(audit);
    }
    ~Env() { clear_hooks(); rm_rf(dir); }
    DaemonConfig boot(bool* loaded = nullptr, SecretsMigrationResult* res = nullptr) const {
        DaemonConfig c;
        c.path = cfg;
        const bool l = c.load();
        if (loaded) *loaded = l;
        const SecretsMigrationResult r = migrate_secrets(c);
        if (res) *res = r;
        return c;
    }
};

std::string legacy_config(const Canaries& k, bool with_secrets) {
    json::Value c = json::Value::make_obj();
    c["assistant"]["geminiProxyHost"] = json::Value::make_str("smart-auto");
    c["mqtt"]["host"] = json::Value::make_str("broker.local");
    c["homeAssistant"]["url"] = json::Value::make_str("http://ha.local:8123");
    if (with_secrets) {
        c["assistant"]["geminiApiKey"] = json::Value::make_str(k.gemini);
        c["mqtt"]["password"] = json::Value::make_str(k.mqtt);
        c["homeAssistant"]["token"] = json::Value::make_str(k.ha);
    }
    return c.dump(2) + "\n";
}

bool config_has_secret_keys(const std::string& cfg_path) {
    json::Value v;
    if (!json::Parser::parse(slurp(cfg_path), v)) return true;
    auto has = [&](const char* a, const char* b) { auto* o = v.get(a); return o && o->get(b); };
    return has("assistant", "geminiApiKey") || has("mqtt", "password") || has("homeAssistant", "token");
}

void expect_canary_secrets(const DaemonConfig& c, const Canaries& k) {
    assert(c.assistant.gemini_api_key == k.gemini && c.mqtt.password == k.mqtt && c.home_assistant.token == k.ha);
}

void expect_clean_layout(const Env& e, const Canaries& k) {
    assert(!config_has_secret_keys(e.cfg));
    assert(!contains_any(slurp(e.cfg), k.all));
    Secrets s;
    assert(secrets_read(e.sec, s) == SecretsFileState::Valid);
    assert(s.gemini_api_key == k.gemini && s.mqtt_password == k.mqtt && s.ha_token == k.ha);
    assert(mode_of(e.sec) == 0600);
    for (const auto& n : names(e.dir)) assert(n.find(".tmp") == std::string::npos);
}

} // namespace

int main() {
    const Canaries k = load_canaries();
    Logger::instance().set_sink([](const std::string& line) {
        std::lock_guard<std::mutex> lk(g_log_mu);
        g_log += line + "\n";
    });

    // ===== state table: secrets.json {absent, valid, corrupt} x config.json {with, without} =====

    // absent + with -> import, config rewritten without secrets
    {
        Env e;
        put(e.cfg, legacy_config(k, true), 0666);
        SecretsMigrationResult r;
        DaemonConfig c = e.boot(nullptr, &r);
        assert(r.ok && r.imported && !r.corrupt);
        expect_canary_secrets(c, k);
        expect_clean_layout(e, k);
        assert(mode_of(e.cfg) == 0600);
        // idempotent: second boot changes nothing
        const std::string cfg1 = slurp(e.cfg), sec1 = slurp(e.sec);
        DaemonConfig c2 = e.boot(nullptr, &r);
        assert(r.ok && !r.imported && !r.corrupt);
        assert(slurp(e.cfg) == cfg1 && slurp(e.sec) == sec1);
        expect_canary_secrets(c2, k);
        assert(!exists(e.sec + ".corrupt"));
    }

    // valid + with -> secrets.json wins, legacy values ignored and dropped from config.json
    {
        Env e;
        Secrets sj;
        sj.gemini_api_key = "SJ-GEMINI-ONLY-IN-SECRETS-FILE";
        sj.mqtt_password = "SJ-MQTT-ONLY-IN-SECRETS-FILE";
        put(e.sec, secrets_serialize(sj), 0600);
        put(e.cfg, legacy_config(k, true), 0666);
        SecretsMigrationResult r;
        DaemonConfig c = e.boot(nullptr, &r);
        assert(r.ok && r.imported);
        assert(c.assistant.gemini_api_key == sj.gemini_api_key && c.mqtt.password == sj.mqtt_password);
        assert(c.home_assistant.token.empty());               // secrets.json is the only truth, even for empty values
        assert(!config_has_secret_keys(e.cfg) && !contains_any(slurp(e.cfg), k.all));
        Secrets after;
        assert(secrets_read(e.sec, after) == SecretsFileState::Valid && after == sj);   // untouched
        assert(mode_of(e.cfg) == 0600);
    }

    // valid + without -> nothing to do
    {
        Env e;
        put(e.sec, secrets_serialize(Secrets{k.gemini, k.mqtt, k.ha}), 0600);
        put(e.cfg, legacy_config(k, false), 0600);
        const std::string cfg0 = slurp(e.cfg), sec0 = slurp(e.sec);
        SecretsMigrationResult r;
        DaemonConfig c = e.boot(nullptr, &r);
        assert(r.ok && !r.imported && !r.corrupt);
        expect_canary_secrets(c, k);                           // load() mixes the secrets into memory
        assert(slurp(e.cfg) == cfg0 && slurp(e.sec) == sec0);
    }

    // corrupt + with -> quarantined (0600, one copy), imported from config, audit event
    {
        Env e;
        put(e.sec, "{\"gemini_api_key\":\"CANARY-TRUNC", 0644);        // truncated write
        put(e.cfg, legacy_config(k, true), 0666);
        SecretsMigrationResult r;
        DaemonConfig c = e.boot(nullptr, &r);
        assert(r.ok && r.corrupt && r.imported);
        expect_canary_secrets(c, k);
        expect_clean_layout(e, k);
        assert(exists(e.sec + ".corrupt") && mode_of(e.sec + ".corrupt") == 0600);
        const std::string au = slurp(e.audit);
        assert(au.find("\"event\":\"secrets_corrupt\"") != std::string::npos);
        assert(!contains_any(au, k.all) && au.find("CANARY") == std::string::npos);
        // a second corruption replaces the quarantined file instead of accumulating
        put(e.sec, "{broken-again", 0644);
        r = {};
        DaemonConfig c3 = e.boot(nullptr, &r);
        assert(r.corrupt && !r.imported);                              // config has no secrets any more
        assert(c3.assistant.gemini_api_key.empty());                   // start without keys
        assert(slurp(e.sec + ".corrupt") == "{broken-again");
        int corrupt_files = 0;
        for (const auto& n : names(e.dir)) if (n.find(".corrupt") != std::string::npos) ++corrupt_files;
        assert(corrupt_files == 1);
    }

    // corrupt + without -> quarantine, audit, start without secrets, status says "not set"
    {
        Env e;
        put(e.sec, "", 0600);                                          // zero-length
        put(e.cfg, legacy_config(k, false), 0600);
        SecretsMigrationResult r;
        DaemonConfig c = e.boot(nullptr, &r);
        assert(r.ok && r.corrupt && !r.imported);
        assert(!c.secrets().any());
        assert(!exists(e.sec) && exists(e.sec + ".corrupt"));
        assert(slurp(e.audit).find("secrets_corrupt") != std::string::npos);
        const json::Value pub = c.to_public_json();
        assert(!pub.get("assistant")->get("geminiApiKeySet")->as_bool() &&
               !pub.get("mqtt")->get("passwordSet")->as_bool() &&
               !pub.get("homeAssistant")->get("tokenSet")->as_bool());
    }

    // absent + without -> nothing is created or changed
    {
        Env e;
        put(e.cfg, legacy_config(k, false), 0644);
        const std::string cfg0 = slurp(e.cfg);
        SecretsMigrationResult r;
        DaemonConfig c = e.boot(nullptr, &r);
        assert(r.ok && !r.imported && !r.corrupt && !c.secrets().any());
        assert(!exists(e.sec) && !exists(e.sec + ".corrupt") && !exists(e.audit));
        assert(slurp(e.cfg) == cfg0);
    }

    // missing config.json, valid secrets.json: secrets still load; corrupt config.json too
    {
        Env e;
        put(e.sec, secrets_serialize(Secrets{k.gemini, k.mqtt, k.ha}), 0600);
        bool loaded = true;
        DaemonConfig c = e.boot(&loaded);
        assert(!loaded);
        expect_canary_secrets(c, k);
        put(e.cfg, "{ not json", 0600);
        DaemonConfig c2 = e.boot(&loaded);
        assert(!loaded);
        expect_canary_secrets(c2, k);
        assert(c2.save());                                             // the secrets survive the next save
        Secrets s;
        assert(secrets_read(e.sec, s) == SecretsFileState::Valid && s.gemini_api_key == k.gemini);
    }

    // ===== crash after every step of the import =====
    for (const char* file : {"secrets.json", "config.json"}) {
        for (const char* step : {"tmp_written", "renamed", "dir_synced"}) {
            Env e;
            put(e.cfg, legacy_config(k, true), 0666);
            secrets_test_hooks().fail_after = [&](const std::string& path, const char* s) {
                return path.size() >= strlen(file) && path.compare(path.size() - strlen(file), strlen(file), file) == 0 &&
                       std::string(s) == step;
            };
            SecretsMigrationResult r;
            DaemonConfig crashed = e.boot(nullptr, &r);
            assert(!r.ok);                                             // the "power failed" run did not finish
            clear_hooks();
            // Right after the crash the secrets are still recoverable from at least one place.
            {
                DaemonConfig probe;
                probe.path = e.cfg;
                probe.load();
                expect_canary_secrets(probe, k);
            }
            // Next boot (the same state table) converges to the final layout.
            DaemonConfig c = e.boot(nullptr, &r);
            assert(r.ok);
            expect_canary_secrets(c, k);
            expect_clean_layout(e, k);
            // and a third boot is a no-op
            const std::string cfg1 = slurp(e.cfg), sec1 = slurp(e.sec);
            e.boot(nullptr, &r);
            assert(r.ok && !r.imported && slurp(e.cfg) == cfg1 && slurp(e.sec) == sec1);
        }
    }

    // ===== directory ownership (M-2) through the migration =====
    {
        // owner uid 2000 -> fixed to root, migration passes
        struct Fake { uid_t uid = 2000; mode_t mode = 0777; bool chown_ok = true; } fake;
        auto install = [&] {
            auto& h = secrets_test_hooks();
            h.enforce_ownership = 1;
            h.fstat_dir_fn = [&](int fd, struct stat* st) {
                const int rc = ::fstat(fd, st);
                st->st_uid = fake.uid;
                st->st_mode = (st->st_mode & ~07777) | fake.mode;
                return rc;
            };
            h.fchown_fn = [&](int, uid_t u, gid_t) {
                if (!fake.chown_ok) { errno = EPERM; return -1; }
                fake.uid = u;
                return 0;
            };
            h.fchmod_dir_fn = [&](int, mode_t m) { fake.mode = m; return 0; };
        };
        {
            Env e;
            put(e.cfg, legacy_config(k, true), 0666);
            install();
            SecretsMigrationResult r;
            DaemonConfig c = e.boot(nullptr, &r);
            assert(r.ok && r.imported);
            assert(fake.uid == 0 && fake.mode == 0711);                // owner after: root, mode 0711
            expect_clean_layout(e, k);
        }
        // injected fchown failure -> refuse: nothing written, config.json untouched
        {
            Env e;
            put(e.cfg, legacy_config(k, true), 0666);
            fake = Fake{};
            fake.chown_ok = false;
            install();
            const std::string cfg0 = slurp(e.cfg);
            SecretsMigrationResult r;
            DaemonConfig c = e.boot(nullptr, &r);
            assert(!r.ok && !r.imported);
            assert(!exists(e.sec) && slurp(e.cfg) == cfg0);
            assert(c.save() == false);                                 // later saves are refused as well
            assert(!exists(e.sec) && slurp(e.cfg) == cfg0);
        }
        clear_hooks();
        // symlinked directory -> refuse, nothing written through the link
        {
            Env e;
            const std::string real = make_dir();
            put(real + "/config.json", legacy_config(k, true), 0666);
            const std::string link = e.dir + "/linkdir";
            assert(symlink(real.c_str(), link.c_str()) == 0);
            DaemonConfig c;
            c.path = link + "/config.json";
            c.load();
            const SecretsMigrationResult r = migrate_secrets(c);
            assert(!r.ok && !r.imported);
            assert(names(real) == std::vector<std::string>{"config.json"});
            assert(!c.save());
            unlink(link.c_str());
            rm_rf(real);
        }
    }

    // ===== canary corpus: load, save, migration, binding; logs / audit / files / status stay clean =====
    {
        Env e;
        put(e.cfg, legacy_config(k, true), 0666);
        put(e.dir + "/config.json.tmp", "stale", 0666);                // leftover of an old crash
        SecretsMigrationResult r;
        DaemonConfig c = e.boot(nullptr, &r);
        assert(r.ok && r.imported);

        // POST /api/config with secrets in the body, then a destination change without secrets
        {
            const DaemonConfig before = c;
            c.from_json(k.body);
            apply_secret_bindings(before, c, k.body);
            assert(c.mqtt.password == k.body.get("mqtt")->get("password")->as_str());   // new secret + new host kept
            assert(c.save());
            const DaemonConfig before2 = c;
            json::Value move = json::Value::make_obj();
            move["mqtt"]["host"] = json::Value::make_str("elsewhere.example.com");
            c.from_json(move);
            apply_secret_bindings(before2, c, move);
            assert(c.mqtt.password.empty());
            assert(c.save());
        }

        // no canary in status / config JSON; to_json_with_secrets is the positive control
        const std::string pub = c.to_public_json().dump(-1);
        const std::string plain = c.to_json().dump(-1);
        assert(!contains_any(pub, k.all) && !contains_any(plain, k.all));
        assert(c.to_public_json().get("assistant")->get("geminiApiKeySet")->as_bool());
        assert(contains_any(c.to_json_with_secrets().dump(-1), k.all));

        // every file except the secrets files themselves, plus the captured log
        for (const auto& n : names(e.dir)) {
            if (n == "secrets.json" || n == "secrets.json.corrupt") continue;
            assert(!contains_any(slurp(e.dir + "/" + n), k.all));
        }
        {
            std::lock_guard<std::mutex> lk(g_log_mu);
            assert(!g_log.empty());
            assert(!contains_any(g_log, k.all));
        }
        Secrets s;
        assert(secrets_read(e.sec, s) == SecretsFileState::Valid);     // the secrets did land in their file
        assert(s.gemini_api_key == k.body.get("assistant")->get("geminiApiKey")->as_str() && s.mqtt_password.empty());
        assert(mode_of(e.sec) == 0600 && mode_of(e.cfg) == 0600);
    }

    Logger::instance().set_sink(nullptr);
    audit_set_path("");
    printf("canary_logs_test: OK\n");
    return 0;
}
