#pragma once

#include "vision-integral.h"

namespace vision {

// 将块内常量投影和正交残差分开。投影点积向上取整，投影能量向下取整。
struct BlockProjection {
    cv::Rect region;
    WindowMoments target;
};

struct ProjectionLevel {
    std::vector<BlockProjection> cells;
    uint64_t residual = 0;
};

inline uint64_t normSum(const WindowMoments &m) {
    return m.sum[0]*m.sum[0] + m.sum[1]*m.sum[1] + m.sum[2]*m.sum[2];
}

// 不要求模板边长整除网格，每个像素只计一次。
inline ProjectionLevel project(const Integral &table, cv::Size size, int grid) {
    ProjectionLevel level;
    level.residual = table.query(0, 0, size.width, size.height).squares;
    for (int y = 0; y < grid; y++) for (int x = 0; x < grid; x++) {
        int left = x*size.width/grid, top = y*size.height/grid;
        cv::Rect r(left, top, (x+1)*size.width/grid-left, (y+1)*size.height/grid-top);
        auto m = table.query(r.x, r.y, r.width, r.height);
        level.residual -= normSum(m) / r.area();
        level.cells.push_back({r, m});
    }
    return level;
}

// 浮点仅提供平方根起点，最终上界必须用整数乘法确认。
inline uint64_t ceilRoot(__uint128_t n) {
    uint64_t root = (uint64_t)std::sqrt(double(n));
    while ((__uint128_t)root*root < n) ++root;
    return root;
}

// 上限：一边至多 512，n≤262144，中心化矩≤3×255²×n²，乘上 100² 后的平方积适合 128 位。
inline bool cannotReach(const ProjectionLevel &level, const Integral &table, int x, int y,
                        const WindowMoments &m, const WindowMoments &t, uint64_t n,
                        __uint128_t energy, int percent) {
    uint64_t projection = 0, residual = m.squares;
    for (const auto &cell : level.cells) {
        auto r = cell.region;
        auto part = table.query(x+r.x, y+r.y, r.width, r.height);
        uint64_t product = 0;
        for (int c = 0; c < 3; ++c) product += cell.target.sum[c] * part.sum[c];
        uint64_t area = r.area();
        projection += (product + area-1) / area;
        residual -= normSum(part) / area;
    }
    uint64_t cross = projection + ceilRoot((__uint128_t)residual*level.residual);
    auto numerator = centered(m, t, cross, n);
    if (numerator < 0) return true;
    // 严格小于才排除，阈值相等及同分第一名都保留。
    return (__uint128_t)numerator * numerator * 10000 < energy * percent * percent;
}

struct BoundResult {
    cv::Point point{-1, -1};
    double best = -2;
    uint64_t rejected[3]{}, exact = 0, visited = 0;
    bool usable = false;
};

// 只接受非退化 BGR 模板。分区遍历不是全图行序，按全图索引处理并列。
template<class Inspect>
inline BoundResult boundedSearch(const cv::Mat &src, const cv::Mat &target, const WindowMoments &t,
                                 int percent, int levels, Inspect inspect) {
    BoundResult result;
    if (target.cols < 8 || target.rows < 8 || target.cols > 512 || target.rows > 512 ||
        levels < 1 || levels > 3 || percent < 1 || percent > 100) return result;
    uint64_t n = target.total();
    auto et = centered(t, t, t.squares, n);
    if (et <= 0) return result;
    Integral table;
    if (!table.build(target)) return result;
    ProjectionLevel layers[3];
    for (int i = 0; i < levels; ++i) layers[i] = project(table, target.size(), 2 << i);
    int floor = percent;
    result.usable = visitTiles(src, target.size(), table,
        [&](cv::Rect bounds, const cv::Mat &tile, const Integral &sums) {
            for (int y = 0; y < bounds.height; ++y) for (int x = 0; x < bounds.width; ++x) {
                auto m = sums.query(x, y, target.cols, target.rows);
                ++result.visited;
                int gx = x + bounds.x, gy = y + bounds.y;
                auto es = centered(m, m, m.squares, n);
                if (es <= 0) continue;
                auto energy = (__uint128_t)es*et;
                int stage = 0;
                for (; stage < levels; ++stage) {
                    if (cannotReach(layers[stage], sums, x, y, m, t, n, energy, floor)) break;
                }
                if (stage < levels) {
                    ++result.rejected[stage];
                    inspect(gx, gy, stage, floor);
                    continue;
                }
                ++result.exact;
                m.dot = window<true>(tile, target, x, y).dot;
                auto corr = score(m, t, n);
                if (!corr.valid || corr.value < percent/100.) continue;
                if (corr.value > result.best || (corr.value == result.best &&
                        (gy < result.point.y || (gy == result.point.y && gx < result.point.x)))) {
                    result.best = corr.value;
                    result.point = {gx, gy};
                    // 收紧前按精确整数判定下界，防止向上舍入跳过并列候选。
                    auto cross = centered(m, t, m.dot, n);
                    while (floor < 100 && cross > 0 && (__uint128_t)cross * cross * 10000 >=
                           energy * (floor+1) * (floor+1)) ++floor;
                }
            }
        });
    return result;
}
}
