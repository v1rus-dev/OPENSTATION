// Which mDNS services are announced as a function of config (M0 AC-5, AC-4).
#include "net/mdns_services.hpp"

#include <cassert>

using namespace openstation;

int main() {
    // _http._tcp is never announced (loopback-only web UI).
    assert(!mdns_services(0, 0).http);
    assert(!mdns_services(10700, 5555).http);

    // wyoming.enabled=false -> caller passes port 0.
    assert(!mdns_services(0, 0).wyoming);
    assert(mdns_services(10700, 0).wyoming);
    assert(!mdns_services(-1, 0).wyoming);
    assert(!mdns_services(70000, 0).wyoming);

    // wifi_adb_enabled=false -> adb_manager reports port 0.
    assert(!mdns_services(10700, 0).adb);
    assert(mdns_services(0, 5555).adb);
    assert(!mdns_services(0, 0).adb);

    // Fresh-install defaults: only the A record is announced.
    assert(mdns_answer_count(mdns_services(0, 0)) == 1);
    assert(mdns_answer_count(mdns_services(10700, 0)) == 4);
    assert(mdns_answer_count(mdns_services(0, 5555)) == 4);
    assert(mdns_answer_count(mdns_services(10700, 5555)) == 7);
    return 0;
}
