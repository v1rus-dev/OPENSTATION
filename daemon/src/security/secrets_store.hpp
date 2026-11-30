#pragma once

#include <map>
#include <string>
#include <utility>

namespace openstation {

constexpr const char* kSecretsPath = "/data/local/openstation/secrets.json";

// Minimal secrets store (T-5): flat string map persisted as JSON, mode 0600, atomic write.
// Binding secrets into DaemonConfig and migrating them out of config.json is T-9.
class SecretsStore {
public:
    explicit SecretsStore(std::string path = kSecretsPath) : path_(std::move(path)) {}

    // false when the file is missing or unparsable; the map is left empty then.
    bool load();
    bool save() const;

    const std::string& path() const { return path_; }
    std::map<std::string, std::string> values;

private:
    std::string path_;
};

// True when a regular file exists at `path` (used for the "existing install" signal).
bool secrets_file_exists(const std::string& path = kSecretsPath);

} // namespace openstation
