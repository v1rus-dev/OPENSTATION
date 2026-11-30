#include "core/thread_priority.hpp"

#include <cerrno>
#include <cstring>

#include <sys/resource.h>
#include <sys/syscall.h>
#include <unistd.h>
#ifdef __linux__
#include <sys/prctl.h>
#endif

#include "utils/logger.hpp"

namespace openstation::core {

int apply_thread_role(ThreadRole role) {
    const ThreadRoleSpec spec = thread_role_spec(role);
#ifdef __linux__
    prctl(PR_SET_NAME, spec.name, 0, 0, 0);
#endif
    // Linux nice is per thread: PRIO_PROCESS with a tid affects that thread only.
    const pid_t tid = static_cast<pid_t>(::syscall(SYS_gettid));
    if (::setpriority(PRIO_PROCESS, static_cast<id_t>(tid), spec.nice) != 0) {
        const int err = errno;
        LOGW("Thread", "%s: setpriority(%d) failed: %s", spec.name, spec.nice, strerror(err));
        return err;
    }
    return 0;
}

}  // namespace openstation::core
