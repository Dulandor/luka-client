#pragma once

#include <thread>

namespace at {
    void lowerPriority(std::thread &thread);
    void lowerCurrentThreadPriority();
} // namespace at
