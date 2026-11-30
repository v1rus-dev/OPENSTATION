#include "web/conn.hpp"

#include <cerrno>
#include <poll.h>
#include <sys/socket.h>

namespace openstation {

namespace {

class PlainConn final : public IConn {
public:
    explicit PlainConn(int fd) : fd_(fd) {}

    ssize_t read(void* buf, size_t len, int timeout_ms) override {
        if (timeout_ms > 0) {
            const short re = poll(POLLIN, timeout_ms);
            if (re < 0) return -1;
            if (re == 0) return kConnTimeout;
        }
        for (;;) {
            const ssize_t n = ::recv(fd_, buf, len, MSG_DONTWAIT);
            if (n >= 0) return n;
            if (errno == EINTR) continue;
            if (errno == EAGAIN || errno == EWOULDBLOCK) return kConnTimeout;
            return -1;
        }
    }

    ssize_t write(const void* buf, size_t len, bool more) override {
        if (len == 0) return 0;
        for (;;) {
            const ssize_t n = ::send(fd_, buf, len, MSG_NOSIGNAL | MSG_DONTWAIT | (more ? MSG_MORE : 0));
            if (n >= 0) return n;
            if (errno == EINTR) continue;
            if (errno == EAGAIN || errno == EWOULDBLOCK) return 0;
            return -1;
        }
    }

    short poll(short events, int timeout_ms) override {
        struct pollfd p {fd_, events, 0};
        for (;;) {
            const int r = ::poll(&p, 1, timeout_ms);
            if (r < 0 && errno == EINTR) continue;
            if (r < 0) return -1;
            return r == 0 ? 0 : p.revents;
        }
    }

    void close() override { ::shutdown(fd_, SHUT_RDWR); }
    int fd() const override { return fd_; }

private:
    int fd_;
};

}  // namespace

std::unique_ptr<IConn> make_plain_conn(int fd) {
    return std::make_unique<PlainConn>(fd);
}

}  // namespace openstation
