#pragma once

// 只在 Image 仍由调用方持有时读 DirectByteBuffer，逐像素对照压紧复制路径。
extern "C" JNIEXPORT jboolean JNICALL
Java_top_bogey_touch_1tool_utils_VisionBaselineDeviceTest_readPlane(JNIEnv *env, jclass, jobject pixels,
        jint w, jint h, jint stride, jobject bitmap, jboolean reverse, jlongArray output) {
    void *buffer = env->GetDirectBufferAddress(pixels);
    if (!buffer || w < 1 || h < 1 || stride < 4LL*w ||
        env->GetDirectBufferCapacity(pixels) < int64_t(h-1)*stride + 4LL*w) return JNI_FALSE;
    cv::Mat raw(h,w,CV_8UC4,buffer,stride), direct, copied;
    jlong values[2];
    for (int i = 0; i < 2; ++i) {
        int k = reverse ? 1-i : i;
        auto start = std::chrono::steady_clock::now();
        if (k) cv::cvtColor(raw,direct,cv::COLOR_RGBA2BGR);
        else copied = readBitmapColors(env,bitmap);
        values[k] = std::chrono::duration_cast<std::chrono::nanoseconds>(
                std::chrono::steady_clock::now()-start).count();
    }
    env->SetLongArrayRegion(output,0,2,values);
    return !copied.empty() && cv::norm(copied,direct,cv::NORM_INF) == 0;
}
