package top.bogey.touch_tool.utils.screen;

import android.graphics.Bitmap;
import android.graphics.Rect;

// 像素级画面变化检测（C2）：
//  - 网格亮度比较（12×24 格、每格 4×4 点平均亮度）判断「画面变了/换页」；
//  - 追加 dHash 感知哈希：同构不同色（轮播广告、主题变色）也能判为变化；
//  - 允许传入 ROI，只在区域内比较；变化格阈值由卡内可调。
public final class FrameMath {
    public static final int GRID_COLUMNS = 12;
    public static final int GRID_ROWS = 24;
    public static final int SAMPLES = 4;
    public static final int CELL_DIFF = 12;
    public static final int CHANGED_CELLS = 3;
    // dHash 尺寸：9×8 个采样点 → 8×8 位
    public static final int HASH_COLUMNS = 9;
    public static final int HASH_ROWS = 8;
    // dHash 汉明距离达到该值才算变化（太小会被压缩噪声触发）
    public static final int HASH_CHANGED = 4;

    private FrameMath() {
    }

    public static final class Result {
        public final boolean changed;
        public final boolean pageChanged;
        public final int changedCells;
        public final int totalCells;
        public final float ratio;
        public final int hashDistance;
        public final boolean hashChanged;

        Result(boolean changed, boolean pageChanged, int changedCells, int totalCells,
               int hashDistance, boolean hashChanged) {
            this.changed = changed;
            this.pageChanged = pageChanged;
            this.changedCells = changedCells;
            this.totalCells = totalCells;
            this.ratio = totalCells <= 0 ? 0 : (float) changedCells / totalCells;
            this.hashDistance = hashDistance;
            this.hashChanged = hashChanged;
        }
    }

    public static Result compare(Bitmap before, Bitmap after) {
        return compare(before, after, null, CHANGED_CELLS, HASH_CHANGED);
    }

    // ROI 为 null/空表示整屏；changedThreshold 是「至少多少格变化」的阈值
    public static Result compare(Bitmap before, Bitmap after, Rect roi,
                                 int changedThreshold, int hashThreshold) {
        if (before == null || after == null || before.isRecycled() || after.isRecycled()
                || before.getWidth() <= 0 || after.getWidth() <= 0) {
            return new Result(false, false, 0, 0, 0, false);
        }
        Rect area = normalizeRoi(before, roi);
        int changed = 0;
        int total = GRID_COLUMNS * GRID_ROWS;
        for (int row = 0; row < GRID_ROWS; row++) {
            for (int column = 0; column < GRID_COLUMNS; column++) {
                double beforeLum = cellLuminance(before, area, column, row);
                double afterLum = cellLuminance(after, area, column, row);
                if (Math.abs(beforeLum - afterLum) >= CELL_DIFF) changed++;
            }
        }
        long beforeHash = dHash(before, area);
        long afterHash = dHash(after, area);
        int distance = Long.bitCount(beforeHash ^ afterHash);
        boolean hashChanged = hashThreshold > 0 && distance >= hashThreshold;
        boolean gridChanged = changed >= Math.max(1, changedThreshold);
        boolean pageChanged = changed >= Math.ceil(total * 0.25);
        return new Result(gridChanged || hashChanged, pageChanged, changed, total, distance, hashChanged);
    }

    // 纯计数判定：便于单测
    public static Result ofCounts(int changedCells, int totalCells) {
        int changed = Math.max(0, changedCells);
        int total = Math.max(0, totalCells);
        boolean pageChanged = total > 0 && changed >= Math.ceil(total * 0.25);
        return new Result(changed >= CHANGED_CELLS, pageChanged, changed, total, 0, false);
    }

    // 感知哈希：9×8 采样点做横向差分，得到 64 位指纹（亮度级，能反映整体色调变化）
    public static long dHash(Bitmap bitmap, Rect roi) {
        if (bitmap == null || bitmap.isRecycled()) return 0;
        Rect area = normalizeRoi(bitmap, roi);
        long hash = 0;
        int bit = 0;
        for (int row = 0; row < HASH_ROWS; row++) {
            double previous = 0;
            for (int column = 0; column < HASH_COLUMNS; column++) {
                int x = area.left + (int) ((column + 0.5) * area.width() / HASH_COLUMNS);
                int y = area.top + (int) ((row + 0.5) * area.height() / HASH_ROWS);
                x = Math.max(0, Math.min(bitmap.getWidth() - 1, x));
                y = Math.max(0, Math.min(bitmap.getHeight() - 1, y));
                double luminance = luminance(bitmap.getPixel(x, y));
                if (column > 0) {
                    if (luminance > previous) hash |= (1L << bit);
                    bit++;
                }
                previous = luminance;
            }
        }
        return hash;
    }

    public static int hammingDistance(long left, long right) {
        return Long.bitCount(left ^ right);
    }

    // 点击位置 5×5 点，至少 2 点变化才算这里变了（排除光标闪烁）
    public static boolean regionChanged(Bitmap before, Bitmap after, int x, int y, int radius) {
        if (before == null || after == null || before.isRecycled() || after.isRecycled()) return false;
        int points = 0;
        for (int dy = -2; dy <= 2; dy++) {
            for (int dx = -2; dx <= 2; dx++) {
                int px = x + dx * Math.max(1, radius / 2);
                int py = y + dy * Math.max(1, radius / 2);
                if (px < 0 || py < 0 || px >= before.getWidth() || py >= before.getHeight()) continue;
                if (px >= after.getWidth() || py >= after.getHeight()) continue;
                if (Math.abs(luminance(before.getPixel(px, py)) - luminance(after.getPixel(px, py))) >= CELL_DIFF) {
                    points++;
                }
            }
        }
        return points >= 2;
    }

    private static Rect normalizeRoi(Bitmap bitmap, Rect roi) {
        Rect full = new Rect(0, 0, bitmap.getWidth(), bitmap.getHeight());
        if (roi == null || roi.isEmpty()) return full;
        Rect area = new Rect(roi);
        if (!area.intersect(full)) return full;
        return area;
    }

    private static double cellLuminance(Bitmap bitmap, Rect area, int column, int row) {
        double sum = 0;
        int count = 0;
        for (int sy = 0; sy < SAMPLES; sy++) {
            for (int sx = 0; sx < SAMPLES; sx++) {
                int x = area.left + (int) ((column + (sx + 0.5) / SAMPLES) * area.width() / GRID_COLUMNS);
                int y = area.top + (int) ((row + (sy + 0.5) / SAMPLES) * area.height() / GRID_ROWS);
                x = Math.max(0, Math.min(bitmap.getWidth() - 1, x));
                y = Math.max(0, Math.min(bitmap.getHeight() - 1, y));
                sum += luminance(bitmap.getPixel(x, y));
                count++;
            }
        }
        return count == 0 ? 0 : sum / count;
    }

    private static double luminance(int color) {
        return ((color >> 16 & 0xFF) * 0.299 + (color >> 8 & 0xFF) * 0.587 + (color & 0xFF) * 0.114);
    }
}
