#ifdef __APPLE__

#include "vulkan/mailbox_presenter.h"

#include "core/error.h"
#include "core/log.h"
#include "core/prof.h"
#include "render/renderer.h"
#include "vulkan/device.h"
#include "vulkan/frame.h"
#include "vulkan/memory.h"

#include <CoreGraphics/CoreGraphics.h>
#include <pthread.h>

#include <algorithm>
#include <cmath>
#include <cstdlib>

namespace at {
    namespace {
        double queryMainDisplayRefreshHz() {
            CGDirectDisplayID mainId = CGMainDisplayID();
            CGDisplayModeRef mode = CGDisplayCopyDisplayMode(mainId);
            if (!mode) return 60.0;
            double hz = CGDisplayModeGetRefreshRate(mode);
            CGDisplayModeRelease(mode);
            return (hz >= 24.0 && hz <= 600.0) ? hz : 60.0;
        }

        // FRAMES in-flight renders + 1 latestReadyRing + 1 presentInFlightRing + 2 spares = zero hazards.
        u32 ringImageCount() {
            return Renderer::FRAMES + 4;
        }
    } // namespace

    MailboxPresenter::MailboxPresenter(const Device &device, VkSurfaceKHR surface, MemoryAllocator &allocator)
        : device(device), allocator(allocator), swapchain(device, surface) {
        format = swapchain.format;
        layout = VK_IMAGE_LAYOUT_GENERAL;
        blitTarget = true;
        readSource = true;
        nominalHz = queryMainDisplayRefreshHz();

        if (device.presentQueue != device.queue && device.timelineSemaphore && vkWaitSemaphores) {
            VkSemaphoreTypeCreateInfo typeInfo{.sType = VK_STRUCTURE_TYPE_SEMAPHORE_TYPE_CREATE_INFO};
            typeInfo.semaphoreType = VK_SEMAPHORE_TYPE_TIMELINE;
            typeInfo.initialValue = 0;
            VkSemaphoreCreateInfo tlInfo{.sType = VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO};
            tlInfo.pNext = &typeInfo;
            if (vkCreateSemaphore(device.handle, &tlInfo, nullptr, &renderTimeline) == VK_SUCCESS) {
                useDedicatedQueue = true;
            }
        }

        VkCommandPoolCreateInfo poolInfo{.sType = VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO};
        poolInfo.flags = VK_COMMAND_POOL_CREATE_TRANSIENT_BIT | VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT;
        poolInfo.queueFamilyIndex = useDedicatedQueue ? device.presentQueueFamily : device.queueFamily;
        check(vkCreateCommandPool(device.handle, &poolInfo, nullptr, &presentPool), "vkCreateCommandPool");

        VkCommandBufferAllocateInfo cmdInfo{.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO};
        cmdInfo.commandPool = presentPool;
        cmdInfo.level = VK_COMMAND_BUFFER_LEVEL_PRIMARY;
        cmdInfo.commandBufferCount = 1;
        check(vkAllocateCommandBuffers(device.handle, &cmdInfo, &presentCmd), "vkAllocateCommandBuffers");

        VkFenceCreateInfo fenceInfo{.sType = VK_STRUCTURE_TYPE_FENCE_CREATE_INFO};
        fenceInfo.flags = VK_FENCE_CREATE_SIGNALED_BIT;
        check(vkCreateFence(device.handle, &fenceInfo, nullptr, &presentFence), "vkCreateFence");

        VkSemaphoreCreateInfo semInfo{.sType = VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO};
        check(vkCreateSemaphore(device.handle, &semInfo, nullptr, &swapAcquire), "vkCreateSemaphore");
    }

    MailboxPresenter::~MailboxPresenter() {
        stopPresentThread();
        if (presentFence) waitFence(device, presentFence, "the last mailbox present");
        destroyRing();
        if (renderTimeline) vkDestroySemaphore(device.handle, renderTimeline, nullptr);
        if (swapAcquire) vkDestroySemaphore(device.handle, swapAcquire, nullptr);
        if (presentFence) vkDestroyFence(device.handle, presentFence, nullptr);
        if (presentPool) vkDestroyCommandPool(device.handle, presentPool, nullptr);
    }

    void MailboxPresenter::waitIdle() {
        stopPresentThread();
        if (presentFence) waitFence(device, presentFence, "waiting for mailbox present");
    }

