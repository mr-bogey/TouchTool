#ifndef NATIVE_LIB
#define NATIVE_LIB

#include <jni.h>
#include <string>
#include <algorithm>
#include <cmath>
#include <chrono>
#include <mutex>

#include "native-lib.h"
#include "vision-template.h"
#include "vision-neon.h"
#include "vision-schedule.h"
#include "vision-sequence.h"
#include "vision-batch.h"
#include "vision-strict.h"
#include "logging.h"

#if defined(__ARM_NEON) || defined(__ARM_NEON__)

#include <arm_neon.h>

#define USE_NEON 1
#else
#define USE_NEON 0
#endif

using namespace std;
using namespace cv;


static jobject createMatchResult(JNIEnv *env, jdouble value, jint x, jint y, jint width, jint height) {
    auto resultClass = (jclass) env->FindClass("top/bogey/touch_tool/utils/MatchResult");
    jmethodID mid = env->GetMethodID(resultClass, "<init>", "(DIIII)V");
    jobject result = env->NewObject(resultClass, mid, value, x, y, width, height);
    return result;
}

// 带模板缩放比例的匹配结果
static jobject createMatchResult(JNIEnv *env, jdouble value, jint x, jint y, jint width, jint height, jfloat scale) {
    auto resultClass = (jclass) env->FindClass("top/bogey/touch_tool/utils/MatchResult");
    jmethodID mid = env->GetMethodID(resultClass, "<init>", "(DIIIIF)V");
    jobject result = env->NewObject(resultClass, mid, value, x, y, width, height, scale);
    return result;
}

// 模板缩放后允许的最小边长，缩得太小已没有匹配意义
static const int MIN_TEMPLATE_SIDE = 8;

// 模板是否接近纯色：纯色模板在归一化相关系数下无定义（窗口方差为 0），必须改用平方差
static bool is_flat_template(const Mat &tmpl) {
    Mat gray;
    if (tmpl.channels() == 3) cvtColor(tmpl, gray, COLOR_BGR2GRAY);
    else if (tmpl.channels() == 4) cvtColor(tmpl, gray, COLOR_BGRA2GRAY);
    else gray = tmpl;

    Scalar mean, stddev;
    meanStdDev(gray, mean, stddev);
    return stddev[0] < 1.0;
}

// 平方差法的相似度映射：1 - 归一化均方根差，与相关系数方法的相似度语义统一
static double sqdiff_to_similarity(double sqdiff, double samples) {
    if (samples <= 0) return 0.0;
    double rmse = sqrt(std::max(0.0, sqdiff) / samples);
    return 1.0 - rmse / 255.0;
}

// OpenCV 在窗口方差为 0 时会算出 NaN/Inf，这里清洗成最差分数并截断越界值
static void sanitize_scores(Mat &result) {
    for (int y = 0; y < result.rows; ++y) {
        float *row = result.ptr<float>(y);
        for (int x = 0; x < result.cols; ++x) {
            float v = row[x];
            if (std::isnan(v) || std::isinf(v)) row[x] = -1.0f;
            else if (v > 1.0f) row[x] = 1.0f;
            else if (v < -1.0f) row[x] = -1.0f;
        }
    }
}

static float calculateIoU(const Rect &a, const Rect &b) {
    int inner_x1 = max(a.x, b.x);
    int inner_y1 = max(a.y, b.y);
    int inner_x2 = min(a.x + a.width, b.x + b.width);
    int inner_y2 = min(a.y + a.height, b.y + b.height);

    int inner_w = max(0, inner_x2 - inner_x1);
    int inner_h = max(0, inner_y2 - inner_y1);

    int inner_area = inner_w * inner_h;
    int all_area = a.area() + b.area() - inner_area;
    if (all_area <= 0) return 0.0f;
    return inner_area * 1.0f / all_area;
}

// 相交面积占较小框的比例：跨尺度去重时框大小不同，只用 IoU 会漏抑制
static float calculateOverlapRatio(const Rect &a, const Rect &b) {
    int inner_x1 = max(a.x, b.x);
    int inner_y1 = max(a.y, b.y);
    int inner_x2 = min(a.x + a.width, b.x + b.width);
    int inner_y2 = min(a.y + a.height, b.y + b.height);

    int inner_w = max(0, inner_x2 - inner_x1);
    int inner_h = max(0, inner_y2 - inner_y1);

    int min_area = min(a.area(), b.area());
    if (min_area <= 0) return 0.0f;
    return inner_w * inner_h * 1.0f / min_area;
}

struct MatchCandidate {
    Rect rect;
    float score;
    // 产生该候选的模板缩放比例，1.0 表示原尺寸
    float scale;
};

// 按 OpenCV 4.11 相关运算的 DFT 行块对齐分界，保留整块尾段，避免分段改变浮点舍入。
static void matchCorrelation(const Mat &src, const Mat &tmpl, Mat &result) {
    int rows = src.rows - tmpl.rows + 1;
    int cols = src.cols - tmpl.cols + 1;
    int block = getOptimalDFTSize(max(256, cvRound(tmpl.rows * 4.5) + tmpl.rows - 1)) - tmpl.rows + 1;
    int blocks = rows / block;
    int bands = min({4, getNumThreads(), blocks});
    if (bands < 2 || (int64_t) rows * cols < 256 * 1024) {
        matchTemplate(src, tmpl, result, TM_CCOEFF_NORMED);
        return;
    }

    // 各段读取相邻的模板高度余量，输出行互不交叠，仍按全图行序取峰值和去重。
    result.create(rows, cols, CV_32F);
    parallel_for_(Range(0, bands), [&](const Range &range) {
        for (int i = range.start; i < range.end; ++i) {
            int first = (blocks * i / bands) * block;
            int end = i + 1 == bands ? rows : (blocks * (i + 1) / bands) * block;
            Mat part = result.rowRange(first, end);
            matchTemplate(src.rowRange(first, end + tmpl.rows - 1), tmpl, part, TM_CCOEFF_NORMED);
        }
    });
}

// 透明和纯色模板继续使用平方差，只有普通相关匹配分段。
static void matchScores(const Mat &src, const Mat &tmpl, const Mat &mask, bool sqDiff, Mat &result) {
    if (!mask.empty()) matchTemplate(src, tmpl, result, TM_SQDIFF, mask);
    else if (sqDiff) matchTemplate(src, tmpl, result, TM_SQDIFF);
    else matchCorrelation(src, tmpl, result);
}

// 同一源图只提取一次边缘，模板则按各自的实际尺寸提取。
static Mat edgesOf(const Mat &bgr, int low) {
    Mat gray, edges;
    cvtColor(bgr, gray, COLOR_BGR2GRAY);
    Canny(gray, edges, low, low * 3);
    return edges;
}

using vision::Pattern;
using vision::Transform;
using vision::PreparedTemplate;
static vision::TemplateManager templateCache;

// 同一模板的降采样和金字塔按相对原图的精确比例复用。
static Pattern resizedPattern(const Pattern &parent, double factor, Transform op) {
    if (factor == 1) return parent;
    return templateCache.derive(parent, op, factor, [&](PreparedTemplate &item) {
        resize(parent->image, item.image, Size(), factor, factor,
               op == Transform::Reduce || factor < 1 ? INTER_AREA : INTER_LINEAR);
        if (!parent->mask.empty())
            resize(parent->mask, item.mask, item.image.size(), 0, 0, INTER_NEAREST);
    });
}

// 模板边缘与来源边缘独立计算，阈值参与缓存键。
static Mat patternEdges(const Pattern &parent, const Mat &image, int low) {
    if (!parent) return edgesOf(image, low);
    return templateCache.derive(parent, Transform::Edge, low, [&](PreparedTemplate &item) {
        item.image = edgesOf(image, low);
    })->image;
}

