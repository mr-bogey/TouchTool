#pragma once
#include "vision-bound.h"

// 每级组合各自计时。在计时结束后重放三级搜索，逐个穷举核验被淘汰的坐标。
extern "C" JNIEXPORT jboolean JNICALL
Java_top_bogey_touch_1tool_utils_VisionBaselineDeviceTest_measureBounds(
        JNIEnv *env, jclass, jobject bitmap, jobject temp, jint threshold,
        jint order, jboolean audit, jlongArray output) {
    auto src = readBitmapColors(env, bitmap);
    auto pattern = templateCache.read(env, temp);
    if (src.empty() || !pattern || !pattern->mask.empty()) return JNI_FALSE;
    auto &target = pattern->image;
    auto t = vision::targetMoments(templateCache.statistics(pattern)->stats);
    int cols = src.cols-target.cols+1, rows = src.rows-target.rows+1;
    jlong ns[12]{};
    vision::BoundResult results[4];
    for (int i = 0; i < 4; ++i) {
        int k = (i+order)%4;
        auto start = std::chrono::steady_clock::now();
        if (!k) {
            auto &ref = results[0];
            for (int y = 0; y < rows; ++y) for (int x = 0; x < cols; ++x) {
                auto v = vision::score(vision::window(src, target, x, y), t, target.total());
                if (v.valid && v.value >= threshold/100. && v.value > ref.best) {
                    ref.point = {x, y};
                    ref.best = v.value;
                }
            }
        } else {
            results[k] = vision::boundedSearch(src, target, t, threshold, k, [](int,int,int,int) {});
        }
        ns[k] = std::chrono::duration_cast<std::chrono::nanoseconds>(
                std::chrono::steady_clock::now() - start).count();
    }
    for (int k = 1; k <= 3; ++k)
        if (!results[k].usable || results[k].visited != uint64_t(cols)*rows ||
            results[k].point != results[0].point || results[k].best != results[0].best) return JNI_FALSE;
    if (audit) {
        struct Rejection { int x, y, stage, cutoff; };
        std::vector<Rejection> rejected;
        auto replay = vision::boundedSearch(src, target, t, threshold, 3,
            [&](int x, int y, int stage, int cutoff) { rejected.push_back({x,y,stage,cutoff}); });
        if (replay.point != results[0].point || replay.best != results[0].best) return JNI_FALSE;
        for (auto r : rejected) {
            auto v = vision::scalarCorrelation(src, target, r.x, r.y);
            if (!v.valid || v.value >= r.cutoff/100.) return JNI_FALSE;
            if (v.value >= threshold/100.) ++ns[11];
            ++ns[4+r.stage];
        }
        for (int i = 0; i < 3; ++i) if (ns[4+i] != (jlong)results[3].rejected[i]) return JNI_FALSE;
        ns[7] = (jlong)replay.exact;
        ns[8] = (jlong)replay.visited;
        ns[9] = replay.point.x;
        ns[10] = replay.point.y;
    }
    env->SetLongArrayRegion(output, 0, 12, ns);
    return JNI_TRUE;
}
