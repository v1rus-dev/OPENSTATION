cmake_minimum_required(VERSION 3.18)
project(openstationd LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

if(ANDROID)
    set(_default_build_tests OFF)
else()
    set(_default_build_tests ON)
endif()
option(OPENSTATION_BUILD_TESTS "Build daemon unit tests and register with CTest" ${_default_build_tests})
option(OPENSTATION_ENABLE_SANITIZERS "Enable ASan + UBSan on unit tests" OFF)
option(OPENSTATION_ENABLE_TSAN "Enable ThreadSanitizer on unit tests (mutually exclusive with OPENSTATION_ENABLE_SANITIZERS)" OFF)
option(OPENSTATION_SIM "Emulator build: sim_mode file suppresses misc popup; refuses to run off qemu" OFF)
option(OPENSTATION_DEV_AGENT_SHELL "Developer build: expose the LLM root-shell tool" OFF)
option(OPENSTATION_ALLOW_ANON_LOOPBACK "Developer build: allow anonymous loopback API access" OFF)
set(OPENSTATION_SAS_DIGITS 6 CACHE STRING "Number of pairing SAS digits")

if(OPENSTATION_ENABLE_TSAN AND OPENSTATION_ENABLE_SANITIZERS)
    message(FATAL_ERROR "OPENSTATION_ENABLE_TSAN and OPENSTATION_ENABLE_SANITIZERS (ASan) are mutually exclusive")
endif()

# Flags reach the sources as 0/1 macros read by src/build_flags.hpp.
set(OPENSTATION_FLAG_DEFS "")
foreach(_f OPENSTATION_SIM OPENSTATION_DEV_AGENT_SHELL OPENSTATION_ALLOW_ANON_LOOPBACK)
    if(${_f})
        list(APPEND OPENSTATION_FLAG_DEFS "${_f}=1")
    else()
        list(APPEND OPENSTATION_FLAG_DEFS "${_f}=0")
    endif()
endforeach()
list(APPEND OPENSTATION_FLAG_DEFS "OPENSTATION_SAS_DIGITS=${OPENSTATION_SAS_DIGITS}")

# Static MbedTLS 3.6.7 for TLS/WSS Gemini Live client & HTTP client
set(ENABLE_PROGRAMS OFF CACHE BOOL "" FORCE)
set(ENABLE_TESTING OFF CACHE BOOL "" FORCE)
set(USE_STATIC_MBEDTLS_LIBRARY ON CACHE BOOL "" FORCE)
set(USE_SHARED_MBEDTLS_LIBRARY OFF CACHE BOOL "" FORCE)
add_subdirectory("${CMAKE_CURRENT_SOURCE_DIR}/third_party/mbedtls" "${CMAKE_CURRENT_BINARY_DIR}/mbedtls" EXCLUDE_FROM_ALL)

if(ANDROID OR OPENSTATION_BUILD_TESTS)
    # Generate embedded Web UI C++ header from daemon/web_ui/ (also on host: http_bind_test links http_ws_server.cpp)
    set(WEB_UI_DIR "${CMAKE_CURRENT_SOURCE_DIR}/web_ui")
    set(WEB_ASSETS_HDR "${CMAKE_CURRENT_BINARY_DIR}/generated/web_assets.hpp")
    file(GLOB_RECURSE WEB_UI_ASSETS CONFIGURE_DEPENDS "${WEB_UI_DIR}/*")

    find_package(Python3 COMPONENTS Interpreter REQUIRED)
    add_custom_command(
        OUTPUT "${WEB_ASSETS_HDR}"
        COMMAND ${Python3_EXECUTABLE} "${CMAKE_CURRENT_SOURCE_DIR}/tools/embed_web.py"
                "${WEB_UI_DIR}" "${WEB_ASSETS_HDR}"
        DEPENDS
            "${CMAKE_CURRENT_SOURCE_DIR}/tools/embed_web.py"
            ${WEB_UI_ASSETS}
        COMMENT "Embedding Web UI assets into web_assets.hpp"
        VERBATIM
    )
    add_custom_target(web_assets_gen DEPENDS "${WEB_ASSETS_HDR}")

    # Canonical rc_local block (scripts/templates/rc_local_block.sh) embedded by the daemon for the
    # rc_local migration (T-7b); generated, never stored in the repository.
    set(RC_LOCAL_TEMPLATE "${CMAKE_CURRENT_SOURCE_DIR}/../scripts/templates/rc_local_block.sh")
    set(RC_LOCAL_BLOCK_INC "${CMAKE_CURRENT_BINARY_DIR}/generated/rc_local_block.inc")
    add_custom_command(
        OUTPUT "${RC_LOCAL_BLOCK_INC}"
        COMMAND ${Python3_EXECUTABLE} "${CMAKE_CURRENT_SOURCE_DIR}/tools/embed_text.py"
                "${RC_LOCAL_TEMPLATE}" "${RC_LOCAL_BLOCK_INC}"
        DEPENDS
            "${CMAKE_CURRENT_SOURCE_DIR}/tools/embed_text.py"
            "${RC_LOCAL_TEMPLATE}"
        COMMENT "Embedding rc_local block template into rc_local_block.inc"
        VERBATIM
    )
    add_custom_target(rc_local_block_gen ALL DEPENDS "${RC_LOCAL_BLOCK_INC}")

    # Legacy route policy table (docs/api/legacy-route-policy.json + the route inventory at a78d326) compiled into
    # the router; generated, never stored. Needs the repository history (the inventory is read via `git show`).
    set(REPO_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/..")
    set(LEGACY_ROUTE_TABLE_INC "${CMAKE_CURRENT_BINARY_DIR}/generated/legacy_route_table.inc")
    add_custom_command(
        OUTPUT "${LEGACY_ROUTE_TABLE_INC}"
        COMMAND ${Python3_EXECUTABLE} -m tools.api_baseline.gen_route_table --out "${LEGACY_ROUTE_TABLE_INC}"
        WORKING_DIRECTORY "${REPO_ROOT}"
        DEPENDS
            "${REPO_ROOT}/docs/api/legacy-route-policy.json"
            "${REPO_ROOT}/tools/api_baseline/gen_route_table.py"
            "${REPO_ROOT}/tools/api_baseline/extract_routes.py"
        COMMENT "Generating legacy_route_table.inc"
        VERBATIM
    )
    add_custom_target(legacy_route_table_gen DEPENDS "${LEGACY_ROUTE_TABLE_INC}")
endif()

if(ANDROID)
    add_executable(openstationd
        src/main.cpp
        src/config.cpp
        src/security/secrets_store.cpp
        src/security/audit_log.cpp
        src/security/station_identity.cpp
        src/system/station_helpers.cpp
        src/system/rc_local_migration.cpp
        src/hw/alsa_mixer.cpp
        src/hw/framebuffer_hw.cpp
        src/hw/hardvol_policy.cpp
        src/hw/uinput_keys.cpp
        src/hw/input_monitor.cpp
        src/hw/audio_engine.cpp
        src/assistant/tls_ws_client.cpp
        src/assistant/proxy_selector.cpp
        src/assistant/wake_word.cpp
        src/assistant/offline_asr.cpp
        src/assistant/timer_manager.cpp
        src/assistant/assistant_manager.cpp
        src/assistant/tool_declarations.cpp
        src/wyoming/wyoming_server.cpp
        src/net/adb_manager.cpp
        src/net/mdns_responder.cpp
        src/net/media_receivers.cpp
        src/net/mqtt_client.cpp
        src/net/http_client.cpp
        src/net/ssrf_guard.cpp
        src/net/spotify_music.cpp
        src/net/web_tools.cpp
        src/ota/ota_manager.cpp
        src/plugins/plugin_manager.cpp
        src/plugins/dsp_plugin.cpp
        src/web/http_ws_server.cpp
        src/web/plain_conn.cpp
        src/web/ws_queue.cpp
        src/web/ws_bus_adapter.cpp
        src/core/event_bus.cpp src/core/thread_priority.cpp
        src/api/router.cpp
        src/api/scope_predicates.cpp
        src/api/v1/errors.cpp
        src/api/v1/info_routes.cpp
        src/api/legacy/status_config_routes.cpp
        src/api/legacy/setup_system_routes.cpp
        src/api/legacy/ota_apps_plugins_routes.cpp
        src/api/legacy/device_misc_routes.cpp
        src/api/legacy/music_audio_routes.cpp
        src/api/legacy/assistant_routes.cpp
        src/api/legacy/input_bt_routes.cpp
        src/api/middleware/host_check.cpp
        src/api/middleware/auth.cpp
        src/api/middleware/scope.cpp
        "${WEB_ASSETS_HDR}"
    )
    add_dependencies(openstationd rc_local_block_gen legacy_route_table_gen)

    target_include_directories(openstationd PRIVATE
        "${CMAKE_CURRENT_SOURCE_DIR}/src"
        "${CMAKE_CURRENT_SOURCE_DIR}/third_party"
        "${CMAKE_CURRENT_SOURCE_DIR}/third_party/mbedtls/include"
        "${CMAKE_CURRENT_BINARY_DIR}/generated"
    )

    target_compile_definitions(openstationd PRIVATE ${OPENSTATION_FLAG_DEFS})

    target_compile_options(openstationd PRIVATE
        -O2
        -Wall
        -Wextra
        -Wno-unused-parameter
        -ffunction-sections
        -fdata-sections
    )

    target_link_options(openstationd PRIVATE
        -Wl,--gc-sections
    )

    target_link_libraries(openstationd PRIVATE
        mbedtls
        mbedx509
        mbedcrypto
        dl
        m
    )

    add_executable(openstation_bootlogod
        bootlogod/bootlogod.cpp
    )

    set_target_properties(openstation_bootlogod PROPERTIES
        OUTPUT_NAME "bootlogod"
    )

    target_compile_options(openstation_bootlogod PRIVATE
        -O2
        -Wall
        -Wextra
        -ffunction-sections
        -fdata-sections
    )

    target_link_options(openstation_bootlogod PRIVATE
        -static
        -Wl,--gc-sections
    )

    target_link_libraries(openstation_bootlogod PRIVATE
        m
    )
endif()

if(OPENSTATION_BUILD_TESTS)
    include(CTest)
    enable_testing()

    function(openstation_add_test name)
        add_executable(${name} ${ARGN})
        target_include_directories(${name} PRIVATE
            "${CMAKE_CURRENT_SOURCE_DIR}/src"
            "${CMAKE_CURRENT_SOURCE_DIR}/third_party"
            "${CMAKE_CURRENT_SOURCE_DIR}/third_party/mbedtls/include"
        )
        target_compile_options(${name} PRIVATE -UNDEBUG -Wall -Wextra -Wno-unused-parameter)
        if(OPENSTATION_ENABLE_SANITIZERS)
            target_compile_options(${name} PRIVATE -fsanitize=address,undefined -fno-omit-frame-pointer -O1 -g)
            target_link_options(${name} PRIVATE -fsanitize=address,undefined)
        endif()
        if(OPENSTATION_ENABLE_TSAN)
            target_compile_options(${name} PRIVATE -fsanitize=thread -fno-omit-frame-pointer -O1 -g)
            target_link_options(${name} PRIVATE -fsanitize=thread)
        endif()
        target_compile_definitions(${name} PRIVATE ${OPENSTATION_FLAG_DEFS})
        add_test(NAME ${name} COMMAND ${name})
    endfunction()

    set(OPENSTATION_HEADER_ONLY_TESTS
        adb_policy_test
        aec_filter_test
        alsa_card_discovery_test
        alsa_mixer_policy_test
        apk_path_test
        apps_catalog_policy_test
        assistant_intents_test
        audio_recovery_policy_test
        build_flags_test
        framebuffer_pixel_test
        hdmi_route_worker_test
        led_ring_policy_test
        listening_deadline_test
        live_turn_policy_test
        local_address_test
        loopback_channels_test
        mdns_services_test
        playback_gap_policy_test
        quick_media_commands_test
        remote_keys_test
        smart_dns_test
        sntp_packet_test
        upgrade_notice_test
        timezone_db_test
        voice_gain_policy_test
        wake_word_policy_test
        wake_word_tokens_test
    )
    foreach(t IN LISTS OPENSTATION_HEADER_ONLY_TESTS)
        openstation_add_test(${t} tests/${t}.cpp)
    endforeach()

    foreach(t assistant_personality_config_test config_defaults_test upgrade_detection_test
              secret_binding_test canary_logs_test)
        openstation_add_test(${t}
            tests/${t}.cpp
            src/config.cpp
            src/security/secrets_store.cpp
            src/security/audit_log.cpp
        )
        target_link_libraries(${t} PRIVATE mbedcrypto)  # config.cpp: SHA-256 of old default prompts
    endforeach()
    target_compile_definitions(canary_logs_test PRIVATE
        OPENSTATION_TEST_VECTORS_DIR="${CMAKE_CURRENT_SOURCE_DIR}/tests/vectors")

    openstation_add_test(secrets_store_test tests/secrets_store_test.cpp src/security/secrets_store.cpp)
    openstation_add_test(station_identity_test tests/station_identity_test.cpp
        src/security/station_identity.cpp src/security/secrets_store.cpp)
    target_link_libraries(station_identity_test PRIVATE mbedcrypto)
    openstation_add_test(audit_log_test tests/audit_log_test.cpp src/security/audit_log.cpp)

    # No station_helpers.cpp: the shell runner is injected. OPENSTATION_VENDOR_ROOT is defined for THIS
    # target only (a marker-bearing test directory); openstationd is built without it and uses "/vendor".
    openstation_add_test(rc_local_migration_test
        tests/rc_local_migration_test.cpp
        src/system/rc_local_migration.cpp
        src/security/audit_log.cpp
    )
    add_dependencies(rc_local_migration_test rc_local_block_gen)
    target_include_directories(rc_local_migration_test PRIVATE "${CMAKE_CURRENT_BINARY_DIR}/generated")
    target_compile_definitions(rc_local_migration_test PRIVATE
        OPENSTATION_VENDOR_ROOT="${CMAKE_CURRENT_BINARY_DIR}/openstation-test-vendor")

    openstation_add_test(tool_declarations_test
        tests/tool_declarations_test.cpp
        src/assistant/tool_declarations.cpp
    )
    target_compile_definitions(tool_declarations_test PRIVATE
        OPENSTATION_TEST_VECTORS_DIR="${CMAKE_CURRENT_SOURCE_DIR}/tests/vectors")

    if(UNIX AND NOT APPLE)
        openstation_add_test(framebuffer_scroll_test
            tests/framebuffer_scroll_test.cpp
            src/hw/framebuffer_hw.cpp
        )
        target_link_libraries(framebuffer_scroll_test PRIVATE m)

        openstation_add_test(misc_repair_test
            tests/misc_repair_test.cpp
        )

        openstation_add_test(timer_manager_test
            tests/timer_manager_test.cpp
            src/assistant/timer_manager.cpp
        )
        find_package(Threads REQUIRED)
        target_link_libraries(timer_manager_test PRIVATE Threads::Threads)

        set(OPENSTATION_WS_SOURCES
            src/web/http_ws_server.cpp src/web/plain_conn.cpp src/web/ws_queue.cpp src/web/ws_bus_adapter.cpp
            src/core/event_bus.cpp src/core/thread_priority.cpp)
        openstation_add_test(http_bind_test
            tests/http_bind_test.cpp
            ${OPENSTATION_WS_SOURCES}
            src/api/middleware/host_check.cpp
            src/api/v1/errors.cpp
        )
        add_dependencies(http_bind_test web_assets_gen)
        target_include_directories(http_bind_test PRIVATE "${CMAKE_CURRENT_BINARY_DIR}/generated")
        target_link_libraries(http_bind_test PRIVATE Threads::Threads mbedcrypto)

        # API core (router, middleware chain, predicates): no hw/*, no main.cpp.
        set(OPENSTATION_API_SOURCES
            src/api/router.cpp
            src/api/scope_predicates.cpp
            src/api/v1/errors.cpp
            src/api/v1/info_routes.cpp
            src/api/middleware/host_check.cpp
            src/api/middleware/auth.cpp
            src/api/middleware/scope.cpp
        )
        foreach(t router_dispatch_test three_step_dispatch_test default_deny_test scope_predicates_test host_check_test
                  v1_errors_test info_routes_test)
            openstation_add_test(${t} tests/${t}.cpp ${OPENSTATION_API_SOURCES})
            add_dependencies(${t} legacy_route_table_gen)
            target_include_directories(${t} PRIVATE "${CMAKE_CURRENT_BINARY_DIR}/generated")
        endforeach()
        target_compile_definitions(router_dispatch_test PRIVATE
            OPENSTATION_LEGACY_ROUTES_MD="${CMAKE_CURRENT_SOURCE_DIR}/../docs/api/legacy-routes.md")

        # Host tool for tools/openapi/openapi_routes_test.py: the registered /api/v1 routes (without /compat/*) as JSON.
        add_executable(v1_routes_dump tests/v1_routes_dump.cpp ${OPENSTATION_API_SOURCES})
        target_include_directories(v1_routes_dump PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/src"
            "${CMAKE_CURRENT_SOURCE_DIR}/third_party" "${CMAKE_CURRENT_SOURCE_DIR}/third_party/mbedtls/include")
        target_compile_definitions(v1_routes_dump PRIVATE ${OPENSTATION_FLAG_DEFS})
        target_link_libraries(v1_routes_dump PRIVATE Threads::Threads mbedcrypto)

        # OPENSTATION_TEST_COUNTERS: test-only body-byte counter in http_ws_server.cpp (compiled into this target only;
        # scripts/check_release_binary.py forbids its marker in release binaries).
        openstation_add_test(http_server_router_it
            tests/http_server_router_it.cpp
            ${OPENSTATION_WS_SOURCES}
            ${OPENSTATION_API_SOURCES}
        )
        add_dependencies(http_server_router_it web_assets_gen legacy_route_table_gen)
        target_include_directories(http_server_router_it PRIVATE "${CMAKE_CURRENT_BINARY_DIR}/generated")
        target_compile_definitions(http_server_router_it PRIVATE OPENSTATION_TEST_COUNTERS=1)
        target_link_libraries(http_server_router_it PRIVATE Threads::Threads mbedcrypto)

        openstation_add_test(legacy_chain_it
            tests/legacy_chain_it.cpp
            ${OPENSTATION_WS_SOURCES}
            ${OPENSTATION_API_SOURCES}
        )
        add_dependencies(legacy_chain_it web_assets_gen legacy_route_table_gen)
        target_include_directories(legacy_chain_it PRIVATE "${CMAKE_CURRENT_BINARY_DIR}/generated")
        target_compile_definitions(legacy_chain_it PRIVATE OPENSTATION_TEST_COUNTERS=1)
        target_link_libraries(legacy_chain_it PRIVATE Threads::Threads mbedcrypto)

        # EventBus (T-11). event_bus_flood_test interposes malloc/pthread_mutex_lock: no sanitizers on it.
        openstation_add_test(mpsc_ring_test tests/mpsc_ring_test.cpp)
        openstation_add_test(event_bus_test tests/event_bus_test.cpp src/core/event_bus.cpp src/core/thread_priority.cpp)
        target_link_libraries(mpsc_ring_test PRIVATE Threads::Threads)
        target_link_libraries(event_bus_test PRIVATE Threads::Threads)
        if(NOT OPENSTATION_ENABLE_SANITIZERS AND NOT OPENSTATION_ENABLE_TSAN)
            add_executable(event_bus_flood_test tests/event_bus_flood_test.cpp src/core/event_bus.cpp src/core/thread_priority.cpp)
            target_include_directories(event_bus_flood_test PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/src")
            target_compile_options(event_bus_flood_test PRIVATE -UNDEBUG -O2 -Wall -Wextra)
            target_link_libraries(event_bus_flood_test PRIVATE Threads::Threads dl)
            add_test(NAME event_bus_flood_test COMMAND event_bus_flood_test)
        endif()

        openstation_add_test(thread_priority_test tests/thread_priority_test.cpp src/core/thread_priority.cpp)
        target_link_libraries(thread_priority_test PRIVATE Threads::Threads)

        openstation_add_test(ws_queue_test tests/ws_queue_test.cpp src/web/ws_queue.cpp src/core/event_bus.cpp src/core/thread_priority.cpp)
        target_link_libraries(ws_queue_test PRIVATE Threads::Threads)
        foreach(t ws_legacy_adapter_it ws_stalled_client_it)
            openstation_add_test(${t} tests/${t}.cpp ${OPENSTATION_WS_SOURCES} ${OPENSTATION_API_SOURCES})
            add_dependencies(${t} web_assets_gen legacy_route_table_gen)
            target_include_directories(${t} PRIVATE "${CMAKE_CURRENT_BINARY_DIR}/generated")
            target_link_libraries(${t} PRIVATE Threads::Threads mbedcrypto)
        endforeach()
        target_compile_definitions(ws_legacy_adapter_it PRIVATE
            OPENSTATION_WS_BASELINE_DIR="${CMAKE_CURRENT_SOURCE_DIR}/tests/contract/ws-baseline")
        if(OPENSTATION_ENABLE_TSAN)  # TSan run = correctness only (20 s, no p99 thresholds); timing is measured without it
            target_compile_definitions(ws_stalled_client_it PRIVATE OPENSTATION_STALLED_IT_CORRECTNESS=1)
        endif()

        openstation_add_test(wyoming_handshake_test
            tests/wyoming_handshake_test.cpp
            src/wyoming/wyoming_server.cpp
        )
        target_link_libraries(wyoming_handshake_test PRIVATE Threads::Threads)

        openstation_add_test(plugin_manager_test
            tests/plugin_manager_test.cpp
            src/plugins/plugin_manager.cpp
            src/net/http_client.cpp
            src/net/ssrf_guard.cpp
        )
        target_link_libraries(plugin_manager_test PRIVATE mbedtls mbedx509 mbedcrypto Threads::Threads)

        openstation_add_test(ssrf_guard_test
            tests/ssrf_guard_test.cpp
            src/net/ssrf_guard.cpp
            src/net/http_client.cpp
        )
        target_link_libraries(ssrf_guard_test PRIVATE mbedtls mbedx509 mbedcrypto Threads::Threads)

        openstation_add_test(dsp_plugin_test
            tests/dsp_plugin_test.cpp
            src/plugins/dsp_plugin.cpp
            src/plugins/plugin_manager.cpp
            src/net/http_client.cpp
            src/net/ssrf_guard.cpp
        )
        target_link_libraries(dsp_plugin_test PRIVATE mbedtls mbedx509 mbedcrypto Threads::Threads)
    endif()
endif()
