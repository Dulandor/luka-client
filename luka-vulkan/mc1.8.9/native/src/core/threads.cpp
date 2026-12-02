#include "core/threads.h"

#ifdef _WIN32
#include <windows.h>
#elif defined(__APPLE__)
#include <pthread/qos.h>
#endif

namespace at {
    void lowerPriority(std::thread &thread) {
#ifdef _WIN32
        SetThreadPriority(reinterpret_cast<HANDLE>(thread.native_handle()), THREAD_PRIORITY_BELOW_NORMAL);
#else
        (void) thread;
#endif
    }

    void lowerCurrentThreadPriority() {
#ifdef __APPLE__
        pthread_set_qos_class_self_np(QOS_CLASS_UTILITY, 0);
#endif
    }
} // namespace at
