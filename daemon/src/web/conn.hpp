#pragma once

#include <cstddef>
#include <memory>
#include <sys/types.h>

namespace openstation {

constexpr ssize_t kConnTimeout = -2;  // read(): nothing arrived within the timeout / would block

// Byte-stream seam between the connection thread and the transport (spec §3). PlainConn is a socket fd; the TLS
// implementation (M2a) plugs in here. Every method is called only from the thread that owns the connection.
class IConn {
public:
    virtual ~IConn() = default;
    // >0 bytes read; 0 peer closed; kConnTimeout nothing within `timeout_ms` (0 = just poll); -1 error.
    virtual ssize_t read(void* buf, size_t len, int timeout_ms) = 0;
    // Non-blocking. >0 bytes written (may be < len); 0 would block; -1 error. `more` hints that another write follows.
    virtual ssize_t write(const void* buf, size_t len, bool more = false) = 0;
    // Waits for `events` (POLLIN/POLLOUT); returns the revents (0 = timeout), -1 on error.
    virtual short poll(short events, int timeout_ms) = 0;
    // Shuts the transport down in both directions; the owner of the fd closes it.
    virtual void close() = 0;
    // Pollable descriptor for multiplexing with other fds (the writer's eventfd).
    virtual int fd() const = 0;
};

// Plain TCP over an fd the caller owns (it is not closed by PlainConn).
std::unique_ptr<IConn> make_plain_conn(int fd);

}  // namespace openstation