// 匹配前已按模式处理好两张图。阈值为零时只取最佳点。
static bool matchOnce(const Mat &srcWork, const Mat &tmplWork, const Mat &mask,
                      int downsample, double scale, double scoreThreshold,
                      vector<MatchCandidate> &out, int peakLimit = 100, bool *usedSsd = nullptr,
                      bool restoreIdentical = false) {
    if (tmplWork.cols < MIN_TEMPLATE_SIDE || tmplWork.rows < MIN_TEMPLATE_SIDE ||
        tmplWork.cols > srcWork.cols || tmplWork.rows > srcWork.rows) return false;

    // 透明掩码只被 TM_SQDIFF / TM_CCORR_NORMED 支持；纯色模板走平方差
    bool useSqDiff = !mask.empty() || is_flat_template(tmplWork);
    if (usedSsd) *usedSsd = useSqDiff;
    Mat result;
    matchScores(srcWork, tmplWork, mask, useSqDiff, result);
    if (result.empty()) return false;

    int channels = srcWork.channels();
    // 平方差的样本数：像素数 × 通道数；有掩码时只统计参与比较的像素
    double samples = (double) tmplWork.cols * tmplWork.rows * channels;
    if (!mask.empty()) samples = (double) countNonZero(mask) * channels;
    if (useSqDiff && samples <= 0) return false;

    if (!useSqDiff) sanitize_scores(result);

    // 多目标满分搜索必须在取峰前复核。先比两个不同颜色的像素，只有逐行完全相同才改分。
    if (restoreIdentical && !useSqDiff && scoreThreshold == 1) {
        Vec3b first = tmplWork.at<Vec3b>(0, 0);
        Point probe;
        for (int y = 0; y < tmplWork.rows && probe == Point(); ++y) {
            const Vec3b *row = tmplWork.ptr<Vec3b>(y);
            for (int x = 0; x < tmplWork.cols; ++x) {
                if (row[x] != first) {
                    probe = Point(x, y);
                    break;
                }
            }
        }
        Vec3b second = tmplWork.at<Vec3b>(probe);
        for (int y = 0; y < result.rows; ++y) {
            float *scores = result.ptr<float>(y);
            const Vec3b *a = srcWork.ptr<Vec3b>(y);
            const Vec3b *b = srcWork.ptr<Vec3b>(y + probe.y) + probe.x;
            for (int x = 0; x < result.cols; ++x) {
                if (scores[x] < 1 && a[x] == first && b[x] == second &&
                    vision::identicalWindow(srcWork, tmplWork, Point(x, y))) scores[x] = 1;
            }
        }
    }

    // 结果框按整体降采样倍数换算回原图坐标
    auto toRect = [&](int x, int y) -> Rect {
        return Rect(x * downsample, y * downsample, tmplWork.cols * downsample, tmplWork.rows * downsample);
    };

    if (scoreThreshold <= 0) {
        double minValue, maxValue;
        Point minLoc, maxLoc;
        minMaxLoc(result, &minValue, &maxValue, &minLoc, &maxLoc);

        double score = useSqDiff ? sqdiff_to_similarity(minValue, samples) : maxValue;
        Point loc = useSqDiff ? minLoc : maxLoc;
        out.push_back({toRect(loc.x, loc.y), (float) score, (float) scale});
        return true;
    }

    for (int y = 0; y < result.rows; ++y) {
        const float *row = result.ptr<float>(y);
        for (int x = 0; x < result.cols; ++x) {
            double score = useSqDiff ? sqdiff_to_similarity(row[x], samples) : row[x];
            if (score < scoreThreshold) continue;
            out.push_back({toRect(x, y), (float) score, (float) scale});
            if (out.size() < 32768) continue;

            // 大片同色区域可能产生数百万个候选。改从分数图取峰，按同尺寸重叠率 > 60% 原地抑制。
            out.clear();
            for (int i = 0; i < peakLimit; ++i) {
                double minScore, maxScore;
                Point minPoint, maxPoint;
                minMaxLoc(result, &minScore, &maxScore, &minPoint, &maxPoint);
                Point peak = useSqDiff ? minPoint : maxPoint;
                double value = useSqDiff ? sqdiff_to_similarity(minScore, samples) : maxScore;
                if (value < scoreThreshold) break;
                out.push_back({toRect(peak.x, peak.y), (float) value, (float) scale});
                int w = tmplWork.cols, h = tmplWork.rows;
                for (int py = max(0, peak.y - h); py <= min(result.rows - 1, peak.y + h); ++py) {
                    int overlapH = h - abs(py - peak.y);
                    if (overlapH * 5 <= h * 3) continue;
                    int dx = w - 1 - (int) (3LL * w * h / (5LL * overlapH));
                    float *line = result.ptr<float>(py);
                    fill(line + max(0, peak.x - dx), line + min(result.cols, peak.x + dx + 1),
                         useSqDiff ? FLT_MAX : -2.0f);
                }
            }
            return true;
        }
    }
    return true;
}

// 跨尺度、跨位置的去重 + 按分数降序 + 数量截断
static vector<MatchCandidate> suppressOverlapping(vector<MatchCandidate> candidates, int limit) {
    stable_sort(candidates.begin(), candidates.end(), [](const MatchCandidate &a, const MatchCandidate &b) {
        return a.score > b.score;
    });

    vector<bool> suppressed(candidates.size(), false);
    vector<MatchCandidate> result;
    const float iouThreshold = 0.5;
    const float overlapThreshold = 0.6;

    for (int i = 0; i < candidates.size(); ++i) {
        if (suppressed[i]) continue;
        if (limit > 0 && (int) result.size() >= limit) break;

        result.push_back(candidates[i]);

        for (int j = i + 1; j < candidates.size(); ++j) {
            if (suppressed[j]) continue;
            const Rect &a = candidates[i].rect;
            const Rect &b = candidates[j].rect;
            // 同尺寸用 IoU；尺寸不同用相交面积占比，避免同一目标在不同尺度各留一条
            if (calculateIoU(a, b) > iouThreshold || calculateOverlapRatio(a, b) > overlapThreshold) {
                suppressed[j] = true;
            }
        }
    }
    return result;
}

// 结果列表构造：调用方负责逐项 add
static jobject newMatchResultList(JNIEnv *env, jclass &listCls) {
    listCls = env->FindClass("java/util/ArrayList");
    jmethodID listInit = env->GetMethodID(listCls, "<init>", "()V");
    return env->NewObject(listCls, listInit);
}

// ---------------------------------------------------------------- 金字塔匹配（B10）

// 在指定层上按候选点局部精化：ROI 取候选框周围 1.5 倍模板窗口
static bool refineAtLevel(const Mat &srcLevel, const Mat &tmplLevel, const Mat &maskLevel,
                          const Rect &candidate, int edgeLow, MatchCandidate &out) {
    int expandW = max(tmplLevel.cols / 2, 8);
    int expandH = max(tmplLevel.rows / 2, 8);

    Rect bounds(0, 0, srcLevel.cols, srcLevel.rows);
    Rect roi(candidate.x - expandW, candidate.y - expandH,
             candidate.width + expandW * 2, candidate.height + expandH * 2);
    roi &= bounds;
    if (roi.width < tmplLevel.cols || roi.height < tmplLevel.rows) return false;

    Mat srcRoi = srcLevel(roi);
    if (edgeLow) srcRoi = edgesOf(srcRoi, edgeLow);

    vector<MatchCandidate> local;
    if (!matchOnce(srcRoi, tmplLevel, maskLevel, 1, 1.0, 0, local) || local.empty()) return false;

    out = local[0];
    out.rect.x += roi.x;
    out.rect.y += roi.y;
    return true;
}

// 按得分取粗搜峰值，抑制邻域后继续。候选预算跟随请求数量，不再截取扫描顺序的前 16 个。
static vector<Rect> collectPyramidSeeds(Mat &scores, Size size, double threshold, int limit) {
    vector<Rect> seeds;
    Rect bounds(0, 0, scores.cols, scores.rows);
    int dx = size.width / 4, dy = size.height / 4;
    for (int i = 0; i < limit; ++i) {
        double score;
        Point peak;
        minMaxLoc(scores, nullptr, &score, nullptr, &peak);
        if (score < threshold) break;
        seeds.emplace_back(peak, size);
        Rect suppress(peak.x - dx, peak.y - dy, dx * 2 + 1, dy * 2 + 1);
        scores(suppress & bounds).setTo(-2);
    }
    return seeds;
}

