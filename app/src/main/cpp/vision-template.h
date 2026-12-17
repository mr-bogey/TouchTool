#pragma once

#include "native-lib.h"
#include <list>
#include <array>
#include <atomic>
#include <algorithm>
#include <memory>
#include <mutex>
#include <cstring>

namespace vision {

// 每项只缓存一次变换。父项失效后，仍在使用的派生图像由调用者持有。
enum class Transform { Original, Gray, Scale, Reduce, Edge, Statistics };

struct Span {
    int row, begin, end;
};

struct Statistics {
    std::vector<Span> spans;
    uint64_t count = 0;
    uint64_t sum[3]{}, squares[3]{};
    double mean[3]{}, variance[3]{};

    // 透明像素不参与各通道统计，区间左闭右开。
    void compute(const cv::Mat &image, const cv::Mat &mask) {
        int channels = image.channels();
        for (int y = 0; y < image.rows; ++y) {
            const auto *row = image.ptr<uchar>(y);
            const auto *valid = mask.empty() ? nullptr : mask.ptr<uchar>(y);
            int start = -1;
            for (int x = 0; x <= image.cols; ++x) {
                if (x == image.cols || (valid && !valid[x])) {
                    if (start >= 0) spans.push_back({y, start, x});
                    start = -1;
                    continue;
                }
                if (start < 0) start = x;
                ++count;
                for (int c = 0; c < channels; ++c) {
                    int v = row[x * channels + c];
                    sum[c] += v;
                    squares[c] += v * v;
                }
            }
        }
        if (count) for (int c = 0; c < channels; ++c) {
            mean[c] = double(sum[c]) / count;
            variance[c] = std::max(0., double(squares[c]) / count - mean[c] * mean[c]);
        }
    }
};

struct PreparedTemplate {
    uint64_t id = 0, parent = 0, epoch = 0;
    Transform op = Transform::Original;
    double factor = 0;
    uint64_t hint = 0;
    // 上次是否未命中只影响是否尝试平方差快速排除，不复用位置或识别结果。
    mutable std::atomic<bool> probeMiss{false};
    cv::Mat rgba, image, mask;
    Statistics stats;

    size_t bytes() const {
        return sizeof(*this) + rgba.total() * 4 + image.total() * image.elemSize()
               + mask.total() + stats.spans.capacity() * sizeof(Span);
    }

    // 抽样仅用于排除不同图片，碰撞时仍须逐字节核实。
    static uint64_t fingerprint(const cv::Mat &image) {
        uint64_t code = (uint64_t(image.rows) << 32) | uint32_t(image.cols);
        for (int y : {0, image.rows / 2, image.rows - 1}) {
            const auto *row = image.ptr(y);
            for (int x : {0, image.cols / 2, image.cols - 1}) {
                uint32_t pixel;
                std::memcpy(&pixel, row + x * 4, 4);
                code = (code ^ pixel) * 1099511628211ULL;
            }
        }
        return code;
    }

    // 原始 RGBA 精确比较。相同尺寸、相同首像素或散列相同都不能证明图片相同。
    bool equals(const cv::Mat &other) const {
        if (rgba.size() != other.size() || rgba.empty()) return false;
        size_t row = size_t(other.cols) * 4;
        if (other.isContinuous()) return std::memcmp(other.data, rgba.data, row * other.rows) == 0;
        for (int y = 0; y < other.rows; ++y)
            if (std::memcmp(other.ptr(y), rgba.ptr(y), row)) return false;
        return true;
    }
};

using Pattern = std::shared_ptr<const PreparedTemplate>;

class TemplateManager {
    static constexpr size_t budget = 32 * 1024 * 1024;
    std::list<Pattern> lru;
    std::mutex mutex;
    size_t used = 0;
    uint64_t next = 0, epoch = 0;

    std::array<uint64_t, 16> recentMiss{};
    size_t cursor = 0;

    // 空间不足时，仅让近期重复请求的原图挤出旧项，防止大批量单次模板冲刷缓存。
    bool admit(uint64_t hint, size_t bytes) {
        if (bytes > budget) return false;
        std::lock_guard<std::mutex> lock(mutex);
        if (used + bytes <= budget && lru.size() < 512) return true;
        bool frequent = std::find(recentMiss.begin(), recentMiss.end(), hint) != recentMiss.end();
        recentMiss[cursor++ % recentMiss.size()] = hint;
        return frequent;
    }

    // 查找和置顶在锁内完成，转换、缩放、边缘与统计在锁外执行。
    template<typename Test>
    Pattern lookup(Test matches, uint64_t &generation) {
        std::lock_guard<std::mutex> lock(mutex);
        generation = epoch;
        for (auto it = lru.begin(); it != lru.end(); ++it) {
            if (!matches(**it)) continue;
            lru.splice(lru.begin(), lru, it);
            return lru.front();
        }
        return {};
    }

    Pattern publish(std::shared_ptr<PreparedTemplate> item) {
        std::lock_guard<std::mutex> lock(mutex);
        size_t size = item->bytes();
        if (item->epoch != epoch || size > budget) return item;
        item->id = ++next;
        while (used + size > budget || lru.size() >= 512) {
            used -= lru.back()->bytes();
            lru.pop_back();
        }
        lru.push_front(item);
        used += size;
        return item;
    }

public:
    // 同图跨卡共享，原位修改自动失效，不保存 JNI 引用或锁外像素地址。
    Pattern read(JNIEnv *env, jobject bitmap) {
        LockedRgba lock(env, bitmap);
        const auto &rgba = lock.view();
        if (rgba.empty()) return {};
        uint64_t generation;
        auto hint = PreparedTemplate::fingerprint(rgba);
        auto found = lookup([&](const PreparedTemplate &entry) {
            return entry.op == Transform::Original && entry.hint == hint && entry.equals(rgba);
        }, generation);
        if (found) return found;
        auto item = std::make_shared<PreparedTemplate>();
        item->epoch = generation;
        item->hint = hint;
        item->image = rgba_to_bgr_with_mask(rgba, item->mask);
        if (item->image.empty()) return {};
        if (!admit(hint, item->bytes() + rgba.total() * 4)) return item;
        item->rgba = rgba.clone();
        return publish(item);
    }

    // 派生键使用精确比例、操作及唯一父版本，缩放先后顺序也参与区分。
    template<typename Build>
    Pattern derive(const Pattern &parent, Transform op, double factor, Build build) {
        uint64_t generation;
        if (parent && parent->id) {
            auto found = lookup([&](const PreparedTemplate &entry) {
                return entry.parent == parent->id && entry.op == op && entry.factor == factor;
            }, generation);
            if (found) return found;
        }
        auto item = std::make_shared<PreparedTemplate>();
        build(*item);
        if (!parent || !parent->id) return item;
        item->parent = parent->id;
        item->op = op;
        item->factor = factor;
        item->epoch = parent->epoch;
        return publish(item);
    }

    // 相关或平方差引擎首次请求时再扫描有效段，普通 OpenCV 匹配不承担此成本。
    Pattern statistics(const Pattern &base) {
        return derive(base, Transform::Statistics, 0, [&](PreparedTemplate &item) {
            item.stats.compute(base->image, base->mask);
        });
    }

    void clear() {
        std::lock_guard<std::mutex> lock(mutex);
        ++epoch;
        used = 0;
        recentMiss.fill(0);
        cursor = 0;
        lru.clear();
    }

#ifndef NDEBUG
    size_t bytes() {
        std::lock_guard<std::mutex> lock(mutex);
        return used;
    }
#endif
};
}
