#pragma once

#include "vision-strict.h"

// 实际候选与 OpenCV 整幅计算交替计时。在计时外核对有序结果。
extern "C" JNIEXPORT jboolean JNICALL
Java_top_bogey_touch_1tool_utils_VisionBaselineDeviceTest_measureStrict(
        JNIEnv *env, jclass, jobject bitmap, jobject temp, jint percent, jint order, jlongArray out) {
    auto src = readBitmapColors(env, bitmap);
    auto p = templateCache.read(env, temp);
    if (src.empty() || !p) return JNI_FALSE;
    cv::Point loc[2];
    double peak[2]{};
    jlong ns[6]{};
    for (int i = 0; i < 2; ++i) {
        int k = (i+order)&1;
        auto start = std::chrono::steady_clock::now();
        bool full = true;
        if (k == 1) {
            auto result = vision::strictCorrelation(src, p->image, templateCache.statistics(p)->stats, percent);
            full = result.fallback;
            ns[2] = full;
        }
        if (full) {
            cv::Mat scores;
            matchCorrelation(src, p->image, scores);
            sanitize_scores(scores);
            cv::minMaxLoc(scores, nullptr, &peak[k], nullptr, &loc[k]);
        }
        if (!full || peak[k] < percent/100.) loc[k] = {-1,-1};
        ns[k] = std::chrono::duration_cast<std::chrono::nanoseconds>(
                std::chrono::steady_clock::now() - start).count();
    }
    ns[3] = loc[0].x;
    ns[4] = loc[0].y;
    ns[5] = loc[0] != loc[1];
    env->SetLongArrayRegion(out, 0, 6, ns);
    return !ns[5] && (loc[0].x < 0 || peak[0] == peak[1]);
}

// 按固定种子逐组校验。原始路径出现的舍入差异必须走回退，不能当成确定未命中。
extern "C" JNIEXPORT jint JNICALL
Java_top_bogey_touch_1tool_utils_VisionBaselineDeviceTest_verifyStrict(JNIEnv *env, jclass, jlongArray counters) {
    std::mt19937 rng(20261216);
    jlong totals[4]{};
    for (int n = 0; n < 10000; ++n) {
        int side = 8 + rng()%17;
        cv::Mat src(side+6, side+9, CV_8UC3), target(side, side, CV_8UC3);
        for (int y = 0; y < src.rows; ++y)
            for (int x = 0; x < src.cols*3; ++x) src.ptr(y)[x] = rng();
        src(cv::Rect(9, 6, side, side)).copyTo(target);
        switch (n%8) {
            case 0: target.setTo(cv::Scalar(48,60,75)); break;
            case 1: target.setTo(cv::Scalar(128,128,128)); target.ptr(2)[3]++; break;
            case 2: case 3: cv::flip(target, target, 0); break;
            case 4: target.ptr(1)[0] ^= 1; break;
            case 5: src.setTo(cv::Scalar(150,150,150)); break;
            case 6: target.copyTo(src(cv::Rect(0, 0, side, side))); break;
            default: break;
        }
        int threshold = std::array<int,8>{60,70,80,85,90,95,98,100}[(n/8)%8];
        vision::Statistics stats;
        stats.compute(target, {});
        auto result = vision::strictCorrelation(src, target, stats, threshold);
        cv::Mat scores;
        matchCorrelation(src, target, scores);
        sanitize_scores(scores);
        cv::Point loc;
        double peak;
        minMaxLoc(scores, nullptr, &peak, nullptr, &loc);
        if (result.fallback) {
            ++totals[0];
            if (peak >= threshold/100.) ++totals[2];
        } else {
            ++totals[1];
            if (peak >= threshold/100.) return n;
            for (int y = 0; y < scores.rows; ++y) for (int x = 0; x < scores.cols; ++x) {
                auto value = vision::scalarCorrelation(src, target, x, y);
                if (value.valid && value.value >= threshold/100.) return n;
                ++totals[3];
            }
        }
        if (vision::identicalWindow(src,target,loc) !=
            (cv::norm(src(cv::Rect(loc,target.size())), target, cv::NORM_INF) == 0)) return n;
    }
    env->SetLongArrayRegion(counters, 0, 4, totals);
    return -1;
}
