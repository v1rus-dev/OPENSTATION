#pragma once
// Minimal blocking WebSocket test client for the loopback integration tests (ws_legacy_adapter_it, ws_stalled_client_it).
#include <arpa/inet.h>
#include <cstdint>
#include <cstring>
#include <netinet/in.h>
#include <poll.h>
#include <string>
#include <sys/socket.h>
#include <unistd.h>

struct WsTestFrame {
    uint8_t opcode = 0;
    std::string payload;
};

class WsTestClient {
public:
    WsTestClient() = default;
    WsTestClient(const WsTestClient&) = delete;
    WsTestClient& operator=(const WsTestClient&) = delete;
    ~WsTestClient() { close_fd(); }

    // `rcvbuf` > 0 shrinks the receive buffer (set before connect) so a client that stops reading stalls the server fast.
    bool connect_to(int port, int rcvbuf = 0) {
        fd_ = ::socket(AF_INET, SOCK_STREAM, 0);
        if (fd_ < 0) return false;
        if (rcvbuf > 0) setsockopt(fd_, SOL_SOCKET, SO_RCVBUF, &rcvbuf, sizeof(rcvbuf));
        struct sockaddr_in a {};
        a.sin_family = AF_INET;
        a.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
        a.sin_port = htons(static_cast<uint16_t>(port));
        if (::connect(fd_, reinterpret_cast<struct sockaddr*>(&a), sizeof(a)) != 0) return false;
        const std::string req = "GET /ws HTTP/1.1\r\nHost: 127.0.0.1:" + std::to_string(port) +
                                "\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                                "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\nSec-WebSocket-Version: 13\r\n\r\n";
        if (::send(fd_, req.data(), req.size(), MSG_NOSIGNAL) != static_cast<ssize_t>(req.size())) return false;
        for (;;) {
            if (!fill(5000)) return false;
            const size_t e = buf_.find("\r\n\r\n");
            if (e != std::string::npos) {
                const bool ok = buf_.compare(0, 12, "HTTP/1.1 101") == 0;
                buf_.erase(0, e + 4);
                return ok;
            }
        }
    }

    void send_text(const std::string& s) {
        std::string f;
        f.push_back(static_cast<char>(0x81));
        if (s.size() < 126) {
            f.push_back(static_cast<char>(0x80 | s.size()));
        } else {
            f.push_back(static_cast<char>(0x80 | 126));
            f.push_back(static_cast<char>(s.size() >> 8));
            f.push_back(static_cast<char>(s.size() & 0xFF));
        }
        const char mask[4] = {0x11, 0x22, 0x33, 0x44};
        f.append(mask, 4);
        for (size_t i = 0; i < s.size(); ++i) f.push_back(static_cast<char>(s[i] ^ mask[i % 4]));
        ::send(fd_, f.data(), f.size(), MSG_NOSIGNAL);
    }

    // 1 = frame, 0 = timeout, -1 = connection closed / error (buffered frames are delivered first).
    int read_frame(WsTestFrame& out, int timeout_ms) {
        for (;;) {
            if (buf_.size() >= 2) {
                size_t len = static_cast<uint8_t>(buf_[1]) & 0x7F, h = 2;
                bool need_more = false;
                if (len == 126) {
                    if (buf_.size() < 4) need_more = true;
                    else { len = (static_cast<uint8_t>(buf_[2]) << 8) | static_cast<uint8_t>(buf_[3]); h = 4; }
                } else if (len == 127) {
                    if (buf_.size() < 10) need_more = true;
                    else { len = 0; for (int i = 0; i < 8; ++i) len = (len << 8) | static_cast<uint8_t>(buf_[2 + i]); h = 10; }
                }
                if (!need_more && buf_.size() >= h + len) {
                    out.opcode = static_cast<uint8_t>(buf_[0]) & 0x0F;
                    out.payload = buf_.substr(h, len);
                    buf_.erase(0, h + len);
                    if (out.opcode == 0x09) {  // answer the server's idle ping like a browser does, then keep reading
                        send_pong();
                        continue;
                    }
                    return 1;
                }
            }
            if (closed_) return -1;
            if (!fill(timeout_ms)) return closed_ ? -1 : 0;
        }
    }

    void send_pong() {
        const char pong[6] = {static_cast<char>(0x8A), static_cast<char>(0x80), 1, 2, 3, 4};  // masked, empty
        ::send(fd_, pong, sizeof(pong), MSG_NOSIGNAL);
    }

    int fd() const { return fd_; }
    void close_fd() {
        if (fd_ >= 0) ::close(fd_);
        fd_ = -1;
    }

private:
    // Reads more bytes; false on timeout (closed_ stays false) or close/error (closed_ = true).
    bool fill(int timeout_ms) {
        struct pollfd p {fd_, POLLIN, 0};
        const int r = ::poll(&p, 1, timeout_ms);
        if (r <= 0) return false;
        char tmp[65536];
        const ssize_t n = ::recv(fd_, tmp, sizeof(tmp), 0);
        if (n <= 0) {
            closed_ = true;
            return false;
        }
        buf_.append(tmp, static_cast<size_t>(n));
        return true;
    }

    int fd_ = -1;
    bool closed_ = false;
    std::string buf_;
};
