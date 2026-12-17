#pragma once

#include "vision-template.h"

namespace vision {

// 只有可逐字节确认的原图满分才修正原始分数。
bool identicalWindow(const cv::Mat &src, const cv::Mat &target, cv::Point position);

struct StrictResult {
    cv::Point position{-1, -1};
    double score = -2;
    bool fallback = true;
};

// 相关上界与归一化在严格浮点编译单元中执行。
StrictResult strictCorrelation(const cv::Mat &src, const cv::Mat &target,
                               const Statistics &stats, int percent);
}
