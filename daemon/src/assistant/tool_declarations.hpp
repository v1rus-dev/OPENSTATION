#pragma once

#include "config.hpp"
#include "utils/json_min.hpp"

namespace openstation {

// Static (non-plugin) Gemini Live function declarations. `non_blocking` selects NON_BLOCKING
// behavior for the tools that support it; plugin tools are appended by the caller.
json::Value build_tool_declarations(const AssistantConfig& c, bool non_blocking);

} // namespace openstation
