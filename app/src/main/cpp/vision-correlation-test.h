#pragma once
#include "vision-correlation.h"

namespace vision {

// 独立标量参考使用 ARM64 长双精度计算各通道去均值后的相关系数。
static Correlation scalarCorrelation(const cv::Mat &src, const cv::Mat &target, int x, int y) {
    uint64_t a[3]{}, b[3]{}, aa = 0, bb = 0, ab = 0;
    for (int j = 0; j < target.rows; ++j) {
        const auto *p = src.ptr(y+j) + 3*x;
        const auto *q = target.ptr(j);
        for (int i = 0; i < target.cols; ++i) for (int c = 0; c < 3; ++c) {
            int u = p[i*3+c], v = q[i*3+c];
            a[c] += u;
            b[c] += v;
            aa += u*u;
            bb += v*v;
            ab += u*v;
        }
    }
    long double n = target.total(), xx = aa, yy = bb, xy = ab;
    for (int c = 0; c < 3; ++c) {
        xx -= a[c]*a[c]/n;
        yy -= b[c]*b[c]/n;
        xy -= a[c]*b[c]/n;
    }
    if (xx <= 0 || yy <= 0) return {};
    return {double(xy / std::sqrt(xx*yy)), true};
}

// 输出逐窗口误差、最优索引及阈值分歧。比较花费不计入算子时间。
static bool compareCorrelation(const cv::Mat &src, const Pattern &pattern, int order,
                                jlong *times, jdouble *errors) {
    auto &target = pattern->image;
    int cols = src.cols-target.cols+1, rows = src.rows-target.rows+1;
    int count = cols * rows;
    std::vector<Correlation> truth(count), actual(count);
    cv::Mat scores;
    for (int i = 0; i < 3; ++i) {
        int k = (i+order)%3;
        auto start = std::chrono::steady_clock::now();
        if (k == 0) matchCorrelation(src, target, scores);
        else if (k == 1) {
            for (int j = 0; j < count; ++j)
                truth[j] = scalarCorrelation(src, target, j%cols, j/cols);
        } else {
            auto t = targetMoments(templateCache.statistics(pattern)->stats);
            for (int j = 0; j < count; ++j)
                actual[j] = score(window(src, target, j%cols, j/cols), t, target.total());
        }
        times[k] = std::chrono::duration_cast<std::chrono::nanoseconds>(
                std::chrono::steady_clock::now() - start).count();
    }
    int best = -1, neon = -1, cv = -1;
    double peak = -2, cvPeak = -2, neonPeak = -2;
    errors[0] = count;
    for (int j = 0; j < count; ++j) {
        auto v = actual[j], ref = truth[j];
        if (ref.valid != v.valid) return false;
        if (!v.valid) {
            ++errors[1];
            continue;
        }
        double cvScore = scores.ptr<float>(j/cols)[j%cols];
        if (!std::isfinite(cvScore)) return false;
        errors[2] = std::max(errors[2], std::abs(v.value-ref.value));
        errors[3] = std::max(errors[3], std::abs(cvScore-ref.value));
        if (ref.value > peak) { peak = ref.value; best = j; }
        if (cvScore > cvPeak) { cvPeak = cvScore; cv = j; }
        if (v.value > neonPeak) { neonPeak = v.value; neon = j; }
        for (int threshold : {60, 70, 80, 85, 90, 95, 98, 100}) {
            double cutoff = threshold / 100.;
            if ((ref.value >= cutoff) != (v.value >= cutoff)) ++errors[4];
            if ((ref.value >= cutoff) != (cvScore >= cutoff)) ++errors[5];
        }
    }
    errors[6] = best;
    errors[7] = neon;
    errors[8] = cv;
    errors[9] = peak;
    errors[10] = cvPeak;
    return errors[2] <= 1e-12 && !errors[4] && best == neon;
}
}

extern "C" JNIEXPORT jboolean JNICALL
Java_top_bogey_touch_1tool_utils_VisionBaselineDeviceTest_measureCorrelation(
        JNIEnv *env, jclass, jobject bitmap, jobject temp, jint order, jlongArray duration, jdoubleArray info) {
    auto src = readBitmapColors(env, bitmap);
    auto pattern = templateCache.read(env, temp);
    if (src.empty() || !pattern || !pattern->mask.empty()) return JNI_FALSE;
    jlong times[3]{};
    jdouble errors[11]{};
    bool ok = vision::compareCorrelation(src, pattern, order, times, errors);
    env->SetLongArrayRegion(duration, 0, 3, times);
    env->SetDoubleArrayRegion(info, 0, 11, errors);
    return ok;
}