    void MailboxPresenter::startPresentThread() {
        stopPresentThread();
        {
            std::lock_guard<std::mutex> lock(ringMutex);
            stopRequested = false;
            threadRunning = true;
        }
        presentThread = std::thread([this] {
            pthread_setname_np("astatine-present");
            presentLoop();
        });
    }

    void MailboxPresenter::stopPresentThread() {
        {
            std::lock_guard<std::mutex> lock(ringMutex);
            if (!threadRunning) return;
            stopRequested = true;
        }
        presentCv.notify_all();
        if (presentThread.joinable()) presentThread.join();
        std::lock_guard<std::mutex> lock(ringMutex);
        threadRunning = false;
        presentInFlightRing = -1;
        latestReadyRing = -1;
    }

    void MailboxPresenter::destroyRing() {
        images.clear();
        views.clear();
        ring.clear();
        ringSerial.clear();
        presentInFlightRing = -1;
        latestReadyRing = -1;
        nextRing = 0;
    }

    bool MailboxPresenter::setVsync(bool enabled) {
        if (vsyncMode == enabled) return false;
        vsyncMode = enabled;
        return true; // tell SurfaceTarget to recreate presenter cleanly for new vsync mode
    }

    bool MailboxPresenter::create(u32 requestedWidth, u32 requestedHeight, bool vsync) {
        stopPresentThread();
        vsyncMode = vsync;
        if (presentFence) waitFence(device, presentFence, "recreating mailbox presenter");
        destroyRing();

        // With an independent presentQueue (separate MTLCommandQueue), always drive CAMetalLayer in true hardware
        // VSync (FIFO / displaySyncEnabled=YES): device.queue runs uncapped while presentQueue locks to scanout!
        // Without a separate presentQueue, never run FIFO on the render queue when vsync=off.
        const bool swapVsync = useDedicatedQueue ? true : vsyncMode;
        if (!swapchain.create(requestedWidth, requestedHeight, swapVsync)) return false;

        width = swapchain.width;
        height = swapchain.height;
        format = swapchain.format;
        blitTarget = true;
        readSource = true;
        nominalHz = queryMainDisplayRefreshHz();

        const u32 count = ringImageCount();
        ring.reserve(count);
        ringSerial.assign(count, 0);
        images.reserve(count);
        views.reserve(count);
        for (u32 i = 0; i < count; i++) {
            auto image = std::make_unique<GpuImage>(
                device, allocator, width, height, 1, format, VK_IMAGE_ASPECT_COLOR_BIT,
                VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT |
                VK_IMAGE_USAGE_TRANSFER_DST_BIT | VK_IMAGE_USAGE_SAMPLED_BIT,
                useDedicatedQueue);
            images.push_back(image->handle);
            views.push_back(image->view);
            ring.push_back(std::move(image));
        }
        transitionRingToGeneral();
        nextRing = 0;
        presentInFlightRing = -1;
        latestReadyRing = -1;
        latestReadySerial = submittedSerial;
        presentedSerial = submittedSerial;
        swapchainOutOfDate.store(false, std::memory_order_release);
        profWindowStart = 0;
        profLastDone = 0;
        profCopyMaxNs = 0;
        profCopySumNs = 0;
        profWaitMaxNs = 0;
        profWaitSumNs = 0;
        profTimeouts = 0;
        profIntervals.clear();

        if (!vsyncMode && useDedicatedQueue) {
            startPresentThread();
        }
        log::info("macOS Mailbox presenter: %ux%u (ring=%u, display=%.1f Hz, mode=%s, presentQ=%u)",
                  width, height, count, nominalHz,
                  vsyncMode ? "fifo-sync" : (useDedicatedQueue ? "async-hw-vsync-mailbox" : "immediate-fallback"),
                  useDedicatedQueue ? device.presentQueueFamily : device.queueFamily);
        return true;
    }