// 金字塔只负责候选定位，最后一层在原图上精化。
static bool pyramidMatch(const Pattern &pattern, vector<Mat> &levels, const Mat &tmpl, const Mat &tmplMask, double scale,
                         int edgeLow, int maxLevel, double strictThreshold, int seedLimit,
                         vector<MatchCandidate> &out) {
    const Mat &srcBgr = levels.front();
    // 自动选层：源图和模板短边都够大才继续往上一层
    int level = 0;
    int maxAllowed = max(0, min(maxLevel, 6));
    while (level < maxAllowed) {
        double factor = 1.0 / (1 << (level + 1));
        int nextSrcShort = (int) (min(srcBgr.cols, srcBgr.rows) * factor);
        int nextTmplShort = (int) (min(tmpl.cols, tmpl.rows) * factor);
        if (nextSrcShort < 64 || nextTmplShort < MIN_TEMPLATE_SIDE) break;
        level++;
    }

    if (level == 0) return false;
    // 各比例和回溯精化共享同一帧的源图金字塔，按需生成，调用结束即释放。
    for (int i = 1; i <= level; ++i) {
        if (levels[i].empty()) resize(levels[i - 1], levels[i], Size(), 0.5, 0.5, INTER_AREA);
    }
    const Mat &srcLevel = levels[level];
    // 每层都从当前比例原图生成，避免逐层降采样的舍入差异。
    auto prepareLevel = [&](int index, Mat &image, Mat &mask) {
        double factor = 1.0 / (1 << index);
        Pattern layer;
        if (pattern) {
            layer = resizedPattern(pattern, factor, Transform::Reduce);
            image = layer->image;
            mask = layer->mask;
        } else {
            resize(tmpl, image, Size(), factor, factor, INTER_AREA);
            if (!tmplMask.empty()) resize(tmplMask, mask, image.size(), 0, 0, INTER_NEAREST);
        }
        if (!edgeLow) return true;
        image = patternEdges(layer, image, edgeLow);
        return countNonZero(image) >= 4;
    };
    Mat tmplWork, mask;
    if (!prepareLevel(level, tmplWork, mask)) return false;
    if (tmplWork.cols > srcLevel.cols || tmplWork.rows > srcLevel.rows) return false;
    Mat srcWork = edgeLow ? edgesOf(srcLevel, edgeLow) : srcLevel;

    bool useSqDiff = !mask.empty() || is_flat_template(tmplWork);
    Mat result;
    matchScores(srcWork, tmplWork, mask, useSqDiff, result);
    if (result.empty()) return false;

    double samples = (double) tmplWork.cols * tmplWork.rows * srcWork.channels();
    if (!mask.empty()) samples = (double) countNonZero(mask) * srcWork.channels();
    if (useSqDiff && samples <= 0) return false;

    if (!useSqDiff) sanitize_scores(result);
    else {
        // 平方差先整体映射成相似度，顶层才方便用统一弱阈值剪枝
        for (int y = 0; y < result.rows; ++y) {
            float *row = result.ptr<float>(y);
            for (int x = 0; x < result.cols; ++x) {
                row[x] = (float) sqdiff_to_similarity(row[x], samples);
            }
        }
    }

    vector<Rect> seeds = collectPyramidSeeds(result, tmplWork.size(), max(0.4, strictThreshold - 0.25), seedLimit);
    if (seeds.empty()) return true;

    // 逐层精化：把候选坐标映射到下一层并局部重搜
    for (int current = level; current >= 0; --current) {
        const Mat &levelSrc = levels[current];
        Mat tmplAtLevel = tmplWork;
        Mat maskAtLevel = mask;
        if (current != level && !prepareLevel(current, tmplAtLevel, maskAtLevel)) return false;

        // 小窗口顺序精化，保留种子顺序。只在跨层时换算坐标。
        vector<Rect> refinedSeeds;
        for (const Rect &seed : seeds) {
            Rect atLevel = current == level ? seed
                    : Rect(seed.x * 2, seed.y * 2, seed.width * 2, seed.height * 2);
            MatchCandidate candidate;
            if (!refineAtLevel(levelSrc, tmplAtLevel, maskAtLevel, atLevel, edgeLow, candidate)) continue;
            candidate.scale = (float) scale;
            refinedSeeds.push_back(candidate.rect);
            if (current == 0 && candidate.score >= strictThreshold) out.push_back(candidate);
        }
        if (refinedSeeds.empty()) break;
        seeds = std::move(refinedSeeds);
    }
    return true;
}

// 当前帧的搜索参数。边缘模式只在模板有足够轮廓且没有透明掩码时生效。
struct SearchOptions {
    int sample, levels, algorithm, sensitivity;
    bool review;
    int smart, limit;
    double threshold;
    jobject cancel = nullptr;
    Rect region{};
    bool openCv = false, lowPower = false;
};

// 识图临时颜色缓冲只保留一份空闲内存，借出后由当前调用独占。旧 JNI 对照不使用池。
namespace {
std::mutex frameMutex;
Mat idleColors;
uint64_t frameEpoch = 0;

struct FrameColors {
    Mat colors;
    uint64_t epoch = 0;

    // 锁像素期间只转换指定区域，OpenCV 的子矩阵保留原始行跨度。
    bool read(JNIEnv *env, jobject bitmap, Rect region, bool gray) {
        LockedRgba lock(env, bitmap);
        const Mat &src = lock.view();
        if (region.empty() || region.x < 0 || region.y < 0 ||
            region.x > src.cols - region.width || region.y > src.rows - region.height) return false;
        {
            lock_guard<mutex> guard(frameMutex);
            epoch = frameEpoch;
            if (idleColors.size() == region.size() && idleColors.channels() == (gray ? 1 : 3))
                colors = std::move(idleColors);
        }
        cvtColor(src(region), colors, gray ? COLOR_RGBA2GRAY : COLOR_RGBA2BGR);
        return true;
    }

    ~FrameColors() {
        if (colors.empty() || colors.total() * colors.elemSize() > 16 * 1024 * 1024) return;
        lock_guard<mutex> guard(frameMutex);
        if (epoch == frameEpoch) idleColors = std::move(colors);
    }
};
}

extern "C" JNIEXPORT void JNICALL
Java_top_bogey_touch_1tool_vision_OpenCvMatcher_nativeTrim(JNIEnv *, jclass) {
    lock_guard<mutex> guard(frameMutex);
    templateCache.clear();
    vision::history.clear();
    ++frameEpoch;
    idleColors.release();
}

// 单独缩放模板，整体降采样由搜索策略决定。避免无效比例和过大分配。
static Mat scaledTemplate(const Mat &tmpl, double scale, Size bounds, Pattern &pattern) {
    if (!isfinite(scale) || scale <= 0 || scale * tmpl.cols > bounds.width + 0.49 ||
        scale * tmpl.rows > bounds.height + 0.49 || scale * min(tmpl.cols, tmpl.rows) < MIN_TEMPLATE_SIDE - 0.49) return {};
    if (scale == 1) return tmpl;
    if (pattern) {
        pattern = resizedPattern(pattern, scale, Transform::Scale);
        return pattern->image;
    }
    Mat scaled;
    resize(tmpl, scaled, Size(), scale, scale, scale < 1 ? INTER_AREA : INTER_LINEAR);
    return scaled;
}

// 自动档逐级降低倍率以保留模板细节。速度档允许更粗的初筛。
static int sampleFor(int requested, int side) {
    int sample = requested == 0 ? (side >= 128 ? 4 : 2) : clamp(requested, 1, 16);
    while (sample > 1 && side / sample < MIN_TEMPLATE_SIDE) sample /= 2;
    return sample;
}

// 复核只在降采样误差范围内重新定位，保持各个候选相互独立。
static void verifyHits(const Mat &src, const Mat &tmpl, const Mat &mask, int radius,
                       double threshold, vector<MatchCandidate> &hits, int budget) {
    auto coarse = suppressOverlapping(std::move(hits), budget);
    hits.clear();
    Rect bounds(0, 0, src.cols, src.rows);
    for (const auto &hit : coarse) {
        Rect roi(hit.rect.x - radius, hit.rect.y - radius, tmpl.cols + 2 * radius, tmpl.rows + 2 * radius);
        roi &= bounds;
        vector<MatchCandidate> local;
        if (!matchOnce(src(roi), tmpl, mask, 1, hit.scale, 0, local) || local.empty()) continue;
        MatchCandidate best = local.front();
        best.rect += roi.tl();
        if (best.score >= threshold) hits.push_back(best);
    }
}

