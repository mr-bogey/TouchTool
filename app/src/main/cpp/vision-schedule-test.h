#pragma once

// 同分点横跨条带，同时使用三路任务争用调度器。每个结果都与穷举对照。
extern "C" JNIEXPORT jint JNICALL
Java_top_bogey_touch_1tool_utils_VisionBaselineDeviceTest_verifyThreads(JNIEnv *, jclass) {
    cv::Mat src(91, 67, CV_8UC3, cv::Scalar(0,0,0)), target(9, 11, CV_8UC3), mask;
    cv::RNG rng(20261216);
    rng.fill(target, cv::RNG::UNIFORM, 120, 255);
    target.copyTo(src(cv::Rect(56, 9, 11, 9)));
    target.copyTo(src(cv::Rect(0, 9, 11, 9)));
    target.copyTo(src(cv::Rect(20, 49, 11, 9)));
    vision::Statistics stats;
    stats.compute(target, mask);
    auto expected = exhaustiveSsd(src, target, mask, 90);
    if (expected.point != cv::Point(0,9)) return -2;
    std::atomic<int> failures{0};
    auto repeat = [&] {
        for (int i = 0; i < 1000; ++i) {
            auto result = vision::scheduledSsd(src, target, mask, stats, 90, i%2 ? 2 : 4);
            if (result.error != expected.error || result.point != expected.point || result.stopped) ++failures;
        }
    };
    std::thread a(repeat), b(repeat);
    repeat();
    a.join();
    b.join();
    // 单线程在工作开始后中止，辅助线程场景在调用线程第一次检查就中止。
    cv::Mat large(401, 311, CV_8UC3, cv::Scalar(0,0,0));
    for (int n : {1,2,4,0}) {
        int calls = 0;
        auto stopped = vision::scheduledSsd(large, target, mask, stats, 90, n, UINT64_MAX,
                                             [&]{ return ++calls == (n == 1 ? 2 : 1); });
        if (!stopped.stopped || (n == 1 && !stopped.windows)) ++failures;
        auto full = vision::scheduledSsd(large, target, mask, stats, 90, n);
        if (full.stopped || full.windows != 393*301 || full.error != UINT64_MAX) ++failures;
    }
    return failures.load();
}

// 同一帧同一模板，原图、不同并行度和混合排除逐轮交换先后顺序。
extern "C" JNIEXPORT jboolean JNICALL
Java_top_bogey_touch_1tool_utils_VisionBaselineDeviceTest_measureThreads(
        JNIEnv *env, jclass, jobject bitmap, jobject temp, jint order, jlongArray output) {
    auto src = readBitmapColors(env, bitmap);
    auto pattern = templateCache.read(env, temp);
    if (src.empty() || !pattern) return JNI_FALSE;
    const auto &target = pattern->image;
    const auto &mask = pattern->mask;
    auto data = templateCache.statistics(pattern);
    const auto &stats = data->stats;
    auto original = [&] {
        cv::Mat scores;
        matchScores(src,target,mask,true,scores);
        double minimum;
        cv::Point loc;
        cv::minMaxLoc(scores, &minimum, nullptr, &loc);
        return sqdiff_to_similarity(minimum, stats.count*3.) >= .90 ? loc : cv::Point(-1,-1);
    };
    jlong ns[11]{};
    cv::Point reference, mixed, previous;
    vision::SsdResult results[4];
    for (int i = 0; i < 7; ++i) {
        int k = (i + order) % 7;
        auto start = std::chrono::steady_clock::now();
        // 全屏负例每轮仅在首个预热样本核查完整 OpenCV，正式比较不同并行度。
        if (k == 0) reference = src.rows == 1600 && order > 2 ? cv::Point(-1,-1) : original();
        else if (k < 5) {
            int workers[] = {1,2,4,0};
            results[k-1] = vision::scheduledSsd(src,target,mask,stats,90,workers[k-1]);
        } else if (k == 6) {
            auto old = vision::exactSsd(src,target,mask,stats,89,src.total()*48);
            previous = old.stopped || old.error != UINT64_MAX ? original() : cv::Point(-1,-1);
        } else {
            ns[10] = definitelyMissing(src,pattern,90);
            mixed = ns[10] ? cv::Point(-1,-1) : original();
        }
        ns[k] = std::chrono::duration_cast<std::chrono::nanoseconds>(
                std::chrono::steady_clock::now()-start).count();
    }
    for (auto &v : results) if (v.stopped || v.error != results[0].error || v.point != results[0].point)
        return JNI_FALSE;
    ns[7] = results[0].point.x;
    ns[8] = results[0].point.y;
    ns[9] = results[3].windows;
    env->SetLongArrayRegion(output, 0, 11, ns);
    return previous == reference && mixed == reference && reference == results[0].point;
}
