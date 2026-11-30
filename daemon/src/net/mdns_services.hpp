#pragma once

// Pure policy: which mDNS services the station announces (M0 / AC-5, AC-4).
// Ports use 0 as "not advertised": the caller passes wyoming.port only while wyoming.enabled,
// and the ADB port only while network.wifiAdbEnabled (adb_manager reports 0 otherwise).

#include <cstdint>

namespace openstation {

struct MdnsServices {
    bool http = false;    // never: the web UI/API is loopback-only since M0, nothing to discover on the LAN
    bool wyoming = false; // _wyoming._tcp only while Wyoming is enabled
    bool adb = false;     // _adb._tcp only while ADB over TCP is enabled
};

inline bool mdns_port_valid(int port) { return port > 0 && port <= 65535; }

inline MdnsServices mdns_services(int wyoming_port, int adb_port) {
    MdnsServices s;
    s.wyoming = mdns_port_valid(wyoming_port);
    s.adb = mdns_port_valid(adb_port);
    return s;
}

// Answer records in an unsolicited announcement: one A record plus PTR/SRV/TXT per service.
inline uint16_t mdns_answer_count(const MdnsServices& s) {
    return static_cast<uint16_t>(1 + 3 * ((s.http ? 1 : 0) + (s.wyoming ? 1 : 0) + (s.adb ? 1 : 0)));
}

} // namespace openstation