// 精确平方差只在整幅搜索均低于保守界限时直接判空。命中仍由原路径评分和打破同分。
static bool definitelyMissing(const Mat &src, const Pattern &pattern, int percent,
                              const std::function<bool()> &cancel = {}, bool lowPower = false) {
    const Mat &target = pattern->image;
    if (percent < 90 || percent >= 100 || target.total() > 16384 ||
        src.total() < 4096 || src.total() < target.total() * 4 ||
        (pattern->mask.empty() && !is_flat_template(target))) return false;
    auto data = templateCache.statistics(pattern);
    // 整数上限额外放宽一个百分点仅用于拒绝；边界窗口、慢场景都按原阈值完整复核。
    auto result = vision::scheduledSsd(src, target, pattern->mask, data->stats, percent - 1,
                                       lowPower ? 1 : 0, src.total() * 48, cancel);
    return !result.stopped && result.error == UINT64_MAX;
}

#ifndef NDEBUG
#include "vision-ssd-test.h"
#include "vision-schedule-test.h"
#include "vision-plane-test.h"
#include "vision-correlation-test.h"
#include "vision-integral-test.h"
#include "vision-bound-test.h"
#include "vision-strict-test.h"

// 仅对测试调用线程切换模板缓存，用同一构建隔离跨轮温度和调度差异。
static thread_local bool bypassTemplateCache = false;
extern "C" JNIEXPORT void JNICALL
Java_top_bogey_touch_1tool_utils_VisionBaselineDeviceTest_bypassCache(JNIEnv *, jclass, jboolean bypass) {
    bypassTemplateCache = bypass;
}

// 模板单项计时包含锁定像素、内容校验和缓存维护，矩阵逐项比对另算。
extern "C" JNIEXPORT jboolean JNICALL
Java_top_bogey_touch_1tool_utils_VisionBaselineDeviceTest_comparePattern(
        JNIEnv *env, jclass, jobject bitmap, jboolean reverse, jlongArray output) {
    Mat image, mask;
    Pattern pattern;
    jlong elapsed[4]{};
    for (int i = 0; i < 2; i++) {
        int index = reverse ? 1 - i : i;
        auto start = chrono::steady_clock::now();
        if (index == 0) image = bitmap_to_cv_mat_with_mask(env, bitmap, mask);
        else pattern = templateCache.read(env, bitmap);
        elapsed[index] = chrono::duration_cast<chrono::nanoseconds>(chrono::steady_clock::now() - start).count();
    }
    if (!pattern || pattern->mask.empty() != mask.empty()) return JNI_FALSE;
    elapsed[2] = (jlong) pattern->id;
    elapsed[3] = (jlong) templateCache.bytes();
    env->SetLongArrayRegion(output, 0, 4, elapsed);
    return norm(image, pattern->image, NORM_INF) == 0 &&
           (mask.empty() || norm(mask, pattern->mask, NORM_INF) == 0);
}

// 只向设备测试导出统计值，不暴露指针或位图引用。
extern "C" JNIEXPORT jdoubleArray JNICALL
Java_top_bogey_touch_1tool_utils_VisionEngineDeviceTest_templateStats(JNIEnv *env, jclass, jobject bitmap) {
    auto base = templateCache.read(env, bitmap);
    if (!base) return nullptr;
    auto data = templateCache.statistics(base);
    const auto &s = data->stats;
    jdouble values[16] = {(double) base->id, (double) data->id, (double) s.count, (double) s.spans.size()};
    for (int c = 0; c < 3; ++c) {
        values[4 + c] = (double) s.sum[c];
        values[7 + c] = (double) s.squares[c];
        values[10 + c] = s.mean[c];
        values[13 + c] = s.variance[c];
    }
    jdoubleArray out = env->NewDoubleArray(16);
    env->SetDoubleArrayRegion(out, 0, 16, values);
    return out;
}

// 对比整帧转换的实际工作量。像素校验在两个计时段之外执行。
extern "C" JNIEXPORT jboolean JNICALL
Java_top_bogey_touch_1tool_utils_VisionBaselineDeviceTest_compareFrame(
        JNIEnv *env, jclass, jobject bitmap, jint width, jint height, jboolean gray,
        jboolean reverse, jlongArray output) {
    Mat reference;
    FrameColors direct;
    jlong elapsed[2]{};
    for (int i = 0; i < 2; i++) {
        int index = reverse ? 1 - i : i;
        auto start = chrono::steady_clock::now();
        if (index == 0) {
            reference = readBitmapColors(env, bitmap);
            if (gray) cvtColor(reference, reference, COLOR_BGR2GRAY);
        } else if (!direct.read(env, bitmap, Rect(0, 0, width, height), gray)) {
            return JNI_FALSE;
        }
        elapsed[index] = chrono::duration_cast<chrono::nanoseconds>(chrono::steady_clock::now() - start).count();
    }
    env->SetLongArrayRegion(output, 0, 2, elapsed);
    return norm(reference, direct.colors, NORM_INF) == 0;
}

#endif
// 仅基准或预览显式请求时启动当前线程的时钟。
struct VisionTimings {
    bool active = false;
    chrono::steady_clock::time_point start;
    jlong ns[4]{};

    void split(int index) {
        if (!active) return;
        auto now = chrono::steady_clock::now();
        ns[index] += chrono::duration_cast<chrono::nanoseconds>(now - start).count();
        start = now;
    }
};
static thread_local VisionTimings timings;

// 空数组参数启动下一次搜索，传入四项数组取回模板、源图、搜索和复核时间。
extern "C" JNIEXPORT void JNICALL
Java_top_bogey_touch_1tool_vision_VisionEngine_profile(JNIEnv *env, jclass, jlongArray out) {
    if (!out) {
        timings = {};
        timings.active = true;
    } else {
        timings.active = false;
        if (env->GetArrayLength(out) >= 4) env->SetLongArrayRegion(out, 0, 4, timings.ns);
    }
}
#ifndef NDEBUG
extern "C" JNIEXPORT void JNICALL
Java_top_bogey_touch_1tool_utils_VisionBaselineDeviceTest_profile(JNIEnv *env, jclass cls, jlongArray out) {
    Java_top_bogey_touch_1tool_vision_VisionEngine_profile(env, cls, out);
}
#endif
#define VISION_SPLIT(i) timings.split(i)

