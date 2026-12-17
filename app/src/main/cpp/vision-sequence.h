#pragma once

#include "native-lib.h"
#include <mutex>
#include <list>

namespace vision {

// 进程共享 24 MiB 的历史副本上限。票号被替换或回收后，即使同一对象也必须重新搜索。
class FrameHistory {
    std::mutex mutex;
    struct Entry {
        cv::Mat previous, pattern;
        jlong id;
        size_t bytes;
    };
    std::list<Entry> entries;
    size_t used = 0;
    jlong version = 0;

public:
    void clear() {
        std::lock_guard lock(mutex);
        entries.clear();
        used = 0;
        ++version;
    }

    // out[0] 是状态（0 新会话、1 相同、2 局部变化），其余为变化像素外接矩形。
    jlong update(const cv::Mat &input, const cv::Mat &target, jlong token, jint *out) {
        std::lock_guard lock(mutex);
        constexpr size_t limit = 24 * 1024 * 1024;
        size_t bytes = 4 * (input.total() + target.total());
        if (bytes > limit) return 0;
        auto it = std::find_if(entries.begin(), entries.end(), [&](auto &entry){ return entry.id == token; });
        bool valid = it != entries.end() && it->previous.size() == input.size()
                     && it->pattern.size() == target.size();
        for (int y = 0; valid && y < target.rows; ++y)
            valid = std::memcmp(it->pattern.ptr(y), target.ptr(y), 4 * target.cols) == 0;
        if (!valid) {
            if (it != entries.end()) {
                used -= it->bytes;
                entries.erase(it);
            }
            while (used + bytes > limit || entries.size() >= 8) {
                used -= entries.back().bytes;
                entries.pop_back();
            }
            entries.push_front({input.clone(), target.clone(), ++version, bytes});
            used += bytes;
            return version;
        }
        entries.splice(entries.begin(), entries, it);
        cv::Mat &previous = it->previous;
        int l = input.cols, r = 0, t = input.rows, b = 0;
        for (int y = 0; y < input.rows; ++y) {
            auto now = input.ptr<cv::Vec4b>(y);
            auto old = previous.ptr<cv::Vec4b>(y);
            if (std::memcmp(old, now, 4 * input.cols) == 0) continue;
            int left = 0, right = input.cols;
            while (left < l && now[left] == old[left]) ++left;
            while (right > r && now[right-1] == old[right-1]) --right;
            l = std::min(l, left);
            r = std::max(r, right);
            t = std::min(t,y);
            b = y+1;
            std::memcpy(old, now, 4 * input.cols);
        }
        if (!b) {
            out[0] = 1;
            return it->id;
        }
        out[0] = 2;
        out[1] = l;
        out[2] = t;
        out[3] = r;
        out[4] = b;
        return it->id = ++version;
    }
};
static FrameHistory history;
}

// 比较当前已获取的帧，不延长任何 Java 位图的生命周期。
extern "C" JNIEXPORT jlong JNICALL
Java_top_bogey_touch_1tool_vision_VisionSequence_observe(JNIEnv *env, jclass, jobject image,
        jobject target, jint x, jint y, jint w, jint h, jlong token, jintArray changes) {
    LockedRgba a(env, image), b(env, target);
    const auto &src = a.view();
    if (src.empty() || b.view().empty() || x < 0 || y < 0 || w <= 0 || h <= 0 ||
        x > src.cols-w || y > src.rows-h) return 0;
    jint out[5]{};
    try {
        auto ticket = vision::history.update(src(cv::Rect(x,y,w,h)), b.view(), token, out);
        env->SetIntArrayRegion(changes, 0, 5, out);
        return ticket;
    } catch (...) {
        vision::history.clear();
        return 0;
    }
}
