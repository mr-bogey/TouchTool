#pragma once
#include "vision-ssd.h"
#include <random>

// 设备上的独立逐像素穷举。所有位置都计算完毕后再用 128 位整数比较阈值。
static vision::SsdResult exhaustiveSsd(const cv::Mat &src, const cv::Mat &target,
                                       const cv::Mat &mask, int percent) {
    vision::SsdResult result;
    int samples = (mask.empty() ? target.rows * target.cols : cv::countNonZero(mask)) * 3;
    if (!samples) return result;
    for (int y = 0; y <= src.rows-target.rows; ++y) {
        for (int x = 0; x <= src.cols-target.cols; ++x) {
            uint64_t sum = 0;
            for (int j = 0; j < target.rows; ++j) {
                for (int i = 0; i < target.cols; ++i) {
                    if (!mask.empty() && !mask.ptr(j)[i]) continue;
                    for (int c = 0; c < 3; ++c) {
                        int v = src.ptr(y+j)[3*(x+i)+c] - target.ptr(j)[3*i+c];
                        sum += v*v;
                    }
                }
            }
            if (sum < result.error) {
                result.error = sum;
                result.point = {x, y};
            }
        }
    }
    uint64_t d = 255*(100-percent);
    if ((__uint128_t)result.error * 10000 > (__uint128_t)samples*d*d) return {};
    return result;
}

// 真机生成阈值边界、奇数跨度、重复目标、同形异色和透明干扰。
extern "C" JNIEXPORT jint JNICALL
Java_top_bogey_touch_1tool_utils_VisionBaselineDeviceTest_verifySsd(JNIEnv *, jclass) {
    std::mt19937 rng(20261216);
    const int percentages[] = {60, 70, 80, 85, 90, 95, 98, 100};
    for (int i = 0; i < 10000; ++i) {
        int w = 8 + rng()%17, h = 8 + rng()%7;
        cv::Mat parent(h + rng()%6, w + 9, CV_8UC3);
        cv::Mat src = parent.colRange(1, w + 7);
        cv::Mat target(h, w, CV_8UC3), mask(h, w, CV_8U);
        int threshold = percentages[(i/10)%8];
        for (int j = 0; j < parent.rows; ++j)
            for (int k = 0; k < parent.cols * 3; ++k) parent.ptr(j)[k] = rng();
        for (int j = 0; j < h; ++j) {
            for (int k = 0; k < w; ++k) {
                mask.ptr(j)[k] = rng()%10 < i%10 ? 255 : 0;
                for (int c = 0; c < 3; ++c) target.ptr(j)[k*3+c] = rng();
            }
        }
        switch (i%10) {
            case 0: mask.setTo(0); break;
            case 1: case 2: {
                threshold = 80;
                mask.release();
                target.setTo(cv::Scalar(0, 0, 0));
                src.setTo(cv::Scalar(51, 51, 51));
                if (i%10 == 2) src.setTo(cv::Scalar(52, 51, 51));
                break;
            }
            case 3: mask.release(); target.setTo(cv::Scalar(3, 55, 90)); break;
            case 4: mask.release(); break;
            case 5: target.setTo(cv::Scalar(255, 0, 0)); src.setTo(cv::Scalar(0, 0, 255)); break;
            case 6: mask.setTo(255); break;
            default: break;
        }
        if (i%10 >= 3 && i%10 != 5 && rng()%2) {
            int x = src.cols - w, y = src.rows - h;
            target.copyTo(src(cv::Rect(x,y,w,h)));
            if (i % 3 == 0) src.ptr(y)[3*x] ^= 15;
        }
        vision::Statistics stats;
        stats.compute(target, mask);
        auto actual = vision::exactSsd(src, target, mask, stats, threshold);
        auto expected = exhaustiveSsd(src, target, mask, threshold);
        if (actual.error != expected.error || actual.point != expected.point) return i;
    }
    return -1;
}

// 匹配计时排除加载及共用的图片转换，保留各算法独有的预处理。
extern "C" JNIEXPORT jboolean JNICALL
Java_top_bogey_touch_1tool_utils_VisionBaselineDeviceTest_measureSsd(
        JNIEnv *env, jclass, jobject bitmap, jobject temp, jint threshold,
        jboolean reverse, jboolean check, jlongArray output) {
    cv::Mat src = readBitmapColors(env, bitmap);
    auto pattern = templateCache.read(env, temp);
    if (!pattern || src.empty()) return JNI_FALSE;
    auto &image = pattern->image;
    auto &mask = pattern->mask;
    vision::SsdResult found;
    cv::Point original;
    double minimum;
    jlong times[14]{};
    for (int i = 0; i < 2; i++) {
        int k = reverse ? 1-i : i;
        auto start = std::chrono::steady_clock::now();
        if (k) {
            auto data = templateCache.statistics(pattern);
            found = vision::exactSsd(src, image, mask, data->stats, threshold);
        } else {
            cv::Mat scores;
            matchScores(src, image, mask, true, scores);
            minMaxLoc(scores, &minimum, nullptr, &original);
        }
        times[k] = std::chrono::duration_cast<std::chrono::nanoseconds>(
            std::chrono::steady_clock::now() - start).count();
    }
    auto start = std::chrono::steady_clock::now();
    bool skipped = definitelyMissing(src, pattern, threshold);
    if (!skipped) {
        cv::Mat scores;
        matchScores(src, image, mask, true, scores);
        double value;
        cv::Point match;
        minMaxLoc(scores, &value, nullptr, &match);
        if (value != minimum || match != original) return JNI_FALSE;
    }
    times[10] = std::chrono::duration_cast<std::chrono::nanoseconds>(
            std::chrono::steady_clock::now() - start).count();
    times[11] = skipped;
    if (check) {
        auto expected = exhaustiveSsd(src, image, mask, threshold);
        if (expected.error != found.error || expected.point != found.point) return JNI_FALSE;
    }
    double n = 3.0 * (mask.empty() ? image.total() : cv::countNonZero(mask));
    float score = (float) sqdiff_to_similarity(minimum, n);
    if (score < threshold/100.) original = {-1,-1};
    if (skipped && (original.x >= 0 || found.point.x >= 0)) return JNI_FALSE;
    if (original != found.point) return JNI_FALSE;
    times[12] = (jlong)std::llround(minimum);
    times[13] = found.point.x < 0 ? -1 : (jlong)found.error;
    times[2] = found.windows;
    times[3] = found.pixels;
    times[4] = found.bounded;
    times[5] = found.rejected;
    times[6] = original.x;
    times[7] = original.y;
    times[8] = found.point.x;
    times[9] = found.point.y;
    env->SetLongArrayRegion(output, 0, 14, times);
    return JNI_TRUE;
}