// 每次调用独立持有缓存，灰度、边缘和金字塔均不跨截图复用。
static bool searchFrame(JNIEnv *env, jobject bitmap, jobject temp, jdoubleArray factors,
                        SearchOptions opt, vector<MatchCandidate> &hits) {
    if (timings.active) timings.start = chrono::steady_clock::now();
    bool direct = !opt.region.empty();
    Pattern pattern;
    Mat mask, tmpl;
    bool cacheable = direct && !opt.openCv;
#ifndef NDEBUG
    cacheable = cacheable && !bypassTemplateCache;
#endif
    if (cacheable) {
        pattern = templateCache.read(env, temp);
        if (!pattern) return false;
        tmpl = pattern->image;
        mask = pattern->mask;
    } else {
        tmpl = bitmap_to_cv_mat_with_mask(env, temp, mask);
    }
    VISION_SPLIT(0);
    if (tmpl.empty()) return false;
    FrameColors frame;
    auto shared = direct && !opt.openCv && vision::batch && !vision::batch->busy && vision::batch->select(env, bitmap, opt.region, opt.algorithm == 1)
                  ? vision::batch.get() : nullptr;
    vision::BatchUse batchUse(shared);
    if (direct && (!shared || shared->colors.empty())) {
        if (!frame.read(env, bitmap, opt.region, opt.algorithm == 1)) return false;
        if (shared) shared->colors = std::move(frame.colors);
    }
    Mat src = shared ? shared->colors : direct ? frame.colors : readBitmapColors(env, bitmap);
    VISION_SPLIT(1);
    if (src.empty()) return false;
    vector<double> scales(factors ? env->GetArrayLength(factors) : 0);
    if (scales.empty()) scales.push_back(1);
    else env->GetDoubleArrayRegion(factors, 0, (jsize) scales.size(), scales.data());

    int side = min(tmpl.cols, tmpl.rows);
    // 满分多目标不能只复核粗搜选中的局部候选，原尺寸均衡档也走完整的像素复核。
    if (pattern && opt.smart == 1 && opt.limit > 1 && opt.threshold == 1 && opt.algorithm == 0 &&
        mask.empty() && scales.size() == 1 && scales[0] == 1) {
        opt.smart = 3;
    }
    if (opt.smart) {
        bool detailed = mask.empty() && side >= 32 && !is_flat_template(tmpl);
        opt.sample = 1;
        opt.levels = 0;
        if (detailed && opt.smart != 3) {
            if (side >= 128) opt.levels = opt.smart == 2 ? 4 : 3;
            else opt.sample = opt.smart == 2 && side >= 64 ? 4 : 2;
            opt.review = opt.smart == 1;
        }
    }
    if (opt.algorithm == 1) {
        if (!direct) cvtColor(src, src, COLOR_BGR2GRAY);
        if (pattern) {
            pattern = templateCache.derive(pattern, Transform::Gray, 0, [&](PreparedTemplate &item) {
                cvtColor(tmpl, item.image, COLOR_BGR2GRAY);
                item.mask = mask;
            });
            tmpl = pattern->image;
        } else cvtColor(tmpl, tmpl, COLOR_BGR2GRAY);
    }
    int edgeLow = 0;
    if (opt.algorithm == 2 && mask.empty()) {
        edgeLow = opt.sensitivity == 1 ? 80 : opt.sensitivity == 3 ? 20 : 50;
        if (!opt.sensitivity && countNonZero(patternEdges(pattern, tmpl, edgeLow)) < 8) edgeLow = 20;
    }
    vector<Mat> localLevels;
    auto &levels = shared ? shared->levels : localLevels;
    levels.resize(clamp(opt.levels, 0, 4) + 1);
    levels[0] = src;
    int lastSample = -1;
    Mat sampled, edges;
    bool valid = false;
    bool probeEligible = pattern && opt.algorithm == 0 && opt.levels == 0 && opt.limit == 1 &&
            scales.size() == 1 && scales[0] == 1 && !opt.smart && opt.sample == 1 &&
            opt.threshold >= 0.90 && opt.threshold < 1.;
    bool usedSsd = false;
    // 只有发起请求的线程可以调用 Java，工作线程通过原子标志观察取消。
    bool probe = probeEligible && pattern->probeMiss.load(std::memory_order_relaxed);
    jmethodID cancelled = nullptr;
    if (opt.cancel && (scales.size() > 1 || probe)) {
        jclass type = env->GetObjectClass(opt.cancel);
        cancelled = env->GetMethodID(type, "getAsBoolean", "()Z");
        env->DeleteLocalRef(type);
        if (!cancelled) return false;
    }
    for (double scale : scales) {
        if (cancelled) {
            jboolean stop = env->CallBooleanMethod(opt.cancel, cancelled);
            if (env->ExceptionCheck() || stop) return false;
        }
        Pattern scaled = pattern;
        Mat target = scaledTemplate(tmpl, scale, src.size(), scaled);
        if (target.empty()) continue;
        Mat targetMask;
        if (!mask.empty()) {
            if (scaled) targetMask = scaled->mask;
            else resize(mask, targetMask, target.size(), 0, 0, INTER_NEAREST);
            if (!countNonZero(targetMask)) continue;
        }
        valid = true;
        int sample = opt.levels ? 1 : sampleFor(opt.sample, min(target.cols, target.rows));
        if (shared && probeEligible && target.total() <= 16384 && shared->constantSource() &&
            (!targetMask.empty() || is_flat_template(target)) &&
            shared->excluded(templateCache.statistics(scaled)->stats, int(std::lround(opt.threshold*100)))) {
            usedSsd = true;
            continue;
        }
        // 首次和连续命中走原路径。只在上次同模板平方差未命中时尝试提前排除。
        if (probe) {
            bool stopped = false;
            auto cancel = [&] {
                if (cancelled) {
                    jboolean stop = env->CallBooleanMethod(opt.cancel, cancelled);
                    stopped = env->ExceptionCheck() || stop;
                }
                return stopped;
            };
            if (definitelyMissing(src, scaled, (int) std::lround(opt.threshold * 100), cancel, opt.lowPower)) {
                usedSsd = true;
                continue;
            }
            if (stopped) return false;
        }
        int low = edgeLow;
        Mat small = target, smallMask = targetMask;
        Pattern reduced = scaled;
        if (sample > 1) {
            if (scaled) {
                reduced = resizedPattern(scaled, 1.0 / sample, Transform::Reduce);
                small = reduced->image;
                smallMask = reduced->mask;
            } else {
                resize(target, small, Size(), 1.0 / sample, 1.0 / sample, INTER_AREA);
                if (!targetMask.empty()) resize(targetMask, smallMask, small.size(), 0, 0, INTER_NEAREST);
            }
            if (!smallMask.empty() && !countNonZero(smallMask)) {
                reduced = scaled;
                small = target;
                smallMask = targetMask;
                sample = 1;
            }
        }
        if (low) {
            Mat outline = patternEdges(reduced, small, low);
            if (countNonZero(outline) < 4) low = 0;
            else small = outline;
        }
        bool fullScore = pattern && opt.threshold == 1 && opt.algorithm == 0 && opt.levels == 0 &&
                (opt.smart == 0 || opt.smart == 3) && opt.sample == 1 && sample == 1 &&
                scales.size() == 1 && scale == 1 && mask.empty();
        bool verify = opt.review && (sample > 1 || low);
        double threshold = verify ? max(0.01, opt.threshold - 0.12) : opt.threshold;
        vector<MatchCandidate> current;
        // 分层不可用时直接搜原图；有效粗搜未命中时仅智能均衡执行一次全图回退。
        bool searched = opt.levels > 0 && pyramidMatch(scaled, levels, target, targetMask, scale, low, opt.levels,
                threshold, max(16, opt.limit * 2), current);
        if (!searched || (current.empty() && opt.smart == 1)) {
            if (lastSample != sample) {
                sampled = src;
                if (sample > 1) {
                    if (shared && shared->sample == sample) sampled = shared->thumbnail;
                    else {
                        resize(src, sampled, Size(), 1.0 / sample, 1.0 / sample, INTER_AREA);
                        if (shared) {
                            shared->thumbnail = sampled;
                            shared->sample = sample;
                        }
                    }
                }
                edges.release();
                lastSample = sample;
            }
            if (low && edges.empty()) edges = edgesOf(sampled, low);
            double cutoff = opt.limit == 1 && !verify ? 0 : max(0.01, threshold);
            matchOnce(low ? edges : sampled, small, smallMask, sample, scale, cutoff, current,
                      verify ? max(8, opt.limit * 2) : opt.limit, probeEligible ? &usedSsd : nullptr,
                      fullScore && opt.limit > 1);
        }
        if (verify) {
            VISION_SPLIT(2);
            verifyHits(src, target, targetMask, sample, opt.threshold, current, max(8, opt.limit * 2));
            VISION_SPLIT(3);
        }
        if (opt.smart == 1 && sample > 1 && current.empty()) {
            matchOnce(src, target, targetMask, 1, scale, opt.limit == 1 ? 0 : max(0.01, opt.threshold), current);
        }
        // 原尺寸单目标的原始相关峰值偶尔稍低于 1，只有逐行完全相同才补回满分。
        if (fullScore && opt.limit == 1 && current.size() == 1 && current[0].score < 1 &&
            vision::identicalWindow(src, target, current[0].rect.tl())) current[0].score = 1;
        for (auto &hit : current) {
            if (hit.score < opt.threshold) continue;
            hit.rect &= Rect(0, 0, src.cols, src.rows);
            if (!hit.rect.empty()) hits.push_back(hit);
        }
    }
    if (valid && probeEligible) pattern->probeMiss.store(usedSsd && hits.empty(), std::memory_order_relaxed);
    hits = suppressOverlapping(std::move(hits), opt.limit);
    VISION_SPLIT(2);
    return valid;
}
#undef VISION_SPLIT

// 统一构造去重后的列表。只有新接口区分无可用模板与未命中。
static jobject searchList(JNIEnv *env, jobject bitmap, jobject temp, jdoubleArray scales,
                          const SearchOptions &options, bool reportInvalid) {
    vector<MatchCandidate> hits;
    if (!searchFrame(env, bitmap, temp, scales, options, hits) && reportInvalid) return nullptr;
    jclass listCls;
    jobject list = newMatchResultList(env, listCls);
    jmethodID add = env->GetMethodID(listCls, "add", "(Ljava/lang/Object;)Z");
    for (const auto &hit : hits) {
        Rect r = hit.rect;
        jobject item = createMatchResult(env, hit.score, r.x, r.y, r.width, r.height, hit.scale);
        env->CallBooleanMethod(list, add, item);
        env->DeleteLocalRef(item);
    }
    return list;
}

