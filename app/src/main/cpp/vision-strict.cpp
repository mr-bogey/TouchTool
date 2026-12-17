#include "vision-strict.h"
#include "vision-bound.h"

#ifdef __FAST_MATH__
#error "Correlation checks require strict floating point"
#endif

namespace vision {

bool identicalWindow(const cv::Mat &src, const cv::Mat &target, cv::Point position) {
    if (target.empty() || target.type() != CV_8UC3 || src.type() != target.type() ||
        position.x < 0 || position.y < 0 || position.x > src.cols-target.cols ||
        position.y > src.rows-target.rows) return false;
    for (int y = 0; y < target.rows; ++y)
        if (std::memcmp(src.ptr(position.y+y) + 3*position.x, target.ptr(y), target.cols*3u)) return false;
    return true;
}

StrictResult strictCorrelation(const cv::Mat &src, const cv::Mat &target,
                               const Statistics &stats, int percent) {
    if (src.type() != CV_8UC3 || target.type() != CV_8UC3 || stats.count != target.total() ||
        percent < 1 || percent > 100 || target.empty()) return {};
    auto m = targetMoments(stats);
    auto variance = centered(m, m, m.squares, stats.count);
    // 极低方差模板容易因浮点舍入改变位置，交给完整参考。
    if (variance < (__int128)stats.count*stats.count*3) return {};
    // 用稍低门槛包括阈值附近候选，最终结果在原始精度判定。
    int lower = std::max(1, percent-1);
    auto result = boundedSearch(src, target, m, lower, 2, [](int,int,int,int) {});
    if (!result.usable || !std::isfinite(result.best)) return {};
    if (result.best < 0) return {{-1,-1}, -2, false};
    // 所有可能命中的窗口均回到原路径，避免近阈值、近满分或同分候选改变排序。
    return {result.point, result.best, true};
}
}
