// AC-6 destination binding of secrets and explicit clear flags.
// Two write places are covered: POST /api/config (replayed exactly as main.cpp does it:
// `before` copy -> from_json -> apply_secret_bindings) and the /api/assistant/test probe.
#include "config.hpp"
#include "security/audit_log.hpp"

#include <cassert>
#include <cstdio>
#include <string>

using namespace openstation;

namespace {

json::Value J(const std::string& s) {
    json::Value v;
    const bool ok = json::Parser::parse(s, v);
    assert(ok);
    return v;
}

DaemonConfig base() {
    DaemonConfig c;
    c.mqtt.host = "broker.local";
    c.mqtt.port = 1883;
    c.mqtt.password = "PW-OLD";
    c.home_assistant.url = "http://ha.local:8123";
    c.home_assistant.token = "HA-OLD";
    c.assistant.gemini_api_key = "KEY-OLD";
    c.assistant.gemini_proxy_host = "smart-auto";
    return c;
}

// Same sequence as the POST /api/config handler.
DaemonConfig post_config(const DaemonConfig& cur, const std::string& body) {
    DaemonConfig cfg = cur;
    const json::Value v = J(body);
    const DaemonConfig before = cfg;
    cfg.from_json(v);
    apply_secret_bindings(before, cfg, v);
    return cfg;
}

} // namespace

