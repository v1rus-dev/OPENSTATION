#pragma once

// Station identity `id` (AC-22): the first 8 hex characters of SHA-256(ro.serialno). When ro.serialno is empty or
// "unknown" the id comes from 16 random bytes kept in /data/local/openstation/station_id (0600, created once):
// the same "first 8 hex of SHA-256(source)" rule is applied to those raw bytes, so the id is stable across
// restarts and updates. Keys and certificate (M2a) are not part of this file. Host-buildable (needs mbedcrypto).

#include <cstddef>
#include <cstdint>
#include <functional>
#include <string>

#include "core/ports.hpp"

namespace openstation {

constexpr const char* kStationIdPath = "/data/local/openstation/station_id";

using RandomBytesFn = std::function<bool(uint8_t* out, size_t n)>;

// `random` defaults to /dev/urandom (test seam). If the random source or the write fails the id is still
// returned (computed from the fresh bytes, or "" when no random bytes could be obtained) but is not persisted.
std::string compute_station_id(const IPropertyStore& props, const std::string& id_path = kStationIdPath,
                               RandomBytesFn random = nullptr);

}  // namespace openstation