    void MailboxPresenter::transitionRingToGeneral() {
        if (ring.empty()) return;
        waitFence(device, presentFence, "initializing mailbox ring");
        check(vkResetFences(device.handle, 1, &presentFence), "vkResetFences");
        check(vkResetCommandPool(device.handle, presentPool, 0), "vkResetCommandPool");

        VkCommandBufferBeginInfo beginInfo{.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};
        beginInfo.flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
        check(vkBeginCommandBuffer(presentCmd, &beginInfo), "vkBeginCommandBuffer");

        std::vector<VkImageMemoryBarrier> barriers(ring.size());
        for (std::size_t i = 0; i < ring.size(); i++) {
            auto &b = barriers[i];
            b.sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER;
            b.srcAccessMask = 0;
            b.dstAccessMask = VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT | VK_ACCESS_TRANSFER_WRITE_BIT;
            b.oldLayout = VK_IMAGE_LAYOUT_UNDEFINED;
            b.newLayout = VK_IMAGE_LAYOUT_GENERAL;
            b.srcQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
            b.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
            b.image = ring[i]->handle;
            b.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
        }
        vkCmdPipelineBarrier(presentCmd, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT,
                             VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT | VK_PIPELINE_STAGE_TRANSFER_BIT,
                             0, 0, nullptr, 0, nullptr, static_cast<u32>(barriers.size()), barriers.data());
        check(vkEndCommandBuffer(presentCmd), "vkEndCommandBuffer");

        VkSubmitInfo submitInfo{.sType = VK_STRUCTURE_TYPE_SUBMIT_INFO};
        submitInfo.commandBufferCount = 1;
        submitInfo.pCommandBuffers = &presentCmd;
        VkQueue q = useDedicatedQueue ? device.presentQueue : device.queue;
        if (!useDedicatedQueue) {
            std::lock_guard<std::mutex> queueLock(device.queueMutex);
            check(vkQueueSubmit(q, 1, &submitInfo, presentFence), "vkQueueSubmit");
        } else {
            check(vkQueueSubmit(q, 1, &submitInfo, presentFence), "vkQueueSubmit");
        }
        waitFence(device, presentFence, "initializing mailbox ring");
    }

    int MailboxPresenter::acquire(VkSemaphore) {
        if (ring.empty()) return -1;
        const u32 count = static_cast<u32>(ring.size());
        std::lock_guard<std::mutex> lock(ringMutex);
        for (u32 step = 0; step < count; step++) {
            u32 candidate = (nextRing + step) % count;
            int c = static_cast<int>(candidate);
            if (c == presentInFlightRing || c == latestReadyRing) continue;
            nextRing = (candidate + 1) % count;
            return c;
        }
        u32 idx = nextRing;
        nextRing = (nextRing + 1) % count;
        return static_cast<int>(idx);
    }

    void MailboxPresenter::sync(SubmitSync &sync, VkCommandBuffer, u32 ringIndex, bool, bool presenting) {
        if (!presenting || !useDedicatedQueue || !renderTimeline || ringIndex >= ringSerial.size()) return;
        const u64 serial = ++submittedSerial;
        ringSerial[ringIndex] = serial;
        sync.timeline = true;
        sync.signal(renderTimeline, serial);
    }

    bool MailboxPresenter::waitRenderSerial(u64 targetSerial) {
        if (!useDedicatedQueue || !renderTimeline || targetSerial == 0) return true;
        VkSemaphoreWaitInfo waitInfo{.sType = VK_STRUCTURE_TYPE_SEMAPHORE_WAIT_INFO};
        waitInfo.semaphoreCount = 1;
        waitInfo.pSemaphores = &renderTimeline;
        waitInfo.pValues = &targetSerial;
        for (int tries = 0; tries < 20; tries++) {
            VkResult res = vkWaitSemaphores(device.handle, &waitInfo, 100'000'000ull);
            if (res == VK_SUCCESS) return true;
            if (res != VK_TIMEOUT) {
                log::warn("MailboxPresenter: vkWaitSemaphores failed (%d)", static_cast<int>(res));
                return false;
            }
            std::lock_guard<std::mutex> lock(ringMutex);
            if (stopRequested) return false;
        }
        return false;
    }

    bool MailboxPresenter::present(u32 ringIndex) {
        if (ringIndex >= ring.size()) return true;
        if (vsyncMode || !useDedicatedQueue) {
            if (useDedicatedQueue && !waitRenderSerial(ringSerial[ringIndex])) return true;
            int swapIdx = swapchain.acquire(swapAcquire);
            if (swapIdx < 0) return false;
            waitFence(device, presentFence, "previous mailbox present");
            return copyAndPresent(ringIndex, swapIdx);
        }

        if (swapchainOutOfDate.load(std::memory_order_acquire)) {
            return false;
        }

        // Non-blocking MAILBOX publish (<100 ns): overwrites any older unpresented frame with the newest one.
        const u64 serial = ringSerial[ringIndex];
        {
            std::lock_guard<std::mutex> lock(ringMutex);
            latestReadyRing = static_cast<int>(ringIndex);
            latestReadySerial = serial;
        }
        presentCv.notify_one();
        return true;
    }

