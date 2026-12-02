#pragma once

#ifdef __APPLE__

#include "core/common.h"
#include "core/vk.h"
#include "vulkan/presenter.h"
#include "vulkan/swapchain.h"

#include <atomic>
#include <condition_variable>
#include <memory>
#include <mutex>
#include <thread>
#include <vector>

namespace at {
    class Device;
    class GpuImage;
    class MemoryAllocator;

    /**
     * macOS true hardware-VSync MAILBOX presenter:
     * - Render thread draws straight into an offscreen image ring (FRAMES + 4 images) on device.queue
     *   (MTLCommandQueue #0) at unlimited FPS without ever blocking on CAMetalLayer / VSync.
     * - A dedicated presenter thread drives the underlying swapchain in VK_PRESENT_MODE_FIFO_KHR
     *   (CAMetalLayer.displaySyncEnabled = YES) on device.presentQueue (independent MTLCommandQueue #1),
     *   hardware-locked to macOS WindowServer's exact VSync scanout cadence.
     * - Cross-queue synchronization uses a Vulkan 1.2 timeline semaphore waited on the presenter thread
     *   (zero render-thread stalls, zero device.queue contention).
     * - When vsync is enabled in game settings, presents synchronously through FIFO.
     */
    class MailboxPresenter final : public Presenter {
    public:
        MailboxPresenter(const Device &device, VkSurfaceKHR surface, MemoryAllocator &allocator);

        ~MailboxPresenter() override;

        bool create(u32 requestedWidth, u32 requestedHeight, bool vsync) override;

        int acquire(VkSemaphore available) override;

        void sync(SubmitSync &sync, VkCommandBuffer commands, u32 index, bool first, bool presenting) override;

        bool present(u32 index) override;

        bool setVsync(bool enabled) override;

        void waitIdle() override;

    private:
        void startPresentThread();

        void stopPresentThread();

        void presentLoop();

        void destroyRing();

        void transitionRingToGeneral();

        bool waitRenderSerial(u64 targetSerial);

        bool copyAndPresent(u32 ringIndex, int swapIdx);

        const Device &device;
        MemoryAllocator &allocator;
        Swapchain swapchain;

        std::vector<std::unique_ptr<GpuImage>> ring;
        std::vector<u64> ringSerial;
        u32 nextRing = 0;
        bool vsyncMode = false;
        bool useDedicatedQueue = false;
        double nominalHz = 60.0;

        VkCommandPool presentPool = VK_NULL_HANDLE;
        VkCommandBuffer presentCmd = VK_NULL_HANDLE;
        VkFence presentFence = VK_NULL_HANDLE;
        VkSemaphore swapAcquire = VK_NULL_HANDLE;
        VkSemaphore renderTimeline = VK_NULL_HANDLE;
        u64 submittedSerial = 0;

        // Shared handoff between render thread and async hardware-VSync presenter thread
        std::mutex ringMutex;
        std::condition_variable presentCv;
        std::thread presentThread;
        bool threadRunning = false;
        bool stopRequested = false;
        int latestReadyRing = -1;
        int presentInFlightRing = -1;
        u64 latestReadySerial = 0;
        u64 presentedSerial = 0;
        std::atomic<bool> swapchainOutOfDate{false};

        // Opt-in display cadence telemetry (active only when ASTATINE_PROFILE=1)
        u64 profWindowStart = 0;
        u64 profLastDone = 0;
        u64 profCopyMaxNs = 0;
        u64 profCopySumNs = 0;
        u64 profWaitMaxNs = 0;
        u64 profWaitSumNs = 0;
        u64 profTimeouts = 0;
        std::vector<u64> profIntervals;
    };
} // namespace at

#endif
