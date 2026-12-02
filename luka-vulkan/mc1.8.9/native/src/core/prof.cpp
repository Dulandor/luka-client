#include "core/prof.h"

#include "core/log.h"

#include <algorithm>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <string>
#include <vector>

namespace at::prof {
    static bool readEnabled() {
        const char *value = std::getenv("ASTATINE_PROFILE");
        return value && std::strcmp(value, "1") == 0;
    }

    bool enabled = readEnabled();
    std::uint64_t total[COUNT];
    std::uint64_t calls[COUNT];
    std::uint64_t frameBucket[COUNT];

    static const char *nativeName(int code) {
        static const char *names[] = {"DRAW", "DRAW_MESH", "TEXTURE_ALLOCATE", "TEXTURE_UPLOAD", "TEXTURE_DETACH",
                                      "COPY_FROM_TARGET", "FRAMEBUFFER_RELEASE", "FRAMEBUFFER_BLIT", "PRESENT",
                                      "SET_VSYNC", "TERRAIN_SETUP", "TERRAIN_MARK_DIRTY", "TERRAIN_ABORT",
                                      "TERRAIN_UPLOAD", "TERRAIN_SORT", "TERRAIN_DRAW", "BEGIN_CAPTURE",
                                      "END_CAPTURE"};
        int index = code - 100;
        return index >= 0 && index < static_cast<int>(sizeof(names) / sizeof(names[0])) ? names[index] : "?";
    }

    static std::uint64_t frames;
    static std::uint64_t windowStart;
    static std::uint64_t lastFrameTime;
    struct FrameSample {
        std::uint64_t dt;
        std::uint64_t idle, exec, fence, acq, sub, pres, texUp, terUp, draw;
    };
    static std::vector<FrameSample> samples;

    void frame() {
        if (!enabled) return;
        std::uint64_t t = now();
        if (windowStart == 0) windowStart = t;
        if (lastFrameTime != 0) {
            std::uint64_t dt = t - lastFrameTime;
            samples.push_back(FrameSample{
                dt, frameBucket[IDLE], frameBucket[EXECUTE], frameBucket[FENCE_WAIT],
                frameBucket[ACQUIRE], frameBucket[SUBMIT], frameBucket[QUEUE_PRESENT],
                frameBucket[NATIVE + 3], frameBucket[NATIVE + 13], frameBucket[NATIVE + 0]
            });
        }
        std::memset(frameBucket, 0, sizeof(frameBucket));
        lastFrameTime = t;
        frames++;
        if (t - windowStart < 2'000'000'000ull) return;
        double span = static_cast<double>(t - windowStart) / 1e6;
        double n = static_cast<double>(frames);
        double low1 = 0.0, low01 = 0.0, maxMs = 0.0;
        std::string topSpikes;
        if (!samples.empty()) {
            std::sort(samples.begin(), samples.end(), [](const FrameSample &a, const FrameSample &b) {
                return a.dt < b.dt;
            });
            std::size_t sz = samples.size();
            std::uint64_t p99 = samples[std::min(sz - 1, static_cast<std::size_t>((sz - 1) * 0.99))].dt;
            std::uint64_t p999 = samples[std::min(sz - 1, static_cast<std::size_t>((sz - 1) * 0.999))].dt;
            low1 = p99 > 0 ? 1e9 / static_cast<double>(p99) : 0.0;
            low01 = p999 > 0 ? 1e9 / static_cast<double>(p999) : 0.0;
            maxMs = samples.back().dt / 1e6;
            char sp[160];
            std::size_t show = std::min<std::size_t>(5, sz);
            for (std::size_t i = 0; i < show; i++) {
                const auto &s = samples[sz - 1 - i];
                std::snprintf(sp, sizeof(sp), " [%.2fms:id=%.2f,ex=%.2f,fn=%.2f,sb=%.2f,ac=%.2f,pr=%.2f,tx=%.2f,tr=%.2f]",
                              s.dt / 1e6, s.idle / 1e6, s.exec / 1e6, s.fence / 1e6,
                              s.sub / 1e6, s.acq / 1e6, s.pres / 1e6, s.texUp / 1e6, s.terUp / 1e6);
                topSpikes += sp;
            }
        }
        std::string line;
        char part[256];
        std::snprintf(part, sizeof(part),
                      "frames=%llu fps=%.0f 1%%=%.0f 0.1%%=%.0f max=%.2fms top5:%s | us/frame:",
                      static_cast<unsigned long long>(frames), n * 1000.0 / span, low1, low01, maxMs, topSpikes.c_str());
        line += part;
        auto add = [&](const char *name, int bucket) {
            if (calls[bucket] == 0) return;
            std::snprintf(part, sizeof(part), " %s=%.1f(x%.1f)", name, static_cast<double>(total[bucket]) / 1e3 / n,
                          static_cast<double>(calls[bucket]) / n);
            line += part;
        };
        add("idle", IDLE);
        add("execute", EXECUTE);
        add("submit", SUBMIT);
        add("queuePresent", QUEUE_PRESENT);
        add("fenceWait", FENCE_WAIT);
        add("acquire", ACQUIRE);
        add("gpu", GPU);
        add("gpuGap", GPU_GAP);
        add("submitToDone", SUBMIT_TO_DONE);
        add("gpu.other", ZONE + ZONE_OTHER);
        add("gpu.terrain", ZONE + ZONE_TERRAIN);
        add("gpu.cutout", ZONE + ZONE_TERRAIN_CUTOUT);
        add("gpu.translucent", ZONE + ZONE_TERRAIN_TRANSLUCENT);
        add("gpu.meshes", ZONE + ZONE_MESHES);
        add("gpu.immediate", ZONE + ZONE_IMMEDIATE);
        add("gpu.copies", ZONE + ZONE_COPIES);
        add("gpu.present", ZONE + ZONE_PRESENT);
        for (int code = 100; code < 100 + (ZONE - NATIVE); code++) add(nativeName(code), NATIVE + code - 100);
        static const char *parts[PART_KINDS] = {"setup.recenter", "setup.cull", "setup.visible", "publish.copy", "publish.schedule",
                                                "draw.prepare", "draw.walk", "draw.order", "draw.emit", "draw.bind", "draw.alloc",
                                                "draw.record", "n.list", "n.visible", "n.ordered", "n.drawn", "n.ranges", "n.verts"};
        for (int index = 0; index < PART_KINDS; index++) add(parts[index], PART + index);
        log::info("[prof] %s", line.c_str());
        std::memset(total, 0, sizeof(total));
        std::memset(calls, 0, sizeof(calls));
        samples.clear();
        frames = 0;
        windowStart = t;
    }
}