    void MailboxPresenter::presentLoop() {
        while (true) {
            {
                std::unique_lock<std::mutex> lock(ringMutex);
                presentCv.wait(lock, [this] {
                    return stopRequested || (latestReadySerial > presentedSerial && latestReadyRing >= 0);
                });
                if (stopRequested) return;
            }

            // Wait for the exact hardware WindowServer VSync drawable slot OFF the render thread and OFF device.queue.
            int swapIdx = swapchain.acquireTimed(swapAcquire, 50'000'000ull);
            if (swapIdx == -2) {
                if (prof::enabled) profTimeouts++;
                continue;
            }
            if (swapIdx < 0) {
                swapchainOutOfDate.store(true, std::memory_order_release);
                std::unique_lock<std::mutex> lock(ringMutex);
                presentCv.wait(lock, [this] { return stopRequested; });
                return;
            }

            // Ensure the previous copy on presentQueue finished before reusing presentCmd and releasing its ring slot.
            waitFence(device, presentFence, "async mailbox present");

            // Grab the VERY FRESHEST rendered frame available right at this VSync instant!
            int ringIdx = -1;
            u64 targetSerial = 0;
            {
                std::lock_guard<std::mutex> lock(ringMutex);
                if (stopRequested) return;
                ringIdx = latestReadyRing;
                targetSerial = latestReadySerial;
                presentedSerial = targetSerial;
                presentInFlightRing = ringIdx;
            }
            if (ringIdx < 0 || static_cast<std::size_t>(ringIdx) >= ring.size()) continue;

            // Wait for device.queue (MTLCommandQueue #0) to finish rendering ring[ringIdx] (off render thread).
            const u64 tw0 = prof::enabled ? prof::now() : 0;
            if (!waitRenderSerial(targetSerial)) {
                std::lock_guard<std::mutex> lock(ringMutex);
                presentInFlightRing = -1;
                if (stopRequested) return;
                continue;
            }
            const u64 t0 = prof::enabled ? prof::now() : 0;

            bool ok = copyAndPresent(static_cast<u32>(ringIdx), swapIdx);
            if (!ok) {
                swapchainOutOfDate.store(true, std::memory_order_release);
                std::unique_lock<std::mutex> lock(ringMutex);
                presentInFlightRing = -1;
                presentCv.wait(lock, [this] { return stopRequested; });
                return;
            }

            if (prof::enabled) {
                const u64 t1 = prof::now();
                const u64 waitDt = t0 - tw0;
                const u64 copyDt = t1 - t0;
                profWaitSumNs += waitDt;
                if (waitDt > profWaitMaxNs) profWaitMaxNs = waitDt;
                profCopySumNs += copyDt;
                if (copyDt > profCopyMaxNs) profCopyMaxNs = copyDt;
                if (profWindowStart == 0) profWindowStart = t1;
                if (profLastDone != 0) profIntervals.push_back(t1 - profLastDone);
                profLastDone = t1;
                if (t1 - profWindowStart >= 2'000'000'000ull && !profIntervals.empty()) {
                    std::sort(profIntervals.begin(), profIntervals.end());
                    std::size_t sz = profIntervals.size();
                    double spanSec = static_cast<double>(t1 - profWindowStart) / 1e9;
                    double hz = static_cast<double>(sz) / std::max(0.001, spanSec);
                    u64 p50 = profIntervals[sz / 2];
                    u64 p95 = profIntervals[std::min(sz - 1, static_cast<std::size_t>((sz - 1) * 0.95))];
                    u64 p99 = profIntervals[std::min(sz - 1, static_cast<std::size_t>((sz - 1) * 0.99))];
                    u64 pMin = profIntervals.front();
                    u64 pMax = profIntervals.back();
                    log::info("[display] presentHz=%.1f (nom=%.1f) interval(ms): min=%.2f p50=%.2f p95=%.2f p99=%.2f max=%.2f | tlWait(ms): avg=%.3f max=%.3f | copyPresent(ms): avg=%.3f max=%.3f | timeouts=%llu",
                              hz, nominalHz, pMin / 1e6, p50 / 1e6, p95 / 1e6, p99 / 1e6, pMax / 1e6,
                              (static_cast<double>(profWaitSumNs) / static_cast<double>(sz)) / 1e6,
                              profWaitMaxNs / 1e6,
                              (static_cast<double>(profCopySumNs) / static_cast<double>(sz)) / 1e6,
                              profCopyMaxNs / 1e6,
                              static_cast<unsigned long long>(profTimeouts));
                    profIntervals.clear();
                    profWaitSumNs = 0;
                    profWaitMaxNs = 0;
                    profCopySumNs = 0;
                    profCopyMaxNs = 0;
                    profTimeouts = 0;
                    profWindowStart = t1;
                }
            }
        }
    }