extern "C" JNIEXPORT jobject JNICALL
Java_top_bogey_touch_1tool_vision_OpenCvMatcher_nativeSearch(JNIEnv *env, jclass, jobject bitmap, jobject temp,
        jint similarity, jint sample, jdoubleArray scales, jint levels, jint algorithm, jint sensitivity,
        jboolean review, jint smart, jint limit, jobject cancel, jint x, jint y, jint width, jint height,
        jboolean openCv, jboolean lowPower) {
    if (width <= 0 || height <= 0) return nullptr;
    return searchList(env, bitmap, temp, scales, {sample, clamp(levels, 0, 4), algorithm, sensitivity,
            review != 0, smart, clamp(limit, 1, 100), clamp(similarity, 0, 100) / 100.0, cancel,
            Rect(x, y, width, height), openCv != 0, lowPower != 0}, true);
}

// 保留旧 JNI 入口，取图工具和已有调用方也使用相同的尺寸保护和边缘回退。
extern "C" JNIEXPORT jobject JNICALL
Java_top_bogey_touch_1tool_utils_DisplayUtil_nativeMatchTemplate(JNIEnv *env, jclass, jobject bitmap, jobject temp,
        jint sample, jdoubleArray scales, jboolean canny) {
    vector<MatchCandidate> hits;
    searchFrame(env, bitmap, temp, scales, {max(1, sample), 0, canny ? 2 : 0, 2, false, 0, 1, -1}, hits);
    if (hits.empty()) return createMatchResult(env, 0, 0, 0, 0, 0, 1.0f);
    const auto &best = hits.front();
    Rect r = best.rect;
    return createMatchResult(env, best.score, r.x, r.y, r.width, r.height, best.scale);
}

extern "C" JNIEXPORT jobject JNICALL
Java_top_bogey_touch_1tool_utils_DisplayUtil_nativeMatchAllTemplate(JNIEnv *env, jclass, jobject bitmap, jobject temp,
        jint similarity, jint sample, jdoubleArray scales, jboolean canny) {
    return searchList(env, bitmap, temp, scales, {max(1, sample), 0, canny ? 2 : 0, 2, false, 0, 100,
            clamp(similarity, 1, 100) / 100.0}, false);
}

extern "C" JNIEXPORT jobject JNICALL
Java_top_bogey_touch_1tool_utils_DisplayUtil_nativeMatchAllTemplatePyramid(JNIEnv *env, jclass, jobject bitmap, jobject temp,
        jint similarity, jdoubleArray scales, jboolean canny, jint levels) {
    return searchList(env, bitmap, temp, scales, {1, clamp(levels, 0, 4), canny ? 2 : 0, 2, false, 0, 100,
            clamp(similarity, 1, 100) / 100.0}, false);
}

// ---------------------------------------------------------------- 多点找色（B11）

// RGBA 按 RGB 三通道逐个比较，alpha 不参与找色。
static void colorMask(const Mat &rgba, int color, int tol, Mat &mask) {
    int r = (color >> 16) & 255, g = (color >> 8) & 255, b = color & 255;
    mask.create(rgba.size(), CV_8U);
    for (int y = 0; y < rgba.rows; ++y) {
        const uchar *row = rgba.ptr<uchar>(y);
        uchar *dst = mask.ptr<uchar>(y);
        int x = 0;
#if USE_NEON
        // 一次解交织 16 个像素，最大通道差等价于三通道分别落在容差区间。
        for (; x + 16 <= rgba.cols; x += 16) {
            uint8x16x4_t pixels = vld4q_u8(row + x * 4);
            uint8x16_t dr = vabdq_u8(pixels.val[0], vdupq_n_u8(r));
            uint8x16_t dg = vabdq_u8(pixels.val[1], vdupq_n_u8(g));
            uint8x16_t db = vabdq_u8(pixels.val[2], vdupq_n_u8(b));
            vst1q_u8(dst + x, vcleq_u8(vmaxq_u8(vmaxq_u8(dr, dg), db), vdupq_n_u8(tol)));
        }
#endif
        for (; x < rgba.cols; ++x) {
            const uchar *p = row + x * 4;
            dst[x] = abs(p[0] - r) <= tol && abs(p[1] - g) <= tol && abs(p[2] - b) <= tol ? 255 : 0;
        }
    }
}

// 首色稀疏时，偏移点沿用三通道平均绝对差（整数除法）。
static bool withinAverage(const Vec4b &pixel, int color, int tol) {
    return (abs(pixel[0] - ((color >> 16) & 255)) + abs(pixel[1] - ((color >> 8) & 255)) +
            abs(pixel[2] - (color & 255))) / 3 <= tol;
}

// 只搜索能容纳整组偏移的起点。首色密度仍在原图上统计，避免改变 4096 分界处的容差语义。
template<auto makeMask = colorMask>
static vector<Rect> findColorPattern(const Mat &src, const vector<int> &colors, const vector<int> &offsets,
                                     int tol, int cap) {
    int left = 0, top = 0, right = 0, bottom = 0;
    for (size_t i = 1; i < colors.size(); ++i) {
        int dx = offsets[2 * i - 2], dy = offsets[2 * i - 1];
        left = min(left, dx);
        top = min(top, dy);
        right = max(right, dx);
        bottom = max(bottom, dy);
    }
    if ((int64_t) right - left >= src.cols || (int64_t) bottom - top >= src.rows) return {};
    int width = right - left + 1, height = bottom - top + 1;
    Rect valid(-left, -top, src.cols - width + 1, src.rows - height + 1);

    Mat first;
    makeMask(src, colors.front(), tol, first);
    vector<Rect> hits;
    bool dense = colors.size() > 1 && countNonZero(first) > 4096;

    // 密集时按行块对齐偏移图像，省去每个点的整图仿射变换。逐通道合格也必然满足平均差。
    Mat next;
    for (int y = 0; y < valid.height; y += 64) {
        Rect strip(valid.x, valid.y + y, valid.width, min(64, valid.height - y));
        Mat candidates = first(strip);
        for (size_t i = 1; dense && i < colors.size(); ++i) {
            if (!countNonZero(candidates)) break;
            Point shift(offsets[2 * i - 2], offsets[2 * i - 1]);
            makeMask(src(strip + shift), colors[i], tol, next);
            bitwise_and(candidates, next, candidates);
        }
        for (int row = 0; row < candidates.rows; ++row) {
            const uchar *data = candidates.ptr<uchar>(row);
            // 跳过连续空白，稀疏首色仅对实际命中点读取偏移像素。
            for (int x = 0; x < candidates.cols; ++x) {
                auto hit = static_cast<const uchar *>(memchr(data + x, 255, candidates.cols - x));
                if (!hit) break;
                x = (int) (hit - data);
                bool matched = true;
                for (size_t i = 1; !dense && i < colors.size(); ++i) {
                    int px = strip.x + x + offsets[2 * i - 2];
                    int py = strip.y + row + offsets[2 * i - 1];
                    if (!withinAverage(src.at<Vec4b>(py, px), colors[i], tol)) {
                        matched = false;
                        break;
                    }
                }
                if (!matched) continue;
                hits.emplace_back(x, y + row, width, height);
                if (hits.size() >= cap) return hits;
            }
        }
    }
    return hits;
}

#ifndef NDEBUG
#include "vision-features-test.h"

