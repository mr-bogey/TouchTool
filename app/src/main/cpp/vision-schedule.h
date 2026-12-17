#pragma once

#include "vision-ssd.h"
#include <condition_variable>
#include <functional>
#include <thread>

namespace vision {

// 单个前台调用占用辅助线程，其他并发任务直接用自己的调用线程，不排队或嵌套派发。
class SsdWorkers {
    std::mutex mutex;
    std::condition_variable ready, finished;
    std::array<std::thread, 3> workers;
    const std::function<void(bool)> *job = nullptr;
    int permits = 0, pending = 0;
    bool closing = false;

    // 领取一次任务即可循环取条带。最后一个辅助线程退出后释放调用方栈帧。
    void loop() {
        std::unique_lock lock(mutex);
        while (true) {
            ready.wait(lock, [&]{ return closing || permits > 0; });
            if (closing) return;
            --permits;
            auto task = job;
            lock.unlock();
            (*task)(false);
            lock.lock();
            if (--pending == 0) finished.notify_one();
        }
    }

public:
    SsdWorkers() {
        for (auto &thread : workers) {
            try { thread = std::thread([this]{ loop(); }); }
            catch (const std::system_error &) { break; }
        }
    }

    ~SsdWorkers() {
        {
            std::lock_guard lock(mutex);
            closing = true;
        }
        ready.notify_all();
        for (auto &thread : workers) if (thread.joinable()) thread.join();
    }

    // 只在有空闲工作线程时并行，任务必须在所有退出路径上等待辅助线程。
    void run(int threads, const std::function<void(bool)> &task) {
        std::unique_lock lock(mutex);
        if (job || !workers[0].joinable()) {
            lock.unlock();
            task(true);
            return;
        }
        job = &task;
        permits = pending = threads-1;
        ready.notify_all();
        lock.unlock();
        task(true);
        lock.lock();
        finished.wait(lock, [&]{ return pending == 0; });
        job = nullptr;
    }
};

// 以候选起点划分行，条带末尾附带模板高度减一行。边界窗口恰好计算一次。
inline SsdResult scheduledSsd(const cv::Mat &src, const cv::Mat &target, const cv::Mat &mask,
                              const Statistics &stats, int percent, int threads,
                              uint64_t budget = UINT64_MAX, const std::function<bool()> &cancel = {}) {
    int rows = src.rows-target.rows+1, cols = src.cols-target.cols+1;
    if (rows <= 0 || cols <= 0 || !stats.count) return {};
    bool probe = budget != UINT64_MAX;
    bool adaptive = threads == 0;
    bool uniform = stats.count == target.total();
    for (int c = 0; c < 3; ++c)
        uniform &= stats.variance[c] < 1.e-8;
    if (adaptive) {
        int weight = uniform ? 1 : (stats.count * 3 < target.total() ? 2 : 3);
        auto cost = uint64_t(rows) * cols * weight;
        // 小区域的调度成本可能高于整个单线程搜索。只在足够大时唤醒助手。
        threads = cost < 720000 || rows < 64 ? 1 : cost < 1100000 ? 2 : 4;
    }
    threads = std::clamp(threads, 1, 4);
    if (threads == 1 && (!cancel || (adaptive && rows*int64_t(cols) < 200000))) {
        if (cancel && cancel()) {
            SsdResult aborted;
            aborted.stopped = true;
            return aborted;
        }
        return exactSsd(src, target, mask, stats, percent, budget);
    }

    int step = std::clamp(rows / (threads * 16), 4, 32);
    if (uniform) step = std::max(step, std::min(128, target.rows));
    auto blocks = ssdBlocks(target, mask, stats);
    std::mutex merge;
    std::atomic<int> next{0};
    std::atomic<bool> stop{false};
    std::atomic<uint64_t> ceiling{UINT64_MAX};
    SsdResult best;
    // 共享误差上限必须包含等号，后完成的更早位置仍可赢得同分。
    auto scan = [&](int y) {
        int end = std::min(rows, y+step);
        auto strip = src.rowRange(y, end+target.rows-1);
        auto item = exactSsd(strip, target, mask, stats, percent, budget, &blocks, ceiling.load());
        item.point.y += y;
        std::lock_guard lock(merge);
        best.pixels += item.pixels;
        best.windows += item.windows;
        best.bounded += item.bounded;
        best.rejected += item.rejected;
        if (item.error != UINT64_MAX && (item.error < best.error ||
                (item.error == best.error && (item.point.y < best.point.y ||
                (item.point.y == best.point.y && item.point.x < best.point.x))))) {
            best.error = item.error;
            best.point = item.point;
            ceiling.store(best.error);
        }
        // 试探首带过密或已有合格窗口时回退原图。任何未完成的搜索均不能判空。
        if (probe && (item.stopped || best.error != UINT64_MAX || best.pixels >= budget ||
                     (adaptive && y == 0 && item.pixels > 48 * item.windows))) stop.store(true);
    };
    if (adaptive && probe) scan(next.fetch_add(step));
    auto work = [&](bool caller) noexcept {
        try {
            while (!stop.load()) {
                if (caller && cancel && cancel()) {
                    stop.store(true);
                    break;
                }
                int y = next.fetch_add(step);
                if (y >= rows) break;
                scan(y);
            }
        } catch (...) {
            stop.store(true);
        }
    };
    if (!stop.load()) {
        if (threads == 1 || next.load() >= rows) work(true);
        else {
            static SsdWorkers shared;
            shared.run(threads, work);
        }
    }
    best.stopped = stop.load();
    return best;
}
}
