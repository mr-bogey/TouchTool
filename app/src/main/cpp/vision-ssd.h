#pragma once

#include "vision-template.h"
#include "vision-neon.h"

namespace vision {

struct SsdResult {
    cv::Point point{-1, -1};
    bool stopped = false;
    uint64_t error = UINT64_MAX;
    uint64_t pixels = 0, rejected = 0, bounded = 0, windows = 0;
};

// 计算百分比阈值允许的最大整数误差，拆开除法避免先乘后溢出。
inline uint64_t ssdLimit(uint64_t samples, int percent) {
    uint64_t d = 255u * (100 - std::clamp(percent, 0, 100));
    return (samples / 10000) * d * d + (samples % 10000) * d * d / 10000;
}

inline uint32_t pixelError(const uchar *a, const uchar *b) {
    int x = a[0] - b[0], y = a[1] - b[1], z = a[2] - b[2];
    return x*x + y*y + z*z;
}

// 纯色模板使用列滚动和。每个源像素至多进入和离开一次，额外空间 O(宽度)。
inline SsdResult solidSearch(const cv::Mat &src, const cv::Mat &target, uint64_t limit) {
    SsdResult best;
    const uchar *color = target.ptr(0);
    std::vector<uint64_t> columns(src.cols);
    for (int y = 0; y < src.rows; ++y) {
        const auto *in = src.ptr(y);
        const auto *out = y < target.rows ? nullptr : src.ptr(y - target.rows);
        for (int x = 0; x < src.cols; ++x) {
            columns[x] += pixelError(in + 3*x, color);
            if (out) columns[x] -= pixelError(out + 3*x, color);
        }
        best.pixels += uint64_t(src.cols) * (out ? 2 : 1);
        if (y + 1 < target.rows) continue;
        uint64_t sum = 0;
        for (int x = 0; x < src.cols; ++x) {
            sum += columns[x];
            if (x >= target.cols) sum -= columns[x - target.cols];
            if (x + 1 < target.cols) continue;
            ++best.windows;
            if (sum <= limit && sum < best.error) {
                best.point = {x + 1 - target.cols, y + 1 - target.rows};
                best.error = sum;
                if (sum == 0) return best;
            } else ++best.rejected;
        }
    }
    return best;
}

// 按模板行切成有效段。密集不规则掩码用向量遮罩，稀疏图只访存有效段。
struct SsdBlock {
    int y, start, width;
    bool masked;
    uint32_t sums[3]{};
    uint64_t priority = 0;
};

inline std::vector<SsdBlock> ssdBlocks(const cv::Mat &target, const cv::Mat &mask, const Statistics &stats) {
    std::vector<SsdBlock> blocks;
    auto append = [&](int y, int left, int right, bool masked) {
        for (int x = left; x < right; x += 16) {
            SsdBlock block{y, x, std::min(16, right-x), masked};
            for (int i = x; i < x + block.width; ++i) {
                if (masked && !mask.ptr(y)[i]) continue;
                for (int c = 0; c < 3; ++c) {
                    int v = target.ptr(y)[i*3+c];
                    block.sums[c] += v;
                    block.priority += (v - 128) * (v - 128);
                }
            }
            blocks.push_back(block);
        }
    };
    if (!mask.empty() && stats.count * 3 >= target.total() && stats.spans.size() > size_t(target.rows)*2) {
        for (int y = 0; y < target.rows; ++y) append(y, 0, target.cols, true);
    } else {
        for (auto span : stats.spans) append(span.row, span.begin, span.end, false);
    }
    // 优先比较偏离中灰较多的段；顺序不影响误差和。
    std::sort(blocks.begin(), blocks.end(), [](auto &a, auto &b) { return a.priority > b.priority; });
    return blocks;
}

// 只在完整连续块使用均值下界，(Σd)² ≤ 16Σd²。等于上限时仍须比较。
inline uint32_t blockError(const uchar *src, const uchar *target, const uchar *mask,
                           const SsdBlock &block, uint64_t remaining, bool &bounded) {
    if (block.width < 16) {
        uint32_t sum = 0;
        for (int i = 0; i < block.width; ++i)
            if (!mask || mask[i]) sum += pixelError(src + 3*i, target + 3*i);
        return sum;
    }
    auto a = vld3q_u8(src);
    if (!mask && remaining < 16 * 3 * 255 * 255) {
        uint32_t lower = 0;
        for (int c = 0; c < 3; ++c) {
            int d = int(vaddlvq_u8(a.val[c])) - int(block.sums[c]);
            lower += d*d;
        }
        if (lower > 16*remaining) {
            bounded = true;
            return 0;
        }
    }
    auto b = vld3q_u8(target);
    auto valid = mask ? vcgtq_u8(vld1q_u8(mask), vdupq_n_u8(0)) : vdupq_n_u8(255);
    uint32x4_t sum{};
    for (int c = 0; c < 3; ++c) {
        auto d = vandq_u8(vabdq_u8(a.val[c], b.val[c]), valid);
        sum = multiplyAdd(sum, d, d);
    }
    return vaddvq_u32(sum);
}

// 只处理单个比例的最佳命中。按行优先打破同分，不覆盖先出现的最佳点。
inline SsdResult exactSsd(const cv::Mat &src, const cv::Mat &target, const cv::Mat &mask,
                          const Statistics &stats, int percent, uint64_t budget = UINT64_MAX,
                          const std::vector<SsdBlock> *prepared = nullptr,
                          uint64_t ceiling = UINT64_MAX) {
    SsdResult best;
    if (!stats.count || src.type() != CV_8UC3 || target.type() != CV_8UC3 ||
        target.rows > src.rows || target.cols > src.cols) return best;
    uint64_t limit = std::min(ceiling, ssdLimit(stats.count * 3, percent));
    bool solid = stats.count == target.total();
    for (int c = 0; solid && c < 3; ++c) {
        uint64_t v = target.ptr(0)[c];
        // Σ(x−v)² 为零当且仅当所有有效像素与首像素完全相同。
        solid = stats.squares[c] + v*v*stats.count == 2*v*stats.sum[c];
    }
    if (solid) return solidSearch(src, target, limit);
    std::vector<SsdBlock> local;
    if (!prepared) local = ssdBlocks(target, mask, stats);
    const auto &blocks = prepared ? *prepared : local;
    for (int y = 0; y <= src.rows - target.rows; ++y) {
        for (int x = 0; x <= src.cols - target.cols; ++x) {
            // 工作预算用尽后只能回退，禁止把未检查的窗口判为未命中。
            if (best.pixels >= budget) {
                best.stopped = true;
                return best;
            }
            ++best.windows;
            uint64_t error = 0;
            bool bounded = false;
            for (const auto &block : blocks) {
                auto a = src.ptr(y + block.y) + 3*(x + block.start);
                auto b = target.ptr(block.y) + 3*block.start;
                auto m = block.masked ? mask.ptr(block.y) + block.start : nullptr;
                best.pixels += block.width;
                error += blockError(a, b, m, block, limit - error, bounded);
                if (bounded || error > limit) break;
            }
            if (bounded) ++best.bounded;
            else if (error > limit) ++best.rejected;
            else {
                best.point = {x, y};
                best.error = error;
                if (!error || budget != UINT64_MAX) return best;
                // 后续同分不能夺走第一名；误差为整数，因此可以再减一。
                limit = error - 1;
            }
        }
    }
    return best;
}
}