// 使用相同的多点搜索，仅替换生成候选掩码的行内核。
static void kernelColorMask(const Mat &rgba, int color, int tol, Mat &mask) {
    mask.create(rgba.size(), CV_8U);
    for (int y = 0; y < rgba.rows; ++y)
        vision::colorRow(rgba.ptr<uchar>(y), mask.ptr<uchar>(y), rgba.cols,
                         color >> 16, color >> 8, color, tol);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_top_bogey_touch_1tool_utils_VisionBaselineDeviceTest_compareMulti(
        JNIEnv *env, jclass, jobject bitmap, jboolean reverse, jlongArray output) {
    LockedRgba pixels(env, bitmap);
    if (pixels.view().empty()) return JNI_FALSE;
    vector<int> colors{0xffffff, 0xff, 0xff0000}, offsets{4, 6, 32, 27};
    jlong times[2]{};
    vector<Rect> hits[2];
    for (int i = 0; i < 2; ++i) {
        int k = reverse ? 1 - i : i;
        auto start = chrono::steady_clock::now();
        hits[k] = k ? findColorPattern<kernelColorMask>(pixels.view(), colors, offsets, 10, 100)
                    : findColorPattern(pixels.view(), colors, offsets, 10, 100);
        times[k] = chrono::duration_cast<chrono::nanoseconds>(chrono::steady_clock::now() - start).count();
    }
    env->SetLongArrayRegion(output, 0, 2, times);
    return hits[0] == hits[1] && !hits[0].empty();
}
#endif

extern "C" JNIEXPORT jobject JNICALL
Java_top_bogey_touch_1tool_utils_DisplayUtil_nativeFindMultiColors(JNIEnv *env, jclass clazz, jobject bitmap, jintArray colors, jintArray offsets, jint threshold, jint limit) {
    jclass listCls;
    jobject listObj = newMatchResultList(env, listCls);
    if (!colors || !offsets) return listObj;
    int count = env->GetArrayLength(colors);
    if (count <= 0 || count - 1 > env->GetArrayLength(offsets) / 2) return listObj;
    vector<int> colorData = jintarray_to_int_vector(env, colors);
    vector<int> offsetData = jintarray_to_int_vector(env, offsets);
    vector<Rect> hits;
    {
        LockedRgba locked(env, bitmap);
        if (locked.view().empty()) return listObj;
        hits = findColorPattern(locked.view(), colorData, offsetData, clamp(threshold, 0, 255), limit <= 0 ? 200 : limit);
    }
    jmethodID listAdd = env->GetMethodID(listCls, "add", "(Ljava/lang/Object;)Z");
    for (const Rect &rect : hits) {
        jobject object = createMatchResult(env, 1.0, rect.x, rect.y, rect.width, rect.height, 1.0f);
        env->CallBooleanMethod(listObj, listAdd, object);
        env->DeleteLocalRef(object);
    }
    return listObj;
}

static float calculateBoxScore(const vector<Point> &contour, const Mat &probMap, const Mat &binary) {
    float min_x = contour[0].x, max_x = contour[0].x;
    float min_y = contour[0].y, max_y = contour[0].y;
    for (const auto &pt: contour) {
        min_x = min(min_x, static_cast<float>(pt.x));
        max_x = max(max_x, static_cast<float>(pt.x));
        min_y = min(min_y, static_cast<float>(pt.y));
        max_y = max(max_y, static_cast<float>(pt.y));
    }

    int x_start = max(0, static_cast<int>(min_x));
    int x_end = min(probMap.cols - 1, static_cast<int>(max_x));
    int y_start = max(0, static_cast<int>(min_y));
    int y_end = min(probMap.rows - 1, static_cast<int>(max_y));

    float box_score = 0.0f;
    int count = 0;
    for (int py = y_start; py <= y_end; ++py) {
        const float *prob_ptr = probMap.ptr<float>(py);
        const uchar *bin_ptr = binary.ptr<uchar>(py);
        for (int px = x_start; px <= x_end; ++px) {
            if (bin_ptr[px] > 0) {
                box_score += prob_ptr[px];
                ++count;
            }
        }
    }

    return (count > 0) ? (box_score / count) : 0.0f;
}

#ifdef USE_NEON

static void ArgmaxNeon8(const float *__restrict__ data, int size, int &max_idx, float &max_val) {
    if (size < 16) {
        max_idx = 0;
        max_val = data[0];
        for (int i = 1; i < size; ++i) {
            if (data[i] > max_val) {
                max_val = data[i];
                max_idx = i;
            }
        }
        return;
    }

    float32x4_t v_max = vld1q_f32(data);
    int32x4_t v_idx = {0, 1, 2, 3};
    int32x4_t v_max_idx = v_idx;
    const int32x4_t v_four = vdupq_n_s32(4);

    int i = 4;
    for (; i + 4 <= size; i += 4) {
        float32x4_t v_curr = vld1q_f32(data + i);
        v_idx = vaddq_s32(v_idx, v_four);

        uint32x4_t cmp = vcgtq_f32(v_curr, v_max);
        v_max = vbslq_f32(cmp, v_curr, v_max);
        v_max_idx = vbslq_s32(cmp, v_idx, v_max_idx);
    }

    float max_vals[4];
    int32_t max_idxs[4];
    vst1q_f32(max_vals, v_max);
    vst1q_s32(max_idxs, v_max_idx);

    max_val = max_vals[0];
    max_idx = max_idxs[0];
    for (int j = 1; j < 4; ++j) {
        if (max_vals[j] > max_val) {
            max_val = max_vals[j];
            max_idx = max_idxs[j];
        }
    }

    for (; i < size; ++i) {
        if (data[i] > max_val) {
            max_val = data[i];
            max_idx = i;
        }
    }
}

#endif

struct OcrRecInput {
    vector<float> input;
    int index;
    float x;
    float y;
    int left;
    int top;
    int right;
    int bottom;
};

extern "C" JNIEXPORT jobject JNICALL
Java_top_bogey_touch_1tool_utils_DisplayUtil_nativeMatchColor(JNIEnv *env, jclass clazz, jobject bitmap, jintArray rgb, jint similarity) {
    // RGB2HSV 直接接收四通道输入并忽略 alpha。
    Mat src = readBitmapColors(env, bitmap, COLOR_RGB2HSV);

    jclass listCls = env->FindClass("java/util/ArrayList");
    jmethodID listInit = env->GetMethodID(listCls, "<init>", "()V");
    jobject listObj = env->NewObject(listCls, listInit);

    if (src.empty()) return listObj;

    Mat blurred;
    GaussianBlur(src, blurred, Size(5, 5), 0);
    src = std::move(blurred);

    jint *rgbColor = env->GetIntArrayElements(rgb, JNI_FALSE);
    Mat bgr = Mat(1, 1, CV_8UC3, Vec3b(rgbColor[2], rgbColor[1], rgbColor[0]));
    Mat hsv;
    cvtColor(bgr, hsv, COLOR_BGR2HSV);
    Vec3b hsvColor = hsv.at<Vec3b>(0, 0);

    int similar = clamp(100, 1, similarity);
    double diff = 1 - (similar / 100.0);

    double tolH = 180 * diff;
    double tolSV = 255 * diff;

    double lowH = hsvColor[0] - tolH;
    double highH = hsvColor[0] + tolH;
    double lowS = max(0.0, hsvColor[1] - tolSV);
    double highS = min(255.0, hsvColor[1] + tolSV);
    double lowV = max(0.0, hsvColor[2] - tolSV);
    double highV = min(255.0, hsvColor[2] + tolSV);

    // 主色相区间直接写入掩码，跨零点时再合并环绕部分。
    Mat mask;
    inRange(src, Scalar(max(0.0, lowH), lowS, lowV), Scalar(min(180.0, highH), highS, highV), mask);
    if (lowH < 0 || highH > 180) {
        Mat extra;
        double start = lowH < 0 ? 180 + lowH : 0;
        double end = lowH < 0 ? 180 : highH - 180;
        inRange(src, Scalar(start, lowS, lowV), Scalar(end, highS, highV), extra);
        bitwise_or(mask, extra, mask);
    }

    Mat kernel = getStructuringElement(MORPH_RECT, Size(3, 3));
    morphologyEx(mask, mask, MORPH_OPEN, kernel);

    vector<vector<Point> > contours;
    findContours(mask, contours, RETR_EXTERNAL, CHAIN_APPROX_SIMPLE);

    jmethodID listAdd = env->GetMethodID(listCls, "add", "(Ljava/lang/Object;)Z");

    for (auto &contour: contours) {
        double area = contourArea(contour);
        if (area > 100) {
            Rect r = boundingRect(contour);
            jobject item = createMatchResult(env, area, r.x, r.y, r.width, r.height);
            env->CallBooleanMethod(listObj, listAdd, item);
            env->DeleteLocalRef(item);
        }
    }

    src.release();
    env->ReleaseIntArrayElements(rgb, rgbColor, 0);
    return listObj;
}

extern "C"
JNIEXPORT jobjectArray JNICALL
Java_top_bogey_touch_1tool_bean_save_model_OcrModel_detPostProcess(JNIEnv *env, jclass clazz, jobject bitmap, jfloatArray prob_map, jint width, jint height, jintArray widths, jfloatArray letter_box_info, jfloat det_threshold, jfloat box_score, jfloat unclip_ratio) {

    Mat src = bitmap_to_cv_mat(env, bitmap, COLOR_RGBA2RGB);

    vector<int> padWidths = jintarray_to_int_vector(env, widths);
    vector<float> letterBoxInfo = jfloatarray_to_float_vector(env, letter_box_info);

    // 参数由 OcrModelConfig 传入，调用方已兜底默认值（0.1 / 0.3 / 1.5）
    float binaryThreshold = det_threshold > 0 ? det_threshold : 0.1f;
    float minBoxScore = box_score > 0 ? box_score : 0.3f;
    float unclip = unclip_ratio > 0 ? unclip_ratio : 1.5f;

    jfloat *probMapPtr = env->GetFloatArrayElements(prob_map, JNI_FALSE);
    Mat probMap(height, width, CV_32FC1, probMapPtr);

    // 检测结果归一化
    double minVal, maxVal;
    minMaxLoc(probMap, &minVal, &maxVal);
    if (minVal < -0.5 || maxVal > 1.5) {
        exp(-probMap, probMap);
        probMap = 1.0 / (1.0 + probMap);
    }

    // 二值化
    Mat binary;
    threshold(probMap, binary, binaryThreshold, 255, THRESH_BINARY);
    binary.convertTo(binary, CV_8U);

    // 获取外接矩形
    vector<vector<Point>> contours;
    findContours(binary, contours, RETR_EXTERNAL, CHAIN_APPROX_SIMPLE);

    vector<OcrRecInput> inputs;
    // 筛选
    for (auto &contour: contours) {
        if (contour.size() < 4 || contourArea(contour) < 4) continue;

        RotatedRect box = minAreaRect(contour);
        if (box.size.width < 1 || box.size.height < 1) continue;

        float score = calculateBoxScore(contour, probMap, binary);
        if (score < minBoxScore) continue;

        // unclip
        float area = box.size.width * box.size.height;
        float perimeter = 2 * (box.size.width + box.size.height);
        if (perimeter > 1e-6f) {
            float distance = area * unclip / perimeter;
            box.size.width += distance * 2.f;
            box.size.height += distance * 2.f;
        }

        box.center.x = (box.center.x - letterBoxInfo[1]) / letterBoxInfo[0];
        box.center.y = (box.center.y - letterBoxInfo[2]) / letterBoxInfo[0];
        box.size.width = box.size.width / letterBoxInfo[0];
        box.size.height = box.size.height / letterBoxInfo[0];
        if (box.size.width * box.size.height < 50) continue;
        LOGD("detPostProcess", "box: %.2f %.2f %.2f %.2f", box.center.x, box.center.y, box.size.width, box.size.height);

        Rect boundRect = box.boundingRect();
        int left = boundRect.x;
        int top = boundRect.y;
        int right = boundRect.x + boundRect.width;
        int bottom = boundRect.y + boundRect.height;
        LOGD("detPostProcess", "box: %d, %d, %d, %d", left, top, right, bottom);

        Point2f pts[4];
        box.points(pts);
        Point2f tl, tr, br, bl;

        sort(pts, pts + 4, [](const Point2f &a, const Point2f &b) {
            return a.y < b.y;
        });
        if (pts[0].x < pts[1].x) {
            tl = pts[0];
            tr = pts[1];
        } else {
            tl = pts[1];
            tr = pts[0];
        }

        if (pts[2].x < pts[3].x) {
            bl = pts[2];
            br = pts[3];
        } else {
            bl = pts[3];
            br = pts[2];
        }
        pts[0] = tl;
        pts[1] = tr;
        pts[2] = br;
        pts[3] = bl;

        float w = (norm(tr - tl) + norm(br - bl)) * 0.5f;
        float h = (norm(bl - tl) + norm(br - tr)) * 0.5f;

        int maxWidth = padWidths[padWidths.size() - 1];

        int cropHeight = 48;
        int cropWidth = clamp(static_cast<int>(w * cropHeight / h), 1, maxWidth);
        LOGD("detPostProcess", "cropWidth: %d, cropHeight: %d", cropWidth, cropHeight);

        Point2f dst[4] = {
                Point2f(0, 0),
                Point2f(cropWidth - 1, 0),
                Point2f(cropWidth - 1, cropHeight - 1),
                Point2f(0, cropHeight - 1)
        };
        Mat M = getPerspectiveTransform(pts, dst);

        Mat crop;
        warpPerspective(src, crop, M, Size(cropWidth, cropHeight), INTER_LINEAR, BORDER_REPLICATE);

        int index = padWidths.size() - 1;
        for (int i = 0; i < padWidths.size(); ++i) {
            if (cropWidth <= padWidths[i]) {
                index = i;
                break;
            }
        }
        int realWidth = padWidths[index];
        if (realWidth < cropWidth) continue;

        Mat pad(cropHeight, realWidth, CV_32FC3, Scalar(0, 0, 0));
        crop.convertTo(pad(Rect(0, 0, crop.cols, crop.rows)), CV_32FC3, 1.0 / 255);

        vector<float> input(realWidth * cropHeight * 3);
        memcpy(input.data(), pad.data, input.size() * sizeof(float));
        inputs.push_back({std::move(input), index, box.center.x, box.center.y, left, top, right, bottom});
    }

    jclass inputCls = env->FindClass("top/bogey/touch_tool/bean/save/model/OcrRecInput");
    jmethodID ctor = env->GetMethodID(inputCls, "<init>", "([FIFFIIII)V");

    jobjectArray result = env->NewObjectArray(inputs.size(), inputCls, nullptr);

    for (int i = 0; i < inputs.size(); ++i) {
        OcrRecInput &input = inputs[i];

        jfloatArray inputData = cpp_array_to_jfloatarray(env, input.input.data(), input.input.size());
        jobject item = env->NewObject(inputCls, ctor, inputData, input.index, input.x, input.y, input.left, input.top, input.right, input.bottom);
        env->SetObjectArrayElement(result, i, item);

        env->DeleteLocalRef(item);
        env->DeleteLocalRef(inputData);
    }

    env->ReleaseFloatArrayElements(prob_map, probMapPtr, JNI_ABORT);
    return result;
}

extern "C"
JNIEXPORT jobject JNICALL
Java_top_bogey_touch_1tool_bean_save_model_OcrModel_recPostProcess(JNIEnv *env, jclass clazz, jfloatArray output, jint num_classes, jint time_step) {
    vector<float> logits = jfloatarray_to_float_vector(env, output);
    float *logits_ptr = logits.data();

    vector<int> indices;

    float total_confidence = 0.0f;
    int char_count = 0;
    int prev_index = 0;

    for (int t = 0; t < time_step; ++t) {
        const float *step_logits = logits_ptr + t * num_classes;

        if (t + 1 < time_step) {
            __builtin_prefetch(logits_ptr + (t + 1) * num_classes, 0, 0);
        }

        int max_index = 0;
        float max_value = 0.0f;

#if USE_NEON
        ArgmaxNeon8(step_logits, num_classes, max_index, max_value);
#else
        max_value = step_logits[0];
        for (int c = 1; c < num_classes; ++c) {
            if (step_logits[c] > max_value) {
                max_value = step_logits[c];
                max_index = c;
            }
        }
#endif

        if (max_index == 0 || max_index == prev_index) {
            prev_index = max_index;
            continue;
        }
        prev_index = max_index;

        const int dict_idx = max_index - 1;
        if (dict_idx >= 0 && dict_idx < num_classes) {
            indices.push_back(dict_idx);
            total_confidence += max_value;
            ++char_count;
        }
    }

    float confidence = (char_count > 0) ? (total_confidence / char_count) : 0.0f;

    jclass outputCls = env->FindClass("top/bogey/touch_tool/bean/save/model/OcrRecOutput");
    jmethodID ctor = env->GetMethodID(outputCls, "<init>", "([IF)V");
    jintArray indicesArray = cpp_array_to_jintarray(env, indices.data(), indices.size());
    jobject result = env->NewObject(outputCls, ctor, indicesArray, confidence);
    env->DeleteLocalRef(indicesArray);
    return result;
}

#endif
