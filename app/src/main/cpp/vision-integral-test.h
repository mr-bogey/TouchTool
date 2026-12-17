#pragma once
#include "vision-integral.h"

namespace vision {

// 覆盖小图全窗口与大图规则网格，分区边界及四角另逐一核验。
static bool measureIntegral(const cv::Mat &src, const Pattern &pattern, int order,
                            bool verify, jlong *times) {
    const auto &target = pattern->image;
    auto t = targetMoments(templateCache.statistics(pattern)->stats);
    int cols = src.cols-target.cols+1, rows = src.rows-target.rows+1;
    int step = src.total() > 1000000 ? 64 : 1;
    int across = (cols+step-1)/step;
    size_t count = across * ((rows+step-1)/step);
    std::vector<WindowMoments> direct(count), indexed(count);
    std::vector<double> expected(count), actual(count);
    Integral table;
    uint64_t covered = 0, visited = 0, edges = 0;
    bool ok = true;
    for (int i = 0; i < 2; ++i) {
        int k = (i + order) & 1;
        auto start = std::chrono::steady_clock::now();
        if (!k) {
            int j = 0;
            for (int y = 0; y < rows; y += step) for (int x = 0; x < cols; x += step) {
                direct[j] = window(src, target, x, y);
                expected[j] = score(direct[j], t, target.total()).value;
                ++j;
            }
        } else {
            bool built = visitTiles(src, target.size(), table,
                [&](cv::Rect bounds, const cv::Mat &tile, const Integral &integral) {
                    ++times[4];
                    covered += bounds.area();
                    auto tick = std::chrono::steady_clock::now();
                    int x0 = (step - bounds.x % step) % step;
                    int y0 = (step - bounds.y % step) % step;
                    for (int y = y0; y < bounds.height; y += step) for (int x = x0; x < bounds.width; x += step) {
                        int j = ((y+bounds.y)/step)*across + (x+bounds.x)/step;
                        indexed[j] = integral.query(x, y, target.cols, target.rows);
                        indexed[j].dot = window<true>(tile, target, x, y).dot;
                        actual[j] = score(indexed[j], t, target.total()).value;
                        ++visited;
                    }
                    times[2] += std::chrono::duration_cast<std::chrono::nanoseconds>(
                        std::chrono::steady_clock::now() - tick).count();
                    if (verify) {
                        for (int y : {0, bounds.height-1}) for (int x : {0, bounds.width-1}) {
                            auto ref = window(src, target, x+bounds.x, y+bounds.y);
                            auto m = integral.query(x, y, target.cols, target.rows);
                            ok &= std::equal(m.sum, m.sum+3, ref.sum) && m.squares == ref.squares;
                            ++edges;
                        }
                    }
                });
            if (!built) return false;
        }
        times[k] = std::chrono::duration_cast<std::chrono::nanoseconds>(
                std::chrono::steady_clock::now() - start).count();
    }
    if (!ok || visited != count || covered != uint64_t(cols)*rows) return false;
    for (size_t i = 0; i < count; ++i) {
        auto &a = direct[i], &b = indexed[i];
        if (!std::equal(a.sum, a.sum+3, b.sum) || a.dot != b.dot ||
            a.squares != b.squares || actual[i] != expected[i]) return false;
    }
    times[3] = table.bytes();
    times[5] = visited;
    times[6] = covered;
    times[7] = edges;
    return table.bytes() <= Integral::capacity;
}
}

extern "C" JNIEXPORT jboolean JNICALL
Java_top_bogey_touch_1tool_utils_VisionBaselineDeviceTest_measureIntegral(
        JNIEnv *env, jclass, jobject bitmap, jobject temp, jint order, jboolean verify, jlongArray result) {
    auto src = readBitmapColors(env, bitmap);
    auto pattern = templateCache.read(env, temp);
    if (src.empty() || !pattern || !pattern->mask.empty()) return JNI_FALSE;
    jlong times[8]{};
    bool ok = vision::measureIntegral(src, pattern, order, verify, times);
    env->SetLongArrayRegion(result, 0, 8, times);
    return ok;
}
