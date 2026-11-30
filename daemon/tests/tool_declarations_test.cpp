#include "assistant/tool_declarations.hpp"
#include "build_flags.hpp"

#include <algorithm>
#include <cassert>
#include <cstdio>
#include <cstring>
#include <set>
#include <string>
#include <vector>

// Compares build_tool_declarations() against the setup-JSON goldens captured before the
// root-shell removal (T-3). Only the tool names and the functionDeclarations array are checked:
// build_setup_json is private and its dependencies are not linkable on the host (the full
// setup text is diffed in the emulator via --dump-setup-json).

namespace {

using openstation::json::Value;

Value read_json(const std::string& path) {
    FILE* fp = std::fopen(path.c_str(), "rb");
    if (!fp) {
        std::fprintf(stderr, "cannot open %s\n", path.c_str());
        std::abort();
    }
    std::string data;
    char buf[4096];
    while (size_t n = std::fread(buf, 1, sizeof(buf), fp)) data.append(buf, n);
    std::fclose(fp);
    Value v;
    if (!openstation::json::Parser::parse(data, v)) {
        std::fprintf(stderr, "cannot parse %s\n", path.c_str());
        std::abort();
    }
    return v;
}

std::string name_of(const Value& d) {
    const Value* n = d.get("name");
    return (n && n->is_str()) ? n->as_str() : std::string();
}

}  // namespace

int main() {
    using namespace openstation;
    const std::string dir = OPENSTATION_TEST_VECTORS_DIR "/setup_json/";

    std::set<std::string> plugin_names;
    for (const Value& t : read_json(dir + "plugin_tools.fixture.json").arr_val) plugin_names.insert(name_of(t));
    assert(!plugin_names.empty());

    struct Case { const char* file; bool agent; };
    const Case cases[] = {
        {"agent_on_plugins_none.json", true},
        {"agent_on_plugins_some.json", true},
        {"agent_off_plugins_none.json", false},
        {"agent_off_plugins_some.json", false},
    };

    for (const Case& cs : cases) {
        Value golden = read_json(dir + cs.file);
        const Value* tools = golden.get("setup")->get("setup")->get("tools");
        assert(tools && tools->is_arr());
        const Value* fd = nullptr;
        for (const Value& t : tools->arr_val) {
            if (t.get("functionDeclarations")) fd = t.get("functionDeclarations");
        }
        assert(fd && fd->is_arr());

        // Expected = golden minus plugin tools (appended by the caller, not by build_tool_declarations)
        // minus the shell tools when the build does not carry them.
        const bool shell_expected = OPENSTATION_DEV_AGENT_SHELL && cs.agent;
        Value expected = Value::make_arr();
        std::vector<std::string> expected_names;
        for (const Value& d : fd->arr_val) {
            const std::string n = name_of(d);
            if (plugin_names.count(n)) continue;
            if (!shell_expected && (n == "shell_exec" || n == "adb_exec")) continue;
            Value dd = d;
            if (!OPENSTATION_DEV_AGENT_SHELL) {
                // The only non-shell tool text that mentions the shell tools (device_power hint).
                const char* kHint = "; never kill openstationd via shell_exec/adb_exec";
                std::string desc = dd.get("description") ? dd.get("description")->as_str() : "";
                size_t pos = desc.find(kHint);
                if (pos != std::string::npos) {
                    desc.erase(pos, std::strlen(kHint));
                    dd["description"] = Value::make_str(desc);
                }
            }
            expected.push(std::move(dd));
            expected_names.push_back(n);
        }

        AssistantConfig cfg;
        cfg.agent_mode = cs.agent;
        Value actual = build_tool_declarations(cfg, false);
        std::vector<std::string> actual_names;
        for (const Value& d : actual.arr_val) actual_names.push_back(name_of(d));

        std::sort(expected_names.begin(), expected_names.end());
        std::sort(actual_names.begin(), actual_names.end());
        if (expected_names != actual_names) {
            std::fprintf(stderr, "%s: tool name set differs\n", cs.file);
            return 1;
        }
        if (expected.dump() != actual.dump()) {
            for (size_t k = 0; k < expected.arr_val.size() && k < actual.arr_val.size(); ++k) {
                if (expected.arr_val[k].dump() != actual.arr_val[k].dump()) {
                    std::fprintf(stderr, "first diff at [%zu] %s\n exp: %s\n act: %s\n", k, name_of(actual.arr_val[k]).c_str(),
                                 expected.arr_val[k].dump().c_str(), actual.arr_val[k].dump().c_str());
                    break;
                }
            }
            std::fprintf(stderr, "%s: functionDeclarations differ\n", cs.file);
            return 1;
        }
        if (!OPENSTATION_DEV_AGENT_SHELL) {
            for (const std::string& n : actual_names) assert(n != "shell_exec" && n != "adb_exec");
        }
    }

    std::puts("tool_declarations_test: OK");
    return 0;
}
