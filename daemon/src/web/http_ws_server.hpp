#pragma once

#include <atomic>
#include <cstdint>
#include <functional>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

#include "api/route_context.hpp"

namespace openstation {

struct HttpRequest {
    std::string method;
    std::string path;
    std::string query;
    std::string body;
    std::string body_file;
    std::string host;
    std::string origin;
    std::string content_type;
    std::string if_none_match;
    std::string content_sha256;  // X-Content-SHA256 (lowercase hex), checked for body_file routes
};

struct HttpResponse {
    int status = 200;
    std::string content_type = "application/json; charset=utf-8";
    std::string cache_control = "no-store";
    std::string etag;
    std::vector<uint8_t> body;

    static HttpResponse json(const std::string& s, int code = 200) {
        HttpResponse r;
        r.status = code;
        r.content_type = "application/json; charset=utf-8";
        r.body.assign(s.begin(), s.end());
        return r;
    }
    static HttpResponse bytes(std::vector<uint8_t> data, const std::string& mime, int code = 200) {
        HttpResponse r;
        r.status = code;
        r.content_type = mime;
        r.body = std::move(data);
        return r;
    }
};

// Result of IRequestRouter::on_headers (chain step 1).
struct RouteDecision {
    int status = 0;            // != 0: refuse; `response` is sent and the connection is closed (body not read)
    HttpResponse response;
    size_t body_limit = 2097152;  // 413 body_too_large when Content-Length exceeds it (before reading the body)
    bool body_file = false;       // stream the body to a staging file (req.body_file) instead of memory
    std::shared_ptr<void> state;  // router-private, handed back to on_body
};

// What HttpWsServer needs from the API layer. The server runs host/origin, the WS upgrade, chunked 501,
// OPTIONS and static files itself, before the router is asked anything.
class IRequestRouter {
public:
    virtual ~IRequestRouter() = default;
    // Called for /api/* once the headers (and host/origin) are checked; req.body is empty.
    virtual RouteDecision on_headers(const HttpRequest& req, const api::RequestMeta& meta) = 0;
    // Called after the body (or body_file) is complete. May still refuse (e.g. scope by body).
    virtual HttpResponse on_body(const HttpRequest& req, const api::RequestMeta& meta, RouteDecision& d) = 0;
};

class HttpWsServer {
public:
    using ApiHandler = std::function<HttpResponse(const HttpRequest&)>;
    using WsCmdHandler = std::function<void(const std::string& msg)>;

    HttpWsServer() = default;
    ~HttpWsServer();

    // Legacy overload: one lambda for every /api/* route, wrapped in a LegacyLambdaRouter with the pre-router
    // limits (160 MB body_file for /api/apps/install, 24 MB in memory for /api/bootanim/upload, 2 MB otherwise).
    bool start(int port, ApiHandler api_cb, WsCmdHandler ws_cb);
    // `router` is not owned and must outlive the server.
    bool start(int port, IRequestRouter* router, WsCmdHandler ws_cb);
    void stop();

    void broadcast_ws_text(const std::string& text);
    void broadcast_ws_audio(const int16_t* pcm, size_t samples);
    size_t ws_client_count() const;

    // Actual bound endpoint of the listening socket (getsockname). port() resolves port 0 requests.
    int port() const { return port_; }

    // Staging directory of body_file uploads (default: the device path of the pre-router code).
    void set_upload_dir(std::string dir) { upload_dir_ = std::move(dir); }

#ifdef OPENSTATION_TEST_COUNTERS
    // Test-only (never in release builds, see scripts/check_release_binary.py): body bytes consumed from sockets
    // after the headers were parsed. A request refused before its body is read adds 0.
    static uint64_t test_body_bytes_read();
    static void test_reset_counters();
#endif
    std::string listen_address() const;

private:
    struct WsClient {
        int fd = -1;
        bool want_audio = false;
        std::atomic<bool> dead{false};
        std::mutex send_mu;
    };

    struct ConnSlot {
        int fd = -1;
        std::atomic<bool> finished{false};
        std::thread thr;
    };

    void accept_loop();
    void handle_connection(std::shared_ptr<ConnSlot> slot);
    void remove_ws_client(int cfd);
    bool send_ws_frame(int fd, uint8_t opcode, const uint8_t* data, size_t len);
    void broadcast_ws_frame(uint8_t opcode, const uint8_t* data, size_t len, bool audio_only);

    int port_ = 8080;
    // atomic: stop() closes it while accept_loop() (another thread) reads it (found by TSan, http_server_router_it)
    std::atomic<int> listen_fd_{-1};
    IRequestRouter* router_ = nullptr;
    std::unique_ptr<IRequestRouter> owned_router_;
    std::string upload_dir_ = "/data/local/openstation/app_upload_tmp";
    WsCmdHandler ws_cb_;

    std::atomic<bool> running_{false};
    std::thread accept_thread_;

    std::mutex conn_mu_;
    std::vector<std::shared_ptr<ConnSlot>> conns_;

    std::mutex ws_mu_;
    std::vector<std::shared_ptr<WsClient>> ws_clients_;
    std::atomic<size_t> ws_client_count_{0};
};

} // namespace openstation
