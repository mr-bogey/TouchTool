#pragma once

#include <algorithm>
#include <cstddef>
#include <cstdint>
#include <cstdlib>
#include <arm_neon.h>
#include <asm/hwcap.h>
#include <sys/auxv.h>

namespace vision {

// RGBA 行起点不要求对齐，行跨度由上层控制，通道顺序固定为 RGB。
struct RowStats {
    uint64_t sum[3]{}, square[3]{}, dot[3]{}, sad[3]{}, ssd[3]{};
    uint64_t pixels = 0, candidates = 0;

    bool operator==(const RowStats &) const = default;
    void add(const RowStats &other) {
        pixels += other.pixels;
        candidates += other.candidates;
        for (int c = 0; c < 3; ++c) {
            sum[c] += other.sum[c];
            square[c] += other.square[c];
            dot[c] += other.dot[c];
            sad[c] += other.sad[c];
            ssd[c] += other.ssd[c];
        }
    }
};

// 仅在 CPU 声明了扩展时选择含 UDOT 的函数，基础构建不要求此指令集。
inline bool hasDotProduct() {
    static const bool available = (getauxval(AT_HWCAP) & HWCAP_ASIMDDP) != 0;
    return available;
}

// 模板 alpha > 127 才参与。每个通道都在容差内才计为候选。
inline RowStats plainStats(const uint8_t *a, const uint8_t *b, int width, uint8_t tolerance) {
    RowStats out;
    for (int i = 0; i < width; ++i) {
        int enabled = b[i * 4 + 3] > 127;
        int accepted = enabled;
        for (int c = 0; c < 3; ++c) {
            int x = a[i * 4 + c] * enabled, y = b[i * 4 + c] * enabled;
            int delta = std::abs(x - y);
            out.sum[c] += x;
            out.square[c] += x * x;
            out.dot[c] += x * y;
            out.sad[c] += delta;
            out.ssd[c] += delta * delta;
            accepted &= delta <= tolerance;
        }
        out.pixels += enabled;
        out.candidates += accepted;
    }
    return out;
}

// 16 个无符号字节乘积，两次扩宽后落入 4 个 32 位累加器。
inline uint32x4_t multiplyAdd(uint32x4_t acc, uint8x16_t a, uint8x16_t b) {
    auto low = vmull_u8(vget_low_u8(a), vget_low_u8(b));
    auto high = vmull_high_u8(a, b);
    return vpadalq_u16(vpadalq_u16(acc, low), high);
}

// 每次至多 4096 像素，单个 32 位通道上界 1024 × 255²，跨块以 64 位累加。
inline RowStats neonStats(const uint8_t *a, const uint8_t *b, int width, uint8_t tolerance) {
    constexpr bool useDot = false;
#include "vision-neon-core.inl"
}

__attribute__((target("dotprod"), noinline))
inline RowStats dotStats(const uint8_t *a, const uint8_t *b, int width, uint8_t tolerance) {
    constexpr bool useDot = true;
#include "vision-neon-core.inl"
}

using RowKernel = RowStats (*)(const uint8_t *, const uint8_t *, int, uint8_t);

inline RowKernel selectStats() {
    return hasDotProduct() ? dotStats : neonStats;
}

// 按通道最大差生成 0/255 候选掩码，首色查找忽略 alpha。
inline void colorRow(const uint8_t *row, uint8_t *dst, int width, uint8_t r, uint8_t g,
                     uint8_t b, uint8_t tolerance) {
    int i = 0;
    for (; i <= width - 16; i += 16) {
        auto pixels = vld4q_u8(row + 4 * i);
        auto dr = vabdq_u8(pixels.val[0], vdupq_n_u8(r));
        auto dg = vabdq_u8(pixels.val[1], vdupq_n_u8(g));
        auto db = vabdq_u8(pixels.val[2], vdupq_n_u8(b));
        vst1q_u8(dst + i, vcleq_u8(vmaxq_u8(vmaxq_u8(dr, dg), db), vdupq_n_u8(tolerance)));
    }
    for (; i < width; ++i) {
        const auto *p = row + 4 * i;
        dst[i] = std::abs(p[0] - r) <= tolerance && std::abs(p[1] - g) <= tolerance &&
                 std::abs(p[2] - b) <= tolerance ? 255 : 0;
    }
}
}
