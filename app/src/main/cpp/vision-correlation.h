#pragma once

#include "vision-neon.h"
#include "vision-template.h"

namespace vision {

// BGR 窗口的非中心矩，平方和与点积在通道间相加，和保留每个通道。
struct WindowMoments {
    uint64_t sum[3]{}, squares = 0, dot = 0;
};

inline WindowMoments targetMoments(const Statistics &stats) {
    WindowMoments result;
    for (int c = 0; c < 3; ++c) {
        result.sum[c] = stats.sum[c];
        result.squares += stats.squares[c];
    }
    return result;
}

// 乘以像素数后再中心化，整数域内消掉均值，避免接近纯色时两个大浮点数相减。
inline __int128 centered(const WindowMoments &a, const WindowMoments &b, uint64_t product, uint64_t n) {
    __int128 value = (__int128)n * product;
    for (int c = 0; c < 3; ++c) value -= (__int128)a.sum[c] * b.sum[c];
    return value;
}

struct Correlation {
    double value = 0;
    bool valid = false;
};

// 退化窗口显式标为无效，交由调度层选择平方差或参考路径。
inline Correlation score(const WindowMoments &src, const WindowMoments &target, uint64_t n) {
    auto x = centered(src, src, src.squares, n);
    auto y = centered(target, target, target.squares, n);
    if (x <= 0 || y <= 0) return {};
    auto cross = centered(src, target, src.dot, n);
    double value = double(cross) / std::sqrt(double(x)*double(y));
    if (!std::isfinite(value)) return {};
    return {std::clamp(value, -1., 1.), true};
}

// 按真实行跨度读取 BGR，每次累加至多 4096 像素。三通道平方和不超过 3×4096×255²。
template<bool DotOnly = false>
inline WindowMoments window(const cv::Mat &src, const cv::Mat &target, int left, int top) {
    WindowMoments result;
    for (int y = 0; y < target.rows; ++y) {
        auto a = src.ptr(y + top) + 3 * left;
        auto b = target.ptr(y);
        int x = 0;
        while (x + 16 <= target.cols) {
            uint32x4_t sum[3]{}, squares{}, dot{};
            int end = x + (std::min(4096, target.cols - x) & ~15);
            for (; x < end; x += 16) {
                auto p = vld3q_u8(a + x*3), q = vld3q_u8(b + x*3);
                for (int c = 0; c < 3; ++c) {
                    auto v = p.val[c];
                    if constexpr (!DotOnly) {
                        sum[c] = vpadalq_u16(sum[c], vpaddlq_u8(v));
                        squares = multiplyAdd(squares, v, v);
                    }
                    dot = multiplyAdd(dot, v, q.val[c]);
                }
            }
            if constexpr (!DotOnly) {
                for (int c = 0; c < 3; ++c) result.sum[c] += vaddlvq_u32(sum[c]);
                result.squares += vaddlvq_u32(squares);
            }
            result.dot += vaddlvq_u32(dot);
        }
        for (; x < target.cols; ++x) for (int c = 0; c < 3; ++c) {
            unsigned v = a[3*x+c];
            if constexpr (!DotOnly) {
                result.sum[c] += v;
                result.squares += v*v;
            }
            result.dot += v * b[3*x+c];
        }
    }
    return result;
}
}
