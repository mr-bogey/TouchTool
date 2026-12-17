#pragma once

#include "vision-integral.h"
#include "vision-ssd.h"

namespace vision {

// 只在同步批次内持有当前来源。不同区域或灰度方式更换时销毁旧的衍生图。
struct BatchFrame {
    jobject owner;
    int count;
    cv::Rect region;
    bool gray = false, busy = false;
    cv::Mat colors;
    std::vector<cv::Mat> levels;
    cv::Mat thumbnail;
    int sample = 0;
    Integral table;
    bool checked = false, uniform = false;

    // 仅复用完全相同的位置和处理格式。限制常驻衍生图大小，其他请求按单图处理。
    bool select(JNIEnv *env, jobject bitmap, cv::Rect bounds, bool grayscale) {
        if (!env->IsSameObject(bitmap, owner) || int64_t(bounds.width)*bounds.height > 6*1024*1024) return false;
        if (bounds != region || gray != grayscale) {
            colors.release();
            levels.clear();
            thumbnail.release();
            sample = 0;
            checked = uniform = false;
            region = bounds;
            gray = grayscale;
        }
        return true;
    }

    // 共用区域统计。仅当所有来源像素完全相同时，所有窗口的平方差才可用同一公式计算。
    bool constantSource() {
        if (checked) return uniform;
        checked = true;
        if (count < 5 || gray || colors.empty() || colors.total() > 65536 ||
            !table.build(colors)) return false;
        auto m = table.query(0, 0, colors.cols, colors.rows);
        uint64_t squares = 0;
        for (auto value : m.sum) squares += value * value;
        uniform = m.squares * colors.total() == squares;
        return uniform;
    }

    // 仅作未命中证明，保留一个百分点余量。命中、临界值及同分均交还原图。
    bool excluded(const Statistics &stats, int threshold) const {
        uint64_t error = 0;
        for (int c = 0; c < 3; ++c) {
            uint64_t v = colors.ptr(0)[c];
            error += stats.squares[c] + v*v*stats.count - 2*v*stats.sum[c];
        }
        return error > ssdLimit(stats.count*3, threshold-1);
    }
};
static thread_local std::unique_ptr<BatchFrame> batch;

// 取消回调中的嵌套识图不能改写正在使用的共享层。
struct BatchUse {
    BatchFrame *frame;
    explicit BatchUse(BatchFrame *value) : frame(value) {
        if (frame) frame->busy = true;
    }
    ~BatchUse() {
        if (frame) frame->busy = false;
    }
};
}

// 嵌套调用不替换外层来源。Java 在 finally 退出当前批次。
extern "C" JNIEXPORT jboolean JNICALL
Java_top_bogey_touch_1tool_vision_VisionBatch_begin(JNIEnv *env, jclass, jobject bitmap, jint count) {
    if (vision::batch || !bitmap || count < 2) return JNI_FALSE;
    auto state = std::make_unique<vision::BatchFrame>();
    state->owner = env->NewGlobalRef(bitmap);
    if (!state->owner) return JNI_FALSE;
    state->count = count;
    vision::batch = std::move(state);
    return JNI_TRUE;
}

extern "C" JNIEXPORT void JNICALL
Java_top_bogey_touch_1tool_vision_VisionBatch_end(JNIEnv *env, jclass) {
    if (vision::batch) env->DeleteGlobalRef(vision::batch->owner);
    vision::batch.reset();
}
