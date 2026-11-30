#pragma once

#include <functional>
#include <string>
#include <sys/stat.h>
#include <sys/types.h>

namespace openstation {

constexpr const char* kDataDir = "/data/local/openstation";
constexpr const char* kSecretsPath = "/data/local/openstation/secrets.json";

// The three secrets kept out of config.json (AC-6). Persisted in secrets.json as a flat JSON object.
struct Secrets {
    std::string gemini_api_key;
    std::string mqtt_password;
    std::string ha_token;

    bool any() const { return !gemini_api_key.empty() || !mqtt_password.empty() || !ha_token.empty(); }
    bool operator==(const Secrets& o) const {
        return gemini_api_key == o.gemini_api_key && mqtt_password == o.mqtt_password && ha_token == o.ha_token;
    }
    bool operator!=(const Secrets& o) const { return !(*this == o); }
};

enum class SecretsFileState { Absent, Valid, Corrupt };

// Reads `path`. Absent = no such file. Corrupt = unreadable, not a regular file (incl. a symlink),
// larger than 64 KiB, not a JSON object, or a known key that is not a string (e.g. truncated write).
// `out` is only assigned when Valid.
SecretsFileState secrets_read(const std::string& path, Secrets& out);

// Serialized form written to secrets.json.
std::string secrets_serialize(const Secrets& s);

// True when a regular file exists at `path` (used for the "existing install" signal).
bool secrets_file_exists(const std::string& path = kSecretsPath);

enum class SaveError {
    Ok = 0,
    DirOpen,     // directory missing and not creatable, or other open failure
    DirSymlink,  // directory is a symlink / not a directory: refuse, nothing written
    DirFix,      // wrong owner/mode and the fchown/fchmod fix failed: refuse, nothing written
    Write,       // temp file create/write/fsync failure
    Rename,      // renameat failure
    Injected     // test fault injection (simulated crash)
};

struct SaveResult {
    SaveError err = SaveError::Ok;
    int sys_errno = 0;
    bool ok() const { return err == SaveError::Ok; }
};

// The one write primitive for config.json and secrets.json (no station_helpers dependency):
// directory opened O_DIRECTORY|O_NOFOLLOW + fstat (owner/mode fixed to root/0711 on the open
// descriptor when running as root, refused for a symlink or a failed fix), random temp name
// (retry on EEXIST), O_CREAT|O_EXCL|O_NOFOLLOW 0600, fsync, renameat, fsync of the directory.
// Creates the directory with mode 0711 when missing.
SaveResult save_atomic(const std::string& path, const std::string& body);

// Owner/mode hardening of the data directory and its sensitive files; called once at start-up.
// Fixes directory owner/mode (as save_atomic does), fchmod 0600 (+ owner root when running as
// root) on existing config.json / secrets.json / secrets.json.corrupt / audit.log / clients, and
// removes leftover config.json.tmp* / secrets.json.tmp* files.
SaveResult secure_data_dir(const std::string& dir);

// Renames a corrupt secrets file to <path>.corrupt (0600, replaces any previous one: at most one).
bool secrets_quarantine(const std::string& path);

// Test seams. All empty/default in production.
struct SecretsTestHooks {
    // Called after "tmp_written", "renamed" and "dir_synced" of every save_atomic. Returning true
    // simulates a crash right there: save_atomic returns Injected and leaves the state as is.
    std::function<bool(const std::string& path, const char* step)> fail_after;
    std::function<int(int fd, uid_t uid, gid_t gid)> fchown_fn;      // replaces ::fchown
    std::function<int(int fd, struct stat* st)> fstat_dir_fn;         // replaces ::fstat on the directory
    std::function<int(int fd, mode_t mode)> fchmod_dir_fn;            // replaces ::fchmod on the directory
    std::function<std::string()> tmp_suffix_fn;                       // replaces the random temp-name suffix
    int enforce_ownership = -1;                                       // -1: only when euid==0; 0/1: force
};
SecretsTestHooks& secrets_test_hooks();

} // namespace openstation
