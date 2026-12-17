#pragma once

#include "vision-correlation.h"
#include <array>

namespace vision {

struct Feature {
    int x, y;
    cv::Vec3b color;
    int weight;
};

inline int luminance(cv::Vec3b bgr) {
    return (29*bgr[0] + 150*bgr[1] + 77*bgr[2]) >> 8;
}

// 在模板内部按粗颜色频率、通道分离程度、局部反差和空间分散程度选点。
inline std::vector<Feature> extractFeatures(const cv::Mat &image, const cv::Mat &mask) {
    std::array<int, 512> histogram{};
    auto bin = [](cv::Vec3b v) { return (v[0]>>5)*64 + (v[1]>>5)*8 + (v[2]>>5); };
    for (int y = 0; y < image.rows; ++y) for (int x = 0; x < image.cols; ++x)
        if (mask.empty() || mask.ptr(y)[x]) ++histogram[bin(image.at<cv::Vec3b>(y, x))];

    std::vector<Feature> pool;
    for (int y = 1; y < image.rows-1; ++y) for (int x = 1; x < image.cols-1; ++x) {
        auto pixel = image.at<cv::Vec3b>(y,x);
        int luma = luminance(pixel), stable = 0, contrast = 0;
        bool valid = true;
        for (auto d : {cv::Point(0,0), cv::Point(-1,0), cv::Point(1,0), cv::Point(0,-1), cv::Point(0,1)}) {
            if (!mask.empty() && !mask.ptr(y+d.y)[x+d.x]) { valid = false; break; }
            int delta = std::abs(luma-luminance(image.at<cv::Vec3b>(y+d.y,x+d.x)));
            stable += delta < 20;
            contrast = std::max(contrast, delta);
        }
        if (!valid || stable < 3) continue;
        auto extremes = std::minmax({pixel[0],pixel[1],pixel[2]});
        int rarity = int(std::min<size_t>(256, image.total()/histogram[bin(pixel)]));
        pool.push_back({x,y,pixel,rarity + (extremes.second-extremes.first)/2 + contrast + 8*stable});
    }
    std::sort(pool.begin(), pool.end(), [](const auto &a, const auto &b) {
        if (a.weight != b.weight) return a.weight > b.weight;
        if (a.y != b.y) return a.y < b.y;
        return a.x < b.x;
    });
    std::vector<Feature> points;
    // 优先覆盖不同区块，再逐步降低最小点距。
    for (int gap = std::max(1,std::min(image.cols,image.rows)/4); gap; gap /= 2) {
        for (auto &p : pool) {
            bool close = false;
            for (const auto &q : points) {
                int dx = p.x-q.x, dy = p.y-q.y;
                if (dx*dx + dy*dy < gap*gap) { close = true; break; }
            }
            if (!close) points.push_back(p);
            if (points.size() == 64) return points;
        }
    }
    return points;
}

// 亮度系数之和为 256，uint16 累加最多 65280。每次并列测试 16 个候选起点。
inline uint8x16_t featureMask(const uint8_t *src, const Feature &p, bool gray, int tol) {
    auto bgr = vld3q_u8(src);
    uint8x16_t diff{};
    if (gray) {
        auto y = [](uint8x8_t b, uint8x8_t g, uint8x8_t r) {
            auto sum = vmull_u8(b, vdup_n_u8(29));
            sum = vmlal_u8(sum, g, vdup_n_u8(150));
            return vshrn_n_u16(vmlal_u8(sum, r, vdup_n_u8(77)), 8);
        };
        auto lo = y(vget_low_u8(bgr.val[0]),vget_low_u8(bgr.val[1]),vget_low_u8(bgr.val[2]));
        auto hi = y(vget_high_u8(bgr.val[0]),vget_high_u8(bgr.val[1]),vget_high_u8(bgr.val[2]));
        diff = vabdq_u8(vcombine_u8(lo,hi), vdupq_n_u8(luminance(p.color)));
    } else {
        for (int c = 0; c < 3; ++c)
            diff = vmaxq_u8(diff, vabdq_u8(bgr.val[c], vdupq_n_u8(p.color[c])));
    }
    return vcleq_u8(diff, vdupq_n_u8(tol));
}

inline bool pointMatches(cv::Vec3b v, const Feature &p, bool gray, int tol) {
    if (gray) return std::abs(luminance(v)-luminance(p.color)) <= tol;
    for (int c = 0; c < 3; ++c) if (std::abs(v[c]-p.color[c]) > tol) return false;
    return true;
}

struct FeatureResult {
    std::array<int,5> survivors{};
    cv::Point best{-1,-1};
    double peak = -2;
    bool fallback = false;
};

// 仅用于评估启发式筛选。精确路径不能把这里的拒绝当作排除依据。
inline FeatureResult filterFeatures(const cv::Mat &src, const cv::Mat &target, const Statistics &stats,
                                   const std::vector<Feature> &points, int requested, bool gray,
                                   int tolerance, double threshold) {
    FeatureResult result;
    int count = std::min(requested, int(points.size()));
    int width = src.cols - target.cols + 1, height = src.rows - target.rows + 1;
    if (count < 4 || width <= 0 || height <= 0 || stats.count != target.total()) {
        result.fallback = true;
        return result;
    }
    std::vector<cv::Point> positions;
    bool sparse = false;
    int begin = 0;
    for (int i = 0; i < 5 && begin < count; ++i) {
        int end = std::min(count, 4 << i);
        auto test = [&](int x, int y) {
            for (int j = begin; j < end; ++j) {
                const auto &p = points[j];
                if (!pointMatches(src.at<cv::Vec3b>(y+p.y,x+p.x), p, gray, tolerance)) return false;
            }
            return true;
        };
        if (sparse) {
            positions.erase(std::remove_if(positions.begin(), positions.end(),
                    [&](auto pos){ return !test(pos.x,pos.y); }), positions.end());
            result.survivors[i] = int(positions.size());
        } else {
            // 密集时重查已访问点，限制在途坐标内存。只有稀疏列表才带到下一层。
            begin = 0;
            positions.clear();
            auto keep = [&](int x,int y) {
                if (++result.survivors[i] <= 512) positions.emplace_back(x,y);
            };
            for (int y = 0; y < height; ++y) {
                int x = 0;
                for (; x <= width-16; x += 16) {
                    auto alive = vdupq_n_u8(255);
                    for (int k = 0; k < end; ++k) {
                        const auto &p = points[k];
                        alive = vandq_u8(alive, featureMask(src.ptr(y+p.y)+3*(x+p.x),p,gray,tolerance));
                        if (!vmaxvq_u8(alive)) break;
                    }
                    if (!vmaxvq_u8(alive)) continue;
                    uint8_t flags[16];
                    vst1q_u8(flags, alive);
                    for (int k = 0; k < 16; ++k) if (flags[k]) keep(x+k,y);
                }
                for (; x < width; x++) if (test(x,y)) keep(x,y);
            }
            sparse = result.survivors[i] <= 512;
        }
        begin = end;
    }
    if (!sparse || positions.empty()) {
        result.fallback = true;
        return result;
    }
    auto t = targetMoments(stats);
    for (auto p : positions) {
        auto v = score(window(src,target,p.x,p.y),t,target.total());
        if (v.valid && v.value >= threshold && v.value > result.peak) {
            result.best = p;
            result.peak = v.value;
        }
    }
    result.fallback = result.best.x < 0;
    return result;
}
}
