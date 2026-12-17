#pragma once
#include "vision-features.h"

// 为干扰样本读取实际的第一特征点，防止固定坐标恰好避开自动选点。
extern "C" JNIEXPORT jint JNICALL
Java_top_bogey_touch_1tool_utils_VisionBaselineDeviceTest_firstFeature(JNIEnv *env, jclass, jobject bitmap) {
    auto base = templateCache.read(env, bitmap);
    if (!base) return -1;
    auto points = vision::extractFeatures(base->image, base->mask);
    return points.empty() ? -1 : points.front().y * base->image.cols + points.front().x;
}

// 比较原多点找色、自动提取的 RGB/亮度与反序。输出候选、复核和回退成本。
extern "C" JNIEXPORT jboolean JNICALL
Java_top_bogey_touch_1tool_utils_VisionBaselineDeviceTest_measureFeatures(
        JNIEnv *env, jclass, jobject bitmap, jobject temp, jint percent, jint order, jboolean audit, jlongArray output) {
    constexpr int modes = 12, stride = 10;
    jlong data[2+modes*stride]{};
    auto pattern = templateCache.read(env, temp);
    if (!pattern) {
        // 全透明样本没有可供比较的模板。
        env->SetLongArrayRegion(output, 0, 2 + modes*stride, data);
        return JNI_FALSE;
    }
    const auto &target = pattern->image;
    auto src = readBitmapColors(env, bitmap);
    if (src.empty() || src.rows < target.rows || src.cols < target.cols) return JNI_FALSE;
    auto stats = templateCache.statistics(pattern);
    auto now = []{ return std::chrono::steady_clock::now(); };
    auto elapsed = [&](auto start) {
        return std::chrono::duration_cast<std::chrono::nanoseconds>(now()-start).count();
    };
    auto start = now();
    auto points = vision::extractFeatures(target, pattern->mask);
    data[0] = elapsed(start);
    data[1] = (jlong)points.size();
    auto reversed = points;
    std::reverse(reversed.begin(), reversed.end());
    if (audit) {
        for (auto &p : points) {
            if (!pattern->mask.empty() && !pattern->mask.ptr(p.y)[p.x]) return JNI_FALSE;
            for (bool gray : {true, false}) {
                for (int x = 0; x+16 <= src.cols; x += 16) {
                    uint8_t flags[16];
                    vst1q_u8(flags, vision::featureMask(src.ptr(0)+3*x,p,gray,24));
                    for (int k = 0; k < 16; k++)
                        if ((flags[k] != 0) != vision::pointMatches(src.at<Vec3b>(0,x+k),p,gray,24))
                            return JNI_FALSE;
                }
            }
        }
    }
    LockedRgba locked(env, bitmap);
    if (locked.view().empty()) return JNI_FALSE;
    bool fallbackOnly = !pattern->mask.empty() || is_flat_template(target);
    int w = target.cols, h = target.rows;
    std::vector<int> colors, offsets;
    for (auto p : {Point(0,0),Point(w-1,h-1),Point(w/2,h/2),Point(w/4,h/3)}) {
        auto c = target.at<Vec3b>(p);
        if (!colors.empty()) { offsets.push_back(p.x); offsets.push_back(p.y); }
        colors.push_back((c[2]<<16) | (c[1]<<8) | c[0]);
    }
    for (int i = 0; i < modes; ++i) {
        int k = (i+order)%modes;
        auto row = data + 2 + stride*k;
        start = now();
        vision::FeatureResult filtered;
        if (fallbackOnly) filtered.fallback = true;
        else if (!k) {
            auto candidates = findColorPattern(locked.view(), colors, offsets, 24, 513);
            filtered.survivors[0] = (int)candidates.size();
            if (candidates.size() <= 512) {
                auto t = vision::targetMoments(stats->stats);
                for (auto &r : candidates) {
                    auto m = vision::window(src, target, r.x, r.y);
                    auto score = vision::score(m,t,target.total());
                    if (score.valid && score.value >= percent / 100. && score.value > filtered.peak) {
                        filtered.peak = score.value;
                        filtered.best = r.tl();
                    }
                }
            }
            filtered.fallback = filtered.best.x < 0;
        } else {
            int n = k == 11 ? 16 : 4 << ((k-1)%5);
            filtered = vision::filterFeatures(src, target, stats->stats, k == 11 ? reversed : points,
                                              n, k > 5 && k <= 10, 24, percent / 100.);
        }
        row[0] = elapsed(start);
        row[1] = filtered.best.x;
        row[2] = filtered.best.y;
        row[3] = filtered.fallback;
        for (int j = 0; j < 5; ++j) row[4+j] = filtered.survivors[j];
        row[9] = fallbackOnly;
    }
    env->SetLongArrayRegion(output, 0, 2 + modes*stride, data);
    return JNI_TRUE;
}