int main() {
    audit_set_path("/dev/null");

    // ---- builtin proxy list: one constant ----
    assert((builtin_gemini_proxies() == std::vector<std::string>{"", "smart-auto", "ai-pool.comss.one"}));
    assert(is_builtin_gemini_proxy("") && is_builtin_gemini_proxy(" Smart-Auto ") && is_builtin_gemini_proxy("AI-pool.comss.one."));
    assert(!is_builtin_gemini_proxy("evil.example.com"));

    // ---- POST /api/config: MQTT ----
    {
        const auto cur = base();
        // host changed, no password -> erased
        auto c = post_config(cur, R"({"mqtt":{"host":"other.local"}})");
        assert(c.mqtt.host == "other.local" && c.mqtt.password.empty());
        // port changed, no password -> erased
        c = post_config(cur, R"({"mqtt":{"port":1884}})");
        assert(c.mqtt.password.empty());
        // empty password string == not passed -> erased
        c = post_config(cur, R"({"mqtt":{"host":"other.local","password":""}})");
        assert(c.mqtt.password.empty());
        // host changed WITH new password -> new password kept (applied first)
        c = post_config(cur, R"({"mqtt":{"host":"other.local","password":"PW-NEW"}})");
        assert(c.mqtt.password == "PW-NEW");
        // the same value re-sent together with a new host counts as passed (otherwise it could never be re-entered)
        c = post_config(cur, R"({"mqtt":{"host":"other.local","password":"PW-OLD"}})");
        assert(c.mqtt.password == "PW-OLD");
        // normalized equality: case, trailing dot, whitespace, explicit default port -> unchanged destination
        c = post_config(cur, R"({"mqtt":{"host":" BROKER.local. ","port":1883}})");
        assert(c.mqtt.password == "PW-OLD");
        // default port: before port 0 (unset) vs 1883 is the same destination
        auto zero = cur;
        zero.mqtt.port = 0;
        DaemonConfig after = zero;
        after.mqtt.port = 1883;
        apply_secret_bindings(zero, after, J(R"({"mqtt":{"port":1883}})"));
        assert(after.mqtt.password == "PW-OLD");
        // unrelated change keeps the password
        c = post_config(cur, R"({"mqtt":{"baseTopic":"x/y"}})");
        assert(c.mqtt.password == "PW-OLD");
    }

    // ---- POST /api/config: Home Assistant ----
    {
        const auto cur = base();
        auto c = post_config(cur, R"({"homeAssistant":{"url":"http://ha2.local:8123"}})");
        assert(c.home_assistant.token.empty());
        c = post_config(cur, R"({"homeAssistant":{"url":"http://ha2.local:8123","token":"HA-NEW"}})");
        assert(c.home_assistant.token == "HA-NEW");
        c = post_config(cur, R"({"homeAssistant":{"url":"HTTP://HA.local:8123/"}})");   // same destination
        assert(c.home_assistant.token == "HA-OLD");
        c = post_config(cur, R"({"homeAssistant":{"url":"http://ha.local:8123","token":""}})");
        assert(c.home_assistant.token == "HA-OLD");
        // default port elided
        auto d = cur;
        d.home_assistant.url = "http://ha.local";
        c = post_config(d, R"({"homeAssistant":{"url":"http://ha.local:80"}})");
        assert(c.home_assistant.token == "HA-OLD");
    }

    // ---- POST /api/config: Gemini proxy ----
    {
        const auto cur = base();
        auto c = post_config(cur, R"({"assistant":{"geminiProxyHost":"evil.example.com"}})");
        assert(c.assistant.gemini_proxy_host == "evil.example.com" && c.assistant.gemini_api_key.empty());
        c = post_config(cur, R"({"assistant":{"geminiProxyHost":"evil.example.com","geminiApiKey":"KEY-NEW"}})");
        assert(c.assistant.gemini_api_key == "KEY-NEW");
        // to a built-in value: key kept
        for (const char* host : {"", "smart-auto", "ai-pool.comss.one"}) {
            auto from_custom = cur;
            from_custom.assistant.gemini_proxy_host = "custom.example.com";
            c = post_config(from_custom, std::string(R"({"assistant":{"geminiProxyHost":")") + host + R"("}})");
            assert(c.assistant.gemini_api_key == "KEY-OLD");
        }
        // custom -> another custom: erased
        auto from_custom = cur;
        from_custom.assistant.gemini_proxy_host = "custom.example.com";
        c = post_config(from_custom, R"({"assistant":{"geminiProxyHost":"other.example.com"}})");
        assert(c.assistant.gemini_api_key.empty());
        // existing install with a custom proxy that is not changed: key and proxy kept (accepted risk)
        c = post_config(from_custom, R"({"assistant":{"geminiProxyHost":"Custom.Example.com."}})");
        assert(c.assistant.gemini_api_key == "KEY-OLD");
        c = post_config(from_custom, R"({"assistant":{"voiceName":"Puck"}})");
        assert(c.assistant.gemini_api_key == "KEY-OLD" && c.assistant.gemini_proxy_host == "custom.example.com");
    }

    // ---- /api/assistant/test probe ----
    {
        assert(gemini_probe_requires_key("smart-auto", J(R"({"geminiProxyHost":"evil.example.com"})")));
        assert(gemini_probe_requires_key("smart-auto", J(R"({"geminiProxyHost":"evil.example.com","geminiApiKey":"  "})")));
        assert(!gemini_probe_requires_key("smart-auto", J(R"({"geminiProxyHost":"evil.example.com","geminiApiKey":"K"})")));
        assert(!gemini_probe_requires_key("smart-auto", J(R"({"geminiProxyHost":"smart-auto"})")));
        assert(!gemini_probe_requires_key("smart-auto", J(R"({"geminiProxyHost":""})")));
        assert(!gemini_probe_requires_key("smart-auto", J(R"({"geminiProxyHost":"ai-pool.comss.one"})")));
        assert(!gemini_probe_requires_key("smart-auto", J(R"({})")));                     // no proxy in the body
        assert(!gemini_probe_requires_key("smart-auto", J(R"({"geminiApiKey":"K"})")));
        // stored custom proxy resent unchanged: existing-install case, allowed; a different one is not
        assert(!gemini_probe_requires_key("custom.example.com", J(R"({"geminiProxyHost":"CUSTOM.example.com."})")));
        assert(gemini_probe_requires_key("custom.example.com", J(R"({"geminiProxyHost":"other.example.com"})")));
        assert(!gemini_probe_requires_key("smart-auto", json::Value::make_arr()));
    }

    // ---- explicit clear flags (one test per flag) ----
    {
        const auto cur = base();
        auto c = post_config(cur, R"({"mqtt":{"clearPassword":true}})");
        assert(c.mqtt.password.empty());
        c = post_config(cur, R"({"mqtt":{"clearPassword":false}})");
        assert(c.mqtt.password == "PW-OLD");
        c = post_config(cur, R"({"mqtt":{"password":""}})");                  // empty alone = not passed
        assert(c.mqtt.password == "PW-OLD");
        c = post_config(cur, R"({"assistant":{"clearGeminiApiKey":true}})");
        assert(c.assistant.gemini_api_key.empty());
        c = post_config(cur, R"({"assistant":{"clearGeminiApiKey":false}})");
        assert(c.assistant.gemini_api_key == "KEY-OLD");
        c = post_config(cur, R"({"assistant":{"geminiApiKey":""}})");
        assert(c.assistant.gemini_api_key == "KEY-OLD");
        c = post_config(cur, R"({"homeAssistant":{"clearToken":true}})");     // pre-existing flag keeps working
        assert(c.home_assistant.token.empty());
        // clear wins over a value in the same request (as clearToken always did)
        c = post_config(cur, R"({"mqtt":{"clearPassword":true,"password":"X"}})");
        assert(c.mqtt.password.empty());
    }

    printf("secret_binding_test: OK\n");
    return 0;
}
