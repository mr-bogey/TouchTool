#pragma once

#include "vision-correlation.h"

namespace vision {

// 分区积分表。单个区块受 8 MiB 限制，通道和可用 uint32，三通道平方和需要 uint64。
class Integral {
    struct Cell {
        uint32_t sum[3]{};
        uint64_t squares = 0;
    };
    std::vector<Cell> cells;
    int stride = 0;
public:
    static constexpr size_t capacity = 8 * 1024 * 1024;

    // 最大分区高度含与下一窗口重叠的模板边缘，空间不足时交给原路径。
    static int maxHeight(int width) {
        if (width < 1) return 0;
        return std::max(0, int(capacity / sizeof(Cell) / (size_t(width)+1)) - 1);
    }

    size_t bytes() const { return cells.capacity() * sizeof(Cell); }

    // 首行首列固定为零。块内所有窗口和模板共享同一张表。
    bool build(const cv::Mat &src) {
        if (src.empty() || src.type() != CV_8UC3 || src.rows > maxHeight(src.cols)) return false;
        stride = src.cols + 1;
        size_t n = size_t(src.rows + 1) * stride;
        if (cells.capacity() < n) std::vector<Cell>(n).swap(cells);
        else cells.resize(n);
        std::fill_n(cells.data(), stride, Cell{});
        for (int y = 0; y < src.rows; ++y) {
            const auto *row = src.ptr(y);
            auto *prev = cells.data() + y * stride;
            auto *line = prev + stride;
            line[0] = {};
            Cell acc{};
            for (int x = 1; x < stride; ++x) {
                for (int c = 0; c < 3; ++c) {
                    unsigned value = row[3*(x-1) + c];
                    acc.sum[c] += value;
                    acc.squares += value * value;
                    line[x].sum[c] = prev[x].sum[c] + acc.sum[c];
                }
                line[x].squares = prev[x].squares + acc.squares;
            }
        }
        return true;
    }

    // 坐标相对分区，调用方只查询完整落在分区里的矩形。
    WindowMoments query(int x, int y, int width, int height) const {
        const Cell *top = cells.data() + stride * y + x;
        const Cell *bottom = top + stride * height;
        WindowMoments out;
        for (int c = 0; c < 3; ++c)
            out.sum[c] = (bottom[width].sum[c] - bottom[0].sum[c]) - (top[width].sum[c] - top[0].sum[c]);
        out.squares = (bottom[width].squares - bottom[0].squares) - (top[width].squares - top[0].squares);
        return out;
    }
};

// 按窗口起点分区，来源图像多读模板尺寸减一的边缘。全图坐标与区内坐标分开传递。
template<typename Visit>
inline bool visitTiles(const cv::Mat &src, cv::Size templateSize, Integral &table, Visit visit) {
    if (templateSize.empty() || templateSize.width > src.cols || templateSize.height > src.rows) return false;
    int cols = src.cols - templateSize.width + 1, rows = src.rows - templateSize.height + 1;
    int width = std::min(src.cols, std::max(512, templateSize.width));
    while (width > templateSize.width && Integral::maxHeight(width) < templateSize.height * 2)
        width = std::max(templateSize.width, width / 2);
    int nx = width - templateSize.width + 1;
    int ny = Integral::maxHeight(width) - templateSize.height + 1;
    // 模板过大时重叠代价过高，拒绝逐列重建。
    if (ny <= 0 || (nx < width/4 && cols > nx) ||
        (ny < templateSize.height/3 && rows > ny)) return false;
    for (int y = 0; y < rows; y += ny) for (int x = 0; x < cols; x += nx) {
        cv::Rect bounds(x, y, std::min(nx, cols-x), std::min(ny, rows-y));
        auto tile = src(cv::Rect(x, y, bounds.width + templateSize.width - 1, bounds.height + templateSize.height - 1));
        if (!table.build(tile)) return false;
        visit(bounds, tile, table);
    }
    return true;
}
}
