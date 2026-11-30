#include "web/http_ws_server.hpp"
#include "web/conn.hpp"
#include "api/middleware/host_check.hpp"
#include "api/v1/errors.hpp"
#include "core/thread_priority.hpp"
#include "utils/logger.hpp"
#include "web_assets.hpp"

#include <algorithm>
#include <arpa/inet.h>
#include <cctype>
#include <cerrno>
#include <chrono>
#include <cstdio>
#include <cstring>
#include <fcntl.h>
#include <netinet/in.h>
#include <netinet/tcp.h>
#include <poll.h>
#include <sys/resource.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <unistd.h>

#include "mbedtls/sha256.h"

namespace openstation {

namespace {

constexpr size_t kMaxConnections = 64;

// Compact RFC 3174 SHA-1 for WebSocket Sec-WebSocket-Accept handshake
void sha1_digest(const std::string& input, uint8_t out[20]) {
    uint32_t h0 = 0x67452301;
    uint32_t h1 = 0xEFCDAB89;
    uint32_t h2 = 0x98BADCFE;
    uint32_t h3 = 0x10325476;
    uint32_t h4 = 0xC3D2E1F0;

    std::vector<uint8_t> msg(input.begin(), input.end());
    uint64_t bit_len = static_cast<uint64_t>(msg.size()) * 8ULL;
    msg.push_back(0x80);
    while ((msg.size() % 64) != 56) msg.push_back(0x00);
    for (int i = 7; i >= 0; --i) {
        msg.push_back(static_cast<uint8_t>((bit_len >> (i * 8)) & 0xFF));
    }

    auto rotl = [](uint32_t x, int n) -> uint32_t {
        return (x << n) | (x >> (32 - n));
    };

    for (size_t off = 0; off < msg.size(); off += 64) {
        uint32_t w[80];
        for (int i = 0; i < 16; ++i) {
            w[i] = (static_cast<uint32_t>(msg[off + i * 4]) << 24) |
                   (static_cast<uint32_t>(msg[off + i * 4 + 1]) << 16) |
                   (static_cast<uint32_t>(msg[off + i * 4 + 2]) << 8) |
                   static_cast<uint32_t>(msg[off + i * 4 + 3]);
        }
        for (int i = 16; i < 80; ++i) {
            w[i] = rotl(w[i - 3] ^ w[i - 8] ^ w[i - 14] ^ w[i - 16], 1);
        }
        uint32_t a = h0, b = h1, c = h2, d = h3, e = h4;
        for (int i = 0; i < 80; ++i) {
            uint32_t f = 0, k = 0;
            if (i < 20) { f = (b & c) | ((~b) & d); k = 0x5A827999; }
            else if (i < 40) { f = b ^ c ^ d; k = 0x6ED9EBA1; }
            else if (i < 60) { f = (b & c) | (b & d) | (c & d); k = 0x8F1BBCDC; }
            else { f = b ^ c ^ d; k = 0xCA62C1D6; }
            uint32_t temp = rotl(a, 5) + f + e + k + w[i];
            e = d;
            d = c;
            c = rotl(b, 30);
            b = a;
            a = temp;
        }
        h0 += a; h1 += b; h2 += c; h3 += d; h4 += e;
    }

    uint32_t hs[5] = {h0, h1, h2, h3, h4};
    for (int i = 0; i < 5; ++i) {
        out[i * 4 + 0] = static_cast<uint8_t>((hs[i] >> 24) & 0xFF);
        out[i * 4 + 1] = static_cast<uint8_t>((hs[i] >> 16) & 0xFF);
        out[i * 4 + 2] = static_cast<uint8_t>((hs[i] >> 8) & 0xFF);
        out[i * 4 + 3] = static_cast<uint8_t>(hs[i] & 0xFF);
    }
}

std::string base64_encode(const uint8_t* data, size_t len) {
    static const char* kTbl = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    std::string out;
    out.reserve(((len + 2) / 3) * 4);
    for (size_t i = 0; i < len; i += 3) {
        uint32_t v = static_cast<uint32_t>(data[i]) << 16;
        if (i + 1 < len) v |= static_cast<uint32_t>(data[i + 1]) << 8;
        if (i + 2 < len) v |= static_cast<uint32_t>(data[i + 2]);
        out.push_back(kTbl[(v >> 18) & 0x3F]);
        out.push_back(kTbl[(v >> 12) & 0x3F]);
        out.push_back(i + 1 < len ? kTbl[(v >> 6) & 0x3F] : '=');
        out.push_back(i + 2 < len ? kTbl[v & 0x3F] : '=');
    }
    return out;
}

bool send_all(int fd, const void* buf, size_t len) {
    const uint8_t* p = static_cast<const uint8_t*>(buf);
    size_t sent = 0;
    while (sent < len) {
        ssize_t n = send(fd, p + sent, len - sent, MSG_NOSIGNAL);
        if (n <= 0) return false;
        sent += static_cast<size_t>(n);
    }
    return true;
}

const char* status_text(int code) {
    switch (code) {
        case 200: return "OK";
        case 204: return "No Content";
        case 401: return "Unauthorized";
        case 400: return "Bad Request";
        case 403: return "Forbidden";
        case 404: return "Not Found";
        case 405: return "Method Not Allowed";
        case 409: return "Conflict";
        case 410: return "Gone";
        case 413: return "Payload Too Large";
        case 428: return "Precondition Required";
        case 429: return "Too Many Requests";
        case 500: return "Internal Server Error";
        default: return "OK";
    }
}

#ifdef OPENSTATION_TEST_COUNTERS
// Marker for scripts/check_release_binary.py: a release binary must not contain it.
__attribute__((used)) const char kTestCountersMarker[] = "openstation-test-counters";
std::atomic<uint64_t> g_body_bytes_read{0};
inline void count_body_bytes(size_t n) { g_body_bytes_read.fetch_add(n, std::memory_order_relaxed); }
#else
inline void count_body_bytes(size_t) {}
#endif

struct WsInFrame {
    uint8_t opcode = 0;
    std::string payload;
};

// Incremental client->server frame parser: the connection thread is also the writer, so it must never block
// waiting for the rest of a frame. Continuation frames are passed through as before (the handler ignores them).
class WsFrameParser {
public:
    // false = protocol violation (payload > 256 KiB, same limit as before).
    bool feed(const uint8_t* d, size_t n, std::vector<WsInFrame>& out) {
        buf_.append(reinterpret_cast<const char*>(d), n);
        size_t pos = 0;
        for (;;) {
            const size_t avail = buf_.size() - pos;
            if (avail < 2) break;
            const uint8_t b0 = static_cast<uint8_t>(buf_[pos]), b1 = static_cast<uint8_t>(buf_[pos + 1]);
            const bool masked = (b1 & 0x80) != 0;
            uint64_t plen = b1 & 0x7F;
            size_t hlen = 2;
            if (plen == 126) {
                if (avail < 4) break;
                plen = (static_cast<uint64_t>(static_cast<uint8_t>(buf_[pos + 2])) << 8) |
                       static_cast<uint8_t>(buf_[pos + 3]);
                hlen = 4;
            } else if (plen == 127) {
                if (avail < 10) break;
                plen = 0;
                for (int i = 0; i < 8; ++i) plen = (plen << 8) | static_cast<uint8_t>(buf_[pos + 2 + i]);
                hlen = 10;
            }
            if (plen > 262144) return false;
            const size_t mlen = masked ? 4 : 0;
            if (avail < hlen + mlen + plen) break;
            WsInFrame f;
            f.opcode = b0 & 0x0F;
            f.payload.assign(buf_, pos + hlen + mlen, static_cast<size_t>(plen));
            if (masked) {
                for (size_t i = 0; i < f.payload.size(); ++i) f.payload[i] ^= buf_[pos + hlen + (i % 4)];
            }
            out.push_back(std::move(f));
            pos += hlen + mlen + static_cast<size_t>(plen);
        }
        buf_.erase(0, pos);
        return true;
    }
    bool has_partial() const { return !buf_.empty(); }

private:
    std::string buf_;
};

std::string hex_lower(const unsigned char* d, size_t n) {
    static const char* kHex = "0123456789abcdef";
    std::string s;
    for (size_t i = 0; i < n; ++i) {
        s.push_back(kHex[d[i] >> 4]);
        s.push_back(kHex[d[i] & 15]);
    }
    return s;
}

} // namespace

#ifdef OPENSTATION_TEST_COUNTERS
uint64_t HttpWsServer::test_body_bytes_read() { return g_body_bytes_read.load(std::memory_order_relaxed); }
void HttpWsServer::test_reset_counters() { g_body_bytes_read.store(0, std::memory_order_relaxed); }
#endif

HttpWsServer::~HttpWsServer() {
    stop();
}

bool HttpWsServer::start(int port, IRequestRouter* router, WsCmdHandler ws_cb) {
    if (running_.load()) stop();
    {   // Every WS client holds a socket plus an eventfd, and 4 descriptors per connection slot are budgeted (spec §3).
        constexpr rlim_t kNeeded = 4 * kMaxConnections;
        struct rlimit rl {};
        if (getrlimit(RLIMIT_NOFILE, &rl) == 0 && rl.rlim_cur < kNeeded) {
            rl.rlim_cur = rl.rlim_max == RLIM_INFINITY ? kNeeded : std::min<rlim_t>(kNeeded, rl.rlim_max);
            if (rl.rlim_cur < kNeeded || setrlimit(RLIMIT_NOFILE, &rl) != 0) {
                LOGE("HttpServer", "RLIMIT_NOFILE below %d, refusing to start", static_cast<int>(kNeeded));
                return false;
            }
        }
    }
    port_ = port;
    router_ = router;
    ws_cb_ = std::move(ws_cb);

    listen_fd_ = socket(AF_INET, SOCK_STREAM, 0);
    if (listen_fd_ < 0) {
        LOGE("HttpServer", "socket() failed: %s", strerror(errno));
        return false;
    }
    int opt = 1;
    setsockopt(listen_fd_, SOL_SOCKET, SO_REUSEADDR, &opt, sizeof(opt));

    struct sockaddr_in addr {};
    addr.sin_family = AF_INET;
    // M0 AC-5: loopback only. LAN clients reach the API through the authenticated listener (later M0 tasks).
    addr.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    addr.sin_port = htons(static_cast<uint16_t>(port_));
    if (::bind(listen_fd_, reinterpret_cast<struct sockaddr*>(&addr), sizeof(addr)) < 0) {
        LOGE("HttpServer", "bind(:%d) failed: %s", port_, strerror(errno));
        ::close(listen_fd_);
        listen_fd_ = -1;
        return false;
    }
    if (listen(listen_fd_, 16) < 0) {
        LOGE("HttpServer", "listen() failed: %s", strerror(errno));
        ::close(listen_fd_);
        listen_fd_ = -1;
        return false;
    }

    if (port_ == 0) {
        struct sockaddr_in bound {};
        socklen_t blen = sizeof(bound);
        if (getsockname(listen_fd_, reinterpret_cast<struct sockaddr*>(&bound), &blen) == 0) {
            port_ = ntohs(bound.sin_port);
        }
    }

    running_.store(true);
    accept_thread_ = std::thread(&HttpWsServer::accept_loop, this);
    LOGI("HttpServer", "Listening on http://127.0.0.1:%d", port_);
    return true;
}

std::string HttpWsServer::listen_address() const {
    if (listen_fd_ < 0) return "";
    struct sockaddr_in bound {};
    socklen_t blen = sizeof(bound);
    if (getsockname(listen_fd_, reinterpret_cast<struct sockaddr*>(&bound), &blen) != 0) return "";
    char buf[INET_ADDRSTRLEN] = {};
    if (!inet_ntop(AF_INET, &bound.sin_addr, buf, sizeof(buf))) return "";
    return buf;
}

void HttpWsServer::stop() {
    running_.store(false);
    if (const int lfd = listen_fd_.exchange(-1); lfd >= 0) {
        shutdown(lfd, SHUT_RDWR);
        ::close(lfd);
    }
    if (accept_thread_.joinable()) accept_thread_.join();
    ws_adapter_.shutdown_all();  // marks clients dead, wakes their writers and shuts the sockets down
    std::vector<std::shared_ptr<ConnSlot>> all_conns;
    {
        std::lock_guard<std::mutex> lk(conn_mu_);
        for (const auto& s : conns_) {
            if (s->fd >= 0) shutdown(s->fd, SHUT_RDWR);
        }
        all_conns.swap(conns_);
    }
    for (auto& s : all_conns) {
        if (s->thr.joinable()) s->thr.join();
    }
}

void HttpWsServer::accept_loop() {
    core::apply_thread_role(core::ThreadRole::Http);
    while (running_.load()) {
        struct sockaddr_in ca {};
        socklen_t cl = sizeof(ca);
        int cfd = accept(listen_fd_, reinterpret_cast<struct sockaddr*>(&ca), &cl);
        if (cfd < 0) {
            if (!running_.load()) break;
            usleep(50000);
            continue;
        }
        int nodelay = 1;
        setsockopt(cfd, IPPROTO_TCP, TCP_NODELAY, &nodelay, sizeof(nodelay));

        std::vector<std::shared_ptr<ConnSlot>> reaped;
        {
            std::lock_guard<std::mutex> lk(conn_mu_);
            for (auto it = conns_.begin(); it != conns_.end();) {
                if ((*it)->finished.load()) {
                    reaped.push_back(std::move(*it));
                    it = conns_.erase(it);
                } else {
                    ++it;
                }
            }
            if (!running_.load() || conns_.size() >= kMaxConnections) {
                ::close(cfd);
            } else {
                auto slot = std::make_shared<ConnSlot>();
                slot->fd = cfd;
                slot->thr = std::thread(&HttpWsServer::handle_connection, this, slot);
                conns_.push_back(std::move(slot));
            }
        }
        for (auto& r : reaped) {
            if (r->thr.joinable()) r->thr.join();
        }
    }
}

void HttpWsServer::handle_connection(std::shared_ptr<ConnSlot> slot) {
    core::apply_thread_role(core::ThreadRole::Http);
    int cfd = slot->fd;
    struct Guard {
        HttpWsServer* srv;
        std::shared_ptr<ConnSlot> s;
        int fd;
        std::string upload_tmp_file;
        ~Guard() {
            if (!upload_tmp_file.empty()) {
                ::unlink(upload_tmp_file.c_str());
            }
            {
                std::lock_guard<std::mutex> lk(srv->conn_mu_);
                s->fd = -1;
            }
            ::close(fd);
            s->finished.store(true);
        }
    } guard{this, slot, cfd, ""};

    struct timeval tv {10, 0};
    setsockopt(cfd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
    struct timeval stv {2, 0};
    setsockopt(cfd, SOL_SOCKET, SO_SNDTIMEO, &stv, sizeof(stv));

    auto recv_with_deadline = [&](void* dst, size_t cap, std::chrono::steady_clock::time_point dl) -> ssize_t {
        while (running_.load()) {
            auto left = std::chrono::duration_cast<std::chrono::milliseconds>(
                dl - std::chrono::steady_clock::now()).count();
            if (left <= 0) return -2; // timeout
            struct pollfd pfd {cfd, POLLIN, 0};
            int pr = ::poll(&pfd, 1, static_cast<int>(std::min<int64_t>(1000, left)));
            if (pr < 0) {
                if (errno == EINTR) continue;
                return -1;
            }
            if (pr == 0) continue;
            ssize_t r = ::recv(cfd, dst, cap, 0);
            if (r < 0 && errno == EINTR) continue;
            return r;
        }
        return -1;
    };

    const auto hdr_deadline = std::chrono::steady_clock::now() + std::chrono::seconds(10);
    std::string raw;
    raw.reserve(2048);
    char tmp[2048];
    size_t hdr_end = std::string::npos;
    while (running_.load() && raw.size() < 32768) {
        ssize_t n = recv_with_deadline(tmp, sizeof(tmp), hdr_deadline);
        if (n <= 0) return;
        raw.append(tmp, static_cast<size_t>(n));
        hdr_end = raw.find("\r\n\r\n");
        if (hdr_end != std::string::npos) break;
    }
    if (hdr_end == std::string::npos) return;

    std::string hdr_block = raw.substr(0, hdr_end);
    std::string leftover = raw.substr(hdr_end + 4);

    // Parse request line
    size_t line_end = hdr_block.find("\r\n");
    std::string req_line = line_end == std::string::npos ? hdr_block : hdr_block.substr(0, line_end);
    size_t sp1 = req_line.find(' ');
    size_t sp2 = sp1 != std::string::npos ? req_line.find(' ', sp1 + 1) : std::string::npos;
    if (sp1 == std::string::npos || sp2 == std::string::npos) return;

    HttpRequest req;
    req.method = req_line.substr(0, sp1);
    std::string full_uri = req_line.substr(sp1 + 1, sp2 - sp1 - 1);
    size_t qm = full_uri.find('?');
    if (qm == std::string::npos) {
        req.path = full_uri;
    } else {
        req.path = full_uri.substr(0, qm);
        req.query = full_uri.substr(qm + 1);
    }

    // Parse headers
    size_t content_length = 0;
    bool is_chunked = false;
    bool is_ws = false;
    std::string ws_key;
    std::string ws_protocol;
    std::string sec_fetch_site;
    std::string authorization;
    size_t pos = line_end == std::string::npos ? hdr_block.size() : line_end + 2;
    while (pos < hdr_block.size()) {
        size_t next = hdr_block.find("\r\n", pos);
        if (next == std::string::npos) next = hdr_block.size();
        std::string hline = hdr_block.substr(pos, next - pos);
        size_t colon = hline.find(':');
        if (colon != std::string::npos) {
            std::string k = hline.substr(0, colon);
            std::string v = hline.substr(colon + 1);
            for (char& c : k) c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
            while (!v.empty() && (v.front() == ' ' || v.front() == '\t')) v.erase(v.begin());
            if (k == "content-length") {
                content_length = static_cast<size_t>(std::strtoull(v.c_str(), nullptr, 10));
            } else if (k == "transfer-encoding") {
                std::string lv = v;
                for (char& c : lv) c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
                if (lv.find("chunked") != std::string::npos) is_chunked = true;
            } else if (k == "host") {
                req.host = v;
            } else if (k == "origin") {
                req.origin = v;
            } else if (k == "sec-fetch-site") {
                sec_fetch_site = v;
            } else if (k == "content-type") {
                req.content_type = v;
            } else if (k == "if-none-match") {
                req.if_none_match = v;
            } else if (k == "authorization") {
                authorization = v;
            } else if (k == "x-content-sha256") {
                for (char& c : v) c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
                req.content_sha256 = v;
            } else if (k == "upgrade") {
                for (char& c : v) c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
                if (v.find("websocket") != std::string::npos) is_ws = true;
            } else if (k == "sec-websocket-key") {
                ws_key = v;
            } else if (k == "sec-websocket-protocol") {
                ws_protocol = v;
            }
        }
        pos = next + 2;
    }

    auto write_http_response = [&](const HttpResponse& r) {
        std::string hdr =
            "HTTP/1.1 " + std::to_string(r.status) + " " + status_text(r.status) + "\r\n" +
            "Content-Type: " + r.content_type + "\r\n" +
            "Content-Length: " + std::to_string(r.body.size()) + "\r\n" +
            "Cache-Control: " + (r.cache_control.empty() ? std::string("no-store") : r.cache_control) + "\r\n";
        if (!r.etag.empty()) {
            hdr += "ETag: " + r.etag + "\r\n";
        }
        if (r.retry_after_sec > 0) hdr += "Retry-After: " + std::to_string(r.retry_after_sec) + "\r\n";
        hdr += "Connection: close\r\n\r\n";
        send_all(cfd, hdr.data(), hdr.size());
        if (!r.body.empty()) {
            send_all(cfd, r.body.data(), r.body.size());
        }
    };

    // Everything the router chain needs beyond HttpRequest. The peer of a loopback-only listener is loopback.
    api::RequestMeta meta;
    meta.listener = api::Listener::loopback;
    meta.listen_port = port_;
    meta.peer_ip = "127.0.0.1";
    meta.http10 = req_line.size() >= 8 && req_line.compare(req_line.size() - 8, 8, "HTTP/1.0") == 0;
    meta.sec_fetch_site = sec_fetch_site;
    meta.authorization = authorization;

    // Refused before the body is read: answer, then close without resetting the peer's unread upload
    // (a plain close() with unread data sends RST and the client may never see the response).
    auto refuse = [&](const HttpResponse& r) {
        write_http_response(r);
        if (!is_chunked && content_length <= leftover.size()) return;  // nothing of the request is left unread
        ::shutdown(cfd, SHUT_WR);
        const auto dl = std::chrono::steady_clock::now() + std::chrono::milliseconds(250);
        size_t drained = 0;
        char sink[4096];
        while (drained < 262144 && running_.load()) {
            ssize_t n = recv_with_deadline(sink, sizeof(sink), dl);
            if (n <= 0) break;
            drained += static_cast<size_t>(n);
        }
    };

    // Host/Origin check (M0 AC-13 host_check, loopback listener): blocks DNS rebinding and cross-site requests
    // from a browser on this device. INVARIANT: runs for EVERY request right after the headers, before the WS
    // upgrade, chunked 501, OPTIONS, static files and the router (api/middleware/host_check.hpp).
    {
        const auto hd = api::host_origin_decision({port_, meta.http10, req.host, req.origin, sec_fetch_site});
        if (hd != api::HostOriginResult::ok) {
            refuse(api::v1::refusal_response(req.path, api::host_origin_status(hd), api::host_origin_code(hd)));
            return;
        }
    }

    // WebSocket upgrade path
    if (is_ws && req.path == "/ws" && !ws_key.empty()) {
        static const char* kGuid = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
        uint8_t digest[20];
        sha1_digest(ws_key + kGuid, digest);
        std::string accept_key = base64_encode(digest, 20);
        std::string resp =
            "HTTP/1.1 101 Switching Protocols\r\n"
            "Upgrade: websocket\r\n"
            "Connection: Upgrade\r\n"
            "Sec-WebSocket-Accept: " + accept_key + "\r\n";
        if (!ws_protocol.empty()) {
            resp += "Sec-WebSocket-Protocol: " + ws_protocol + "\r\n";
        }
        resp += "\r\n";
        if (!send_all(cfd, resp.data(), resp.size())) return;
        struct timeval notv {0, 0};
        setsockopt(cfd, SOL_SOCKET, SO_RCVTIMEO, &notv, sizeof(notv));

        auto ws_client = ws_adapter_.add_client(cfd);
        auto conn = make_plain_conn(cfd);
        WsFrameParser parser;
        std::vector<WsInFrame> frames;
        using Clock = std::chrono::steady_clock;
        auto last_rx = Clock::now();  // idle heartbeat: ping after 45 s of silence, drop 15 s after an unanswered ping
        auto partial_since = last_rx;
        bool awaiting_pong = false;
        bool broken = false;
        bool pending_out = false;
        bool closing = false;
        auto close_deadline = last_rx;

        // Handles one parsed frame; false = close the connection.
        auto on_frame = [&](const WsInFrame& f) -> bool {
            if (f.opcode == 0x08) return false;  // close
            if (f.opcode == 0x09) {              // ping -> pong (through the queue: the writer thread owns the socket)
                ws_client->queue.push_control(0x0A, f.payload.data(), std::min<size_t>(f.payload.size(), 125));
            } else if (f.opcode == 0x01) {
                if (f.payload.find("\"mic_audio\"") != std::string::npos) {
                    ws_client->want_audio.store(f.payload.find("true") != std::string::npos);
                } else if (ws_cb_) {
                    ws_cb_(f.payload);
                }
            }
            return true;
        };
        auto feed = [&](const uint8_t* d, size_t n) -> bool {
            frames.clear();
            if (!parser.feed(d, n, frames)) return false;
            for (const auto& f : frames) {
                if (!on_frame(f)) return false;
            }
            return true;
        };
        if (!leftover.empty() && !feed(reinterpret_cast<const uint8_t*>(leftover.data()), leftover.size())) broken = true;

        // The single writer: this thread alone writes to the socket. POLLOUT is requested only while a write is
        // incomplete; the eventfd is signalled by producers on the empty -> non-empty transition.
        while (!broken && running_.load() && !ws_client->dead.load()) {
            if (!closing) {
                const auto v = ws_client->queue.verdict();
                if (v != WsQueue::Verdict::Ok) {
                    // Stalled client or resync storm: flush a Close(1008) behind the frame in flight, then drop.
                    LOGW("HttpServer", "ws client dropped: %s", v == WsQueue::Verdict::Stalled ? "stalled" : "resync storm");
                    ws_client->queue.begin_close(1008);
                    closing = true;
                    close_deadline = Clock::now() + std::chrono::seconds(2);
                }
            } else if (Clock::now() > close_deadline) {
                break;
            }
            pending_out = false;
            WsQueue::Chunk c;
            while (ws_client->queue.next_chunk(c)) {
                const ssize_t n = conn->write(c.data, c.len, c.more);
                if (n < 0) {
                    broken = true;
                    break;
                }
                if (n > 0) ws_client->queue.advance(static_cast<size_t>(n));
                if (static_cast<size_t>(n) < c.len) {
                    pending_out = true;
                    break;
                }
            }
            if (broken || (closing && !ws_client->queue.has_pending())) break;

            const auto now = Clock::now();
            auto ms_until = [&](Clock::time_point t) {
                return std::max<int64_t>(0, std::chrono::duration_cast<std::chrono::milliseconds>(t - now).count());
            };
            int64_t wait_ms = std::min<int64_t>(1000, ms_until(last_rx + std::chrono::seconds(awaiting_pong ? 15 : 45)));
            if (pending_out || ws_client->queue.has_pending()) wait_ms = std::min<int64_t>(wait_ms, 250);  // stall checks
            if (parser.has_partial()) wait_ms = std::min<int64_t>(wait_ms, ms_until(partial_since + std::chrono::seconds(15)));
            struct pollfd pfds[2] = {{conn->fd(), static_cast<short>(POLLIN | (pending_out ? POLLOUT : 0)), 0},
                                     {ws_client->wake_fd, POLLIN, 0}};
            const int pr = ::poll(pfds, 2, static_cast<int>(wait_ms));
            if (pr < 0) {
                if (errno == EINTR) continue;
                break;
            }
            if (pfds[1].revents & POLLIN) {
                uint64_t cnt = 0;
                ssize_t r = ::read(ws_client->wake_fd, &cnt, sizeof(cnt));
                (void)r;
            }
            if (pfds[0].revents & (POLLIN | POLLHUP | POLLERR)) {
                uint8_t buf[4096];
                const ssize_t n = conn->read(buf, sizeof(buf), 0);
                if (n == 0 || n == -1) break;
                if (n > 0) {
                    last_rx = Clock::now();
                    awaiting_pong = false;
                    const bool had_partial = parser.has_partial();
                    const bool ok = feed(buf, static_cast<size_t>(n));
                    if (!ok) break;
                    if (parser.has_partial() && (!had_partial || !frames.empty())) partial_since = last_rx;
                }
            }
            const auto after = Clock::now();
            if (parser.has_partial() && after - partial_since > std::chrono::seconds(15)) break;  // stuck mid-frame
            if (after - last_rx >= std::chrono::seconds(awaiting_pong ? 15 : 45)) {
                if (awaiting_pong) break;
                ws_client->queue.push_control(0x09, nullptr, 0);
                awaiting_pong = true;
                last_rx = after;
            }
        }
        ws_adapter_.remove_client(ws_client);
        return;
    }

    if (is_chunked) {
        refuse(HttpResponse::json("{\"error\":\"chunked transfer-encoding not supported\"}", 501));
        return;
    }

    // OPTIONS: 204 without CORS headers (the UI is same-origin), answered before any body is read.
    if (req.method == "OPTIONS") {
        HttpResponse r;
        r.status = 204;
        refuse(r);
        return;
    }

    // Static Web UI (everything that is not /api/*), also without reading a body.
    if (req.path.rfind("/api/", 0) != 0 || !router_) {
        HttpResponse resp;
        const auto* asset = web_assets::find(req.path);
        if (asset) {
            resp.etag = asset->etag ? asset->etag : "";
            resp.cache_control = "public, max-age=300, must-revalidate";
            resp.content_type = asset->mime;
            if (!req.if_none_match.empty() && !resp.etag.empty() && req.if_none_match == resp.etag) {
                resp.status = 304;
            } else {
                resp.status = 200;
                resp.body.assign(asset->data, asset->data + asset->size);
            }
        } else {
            resp = HttpResponse::json("{\"error\":\"not found\"}", 404);
        }
        refuse(resp);
        return;
    }

    // Chain step 1 (route, auth, coarse scope) from the headers alone; a refusal never reads the body.
    RouteDecision route = router_->on_headers(req, meta);
    if (route.status != 0) {
        refuse(route.response);
        return;
    }
    const size_t max_body = route.body_limit;
    if (content_length > max_body) {
        refuse(api::v1::refusal_response(req.path, 413, "body_too_large"));
        return;
    }

    const auto body_deadline = std::chrono::steady_clock::now() +
                               std::chrono::seconds(content_length > 262144 ? 120 : 15);
    if (leftover.size() > content_length) leftover.resize(content_length);
    count_body_bytes(leftover.size());

    if (route.body_file && content_length > 0) {
        static std::atomic<uint64_t> upload_seq{0};
        ::mkdir(upload_dir_.c_str(), 0755);
        std::string ufile = upload_dir_ + "/upload_" + std::to_string(upload_seq.fetch_add(1) + 1) + ".apk";
        FILE* fp = ::fopen(ufile.c_str(), "wb");
        if (!fp) {
            write_http_response(HttpResponse::json("{\"ok\":false,\"error\":\"failed to open upload staging file\"}", 500));
            return;
        }
        guard.upload_tmp_file = ufile;
        // X-Content-SHA256: hash while streaming; a mismatch deletes the staging file (Guard) and answers 400.
        const bool want_hash = !req.content_sha256.empty();
        mbedtls_sha256_context sha;
        mbedtls_sha256_init(&sha);
        if (want_hash) mbedtls_sha256_starts(&sha, 0);
        struct ShaFree { mbedtls_sha256_context* c; ~ShaFree() { mbedtls_sha256_free(c); } } sha_free{&sha};
        size_t written = 0;
        if (!leftover.empty()) {
            if (::fwrite(leftover.data(), 1, leftover.size(), fp) != leftover.size()) {
                ::fclose(fp);
                write_http_response(HttpResponse::json("{\"ok\":false,\"error\":\"disk write failed\"}", 500));
                return;
            }
            if (want_hash) mbedtls_sha256_update(&sha, reinterpret_cast<const unsigned char*>(leftover.data()), leftover.size());
            written += leftover.size();
            leftover.clear();
        }
        std::vector<char> io_buf(65536);
        bool io_err = false;
        bool io_timeout = false;
        while (written < content_length && running_.load()) {
            size_t want = std::min(io_buf.size(), content_length - written);
            ssize_t n = recv_with_deadline(io_buf.data(), want, body_deadline);
            if (n == -2) { io_timeout = true; break; }
            if (n <= 0) { io_err = true; break; }
            count_body_bytes(static_cast<size_t>(n));
            if (::fwrite(io_buf.data(), 1, static_cast<size_t>(n), fp) != static_cast<size_t>(n)) {
                io_err = true;
                break;
            }
            if (want_hash) mbedtls_sha256_update(&sha, reinterpret_cast<const unsigned char*>(io_buf.data()), static_cast<size_t>(n));
            written += static_cast<size_t>(n);
        }
        ::fflush(fp);
        ::fsync(::fileno(fp));
        ::fclose(fp);
        if (io_timeout) {
            write_http_response(HttpResponse::json("{\"ok\":false,\"error\":\"upload timeout\"}", 408));
            return;
        }
        if (io_err || written != content_length) {
            write_http_response(HttpResponse::json("{\"ok\":false,\"error\":\"incomplete request body\"}", 400));
            return;
        }
        if (want_hash) {
            unsigned char digest[32];
            mbedtls_sha256_finish(&sha, digest);
            if (hex_lower(digest, sizeof(digest)) != req.content_sha256) {
                write_http_response(HttpResponse::json("{\"error\":\"body_hash_mismatch\"}", 400));
                return;
            }
        }
        req.body_file = ufile;
    } else {
        req.body = std::move(leftover);
        if (content_length > req.body.size()) {
            req.body.reserve(std::min<size_t>(content_length, 262144ULL));
        }
        std::vector<char> big_tmp(content_length > 262144 ? 32768 : 0);
        bool io_timeout = false;
        while (req.body.size() < content_length && running_.load()) {
            char* dst_ptr = big_tmp.empty() ? tmp : big_tmp.data();
            size_t dst_cap = big_tmp.empty() ? sizeof(tmp) : big_tmp.size();
            ssize_t n = recv_with_deadline(dst_ptr, std::min(dst_cap, content_length - req.body.size()), body_deadline);
            if (n == -2) { io_timeout = true; break; }
            if (n <= 0) break;
            count_body_bytes(static_cast<size_t>(n));
            req.body.append(dst_ptr, static_cast<size_t>(n));
        }
        if (io_timeout) {
            write_http_response(HttpResponse::json("{\"error\":\"request body timeout\"}", 408));
            return;
        }
        if (req.body.size() != content_length) {
            write_http_response(HttpResponse::json("{\"error\":\"incomplete request body\"}", 400));
            return;
        }
    }

    // Chain step 3 (fine scope by the body, step-up, handler).
    meta.body_ready = true;
    write_http_response(router_->on_body(req, meta, route));
}

} // namespace openstation