    bool MailboxPresenter::copyAndPresent(u32 ringIndex, int swapIdx) {
        check(vkResetFences(device.handle, 1, &presentFence), "vkResetFences");
        check(vkResetCommandPool(device.handle, presentPool, 0), "vkResetCommandPool");

        VkCommandBufferBeginInfo beginInfo{.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};
        beginInfo.flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
        check(vkBeginCommandBuffer(presentCmd, &beginInfo), "vkBeginCommandBuffer");

        VkImage srcImage = ring[ringIndex]->handle;
        VkImage dstImage = swapchain.images[static_cast<std::size_t>(swapIdx)];

        VkImageMemoryBarrier pre{};
        pre.sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER;
        pre.srcAccessMask = 0;
        pre.dstAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT;
        pre.oldLayout = VK_IMAGE_LAYOUT_UNDEFINED;
        pre.newLayout = VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL;
        pre.srcQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
        pre.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
        pre.image = dstImage;
        pre.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};

        vkCmdPipelineBarrier(presentCmd,
                             VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT,
                             VK_PIPELINE_STAGE_TRANSFER_BIT,
                             0, 0, nullptr, 0, nullptr, 1, &pre);

        VkImageCopy copy{};
        copy.srcSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
        copy.dstSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
        copy.extent = {width, height, 1};
        vkCmdCopyImage(presentCmd, srcImage, VK_IMAGE_LAYOUT_GENERAL,
                       dstImage, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &copy);

        VkImageMemoryBarrier post{};
        post.sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER;
        post.srcAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT;
        post.dstAccessMask = 0;
        post.oldLayout = VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL;
        post.newLayout = VK_IMAGE_LAYOUT_PRESENT_SRC_KHR;
        post.srcQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
        post.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
        post.image = dstImage;
        post.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};

        vkCmdPipelineBarrier(presentCmd,
                             VK_PIPELINE_STAGE_TRANSFER_BIT,
                             VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT,
                             0, 0, nullptr, 0, nullptr, 1, &post);

        check(vkEndCommandBuffer(presentCmd), "vkEndCommandBuffer");

        VkPipelineStageFlags waitStage = VK_PIPELINE_STAGE_TRANSFER_BIT;
        VkSemaphore signalSem = swapchain.presentSemaphore(static_cast<u32>(swapIdx));
        VkSubmitInfo submitInfo{.sType = VK_STRUCTURE_TYPE_SUBMIT_INFO};
        submitInfo.waitSemaphoreCount = 1;
        submitInfo.pWaitSemaphores = &swapAcquire;
        submitInfo.pWaitDstStageMask = &waitStage;
        submitInfo.commandBufferCount = 1;
        submitInfo.pCommandBuffers = &presentCmd;
        submitInfo.signalSemaphoreCount = 1;
        submitInfo.pSignalSemaphores = &signalSem;

        VkQueue targetQueue = useDedicatedQueue ? device.presentQueue : device.queue;
        if (!useDedicatedQueue) {
            std::lock_guard<std::mutex> queueLock(device.queueMutex);
            check(vkQueueSubmit(targetQueue, 1, &submitInfo, presentFence), "vkQueueSubmit");
            return swapchain.presentOnQueue(static_cast<u32>(swapIdx), targetQueue);
        }
        check(vkQueueSubmit(targetQueue, 1, &submitInfo, presentFence), "vkQueueSubmit");
        return swapchain.presentOnQueue(static_cast<u32>(swapIdx), targetQueue);
    }
} // namespace at

#endif
