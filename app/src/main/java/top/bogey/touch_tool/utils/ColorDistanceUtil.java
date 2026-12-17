package top.bogey.touch_tool.utils;

// 颜色距离算法集：统一「距离 ≤ 阈值（0–255）」语义。
// 纯 Java 实现（自带 HSV 转换与 OkLab 计算），便于 JVM 单测，不依赖 android.graphics.Color。
public class ColorDistanceUtil {
    // 与 R.array.color_distance_type 逐位对应
    public final static int TYPE_EQUAL = 0;
    public final static int TYPE_DIFF = 1;
    public final static int TYPE_RGB = 2;
    public final static int TYPE_RGB_PLUS = 3;
    public final static int TYPE_HUE = 4;
    public final static int TYPE_HUE_SAT = 5;
    public final static int TYPE_OKLAB = 6;

    // sRGB → 线性光 的 256 项查找表，OkLab 计算前查表，避免逐次 pow
    private final static double[] LINEAR = new double[256];
    // sRGB 色域内 OkLab 距离的上界，用于把感知距离映射到 0–255
    private final static double OKLAB_MAX = 0.75;

    static {
        for (int i = 0; i < 256; i++) {
            double value = i / 255.0;
            LINEAR[i] = value <= 0.04045 ? value / 12.92 : Math.pow((value + 0.055) / 1.055, 2.4);
        }
    }

    private ColorDistanceUtil() {
    }

    // 两种颜色的距离，范围 0–255
    public static double distance(int type, int colorA, int colorB) {
        int ar = (colorA >> 16) & 0xFF, ag = (colorA >> 8) & 0xFF, ab = colorA & 0xFF;
        int br = (colorB >> 16) & 0xFF, bg = (colorB >> 8) & 0xFF, bb = colorB & 0xFF;
        int dr = Math.abs(ar - br), dg = Math.abs(ag - bg), db = Math.abs(ab - bb);

        return switch (type) {
            case TYPE_DIFF -> Math.max(dr, Math.max(dg, db));
            case TYPE_RGB -> Math.sqrt((dr * dr + dg * dg + db * db) / 3.0);
            // 人眼对绿最敏感：R:G:B = 2:4:3 加权平均
            case TYPE_RGB_PLUS -> (2.0 * dr + 4.0 * dg + 3.0 * db) / 9.0;
            case TYPE_HUE -> hueDistance(ar, ag, ab, br, bg, bb);
            case TYPE_HUE_SAT -> {
                double hue = hueDistance(ar, ag, ab, br, bg, bb);
                double satA = saturation(ar, ag, ab), satB = saturation(br, bg, bb);
                double satDistance = Math.abs(satA - satB) * 255.0;
                yield 0.7 * hue + 0.3 * satDistance;
            }
            case TYPE_OKLAB -> oklabDistance(ar, ag, ab, br, bg, bb);
            case TYPE_EQUAL -> ar == br && ag == bg && ab == bb ? 0 : 255;
            default -> 0;
        };
    }

    // 统一判定：距离不超过阈值即视为相等
    public static boolean matches(int type, int colorA, int colorB, double threshold) {
        return distance(type, colorA, colorB) <= Math.max(threshold, 0);
    }

    // 色相角差（0–180）映射到 0–255；任一方为灰阶时退回通道差值
    private static double hueDistance(int ar, int ag, int ab, int br, int bg, int bb) {
        double maxA = Math.max(ar, Math.max(ag, ab));
        double minA = Math.min(ar, Math.min(ag, ab));
        double maxB = Math.max(br, Math.max(bg, bb));
        double minB = Math.min(br, Math.min(bg, bb));
        if (maxA == minA || maxB == minB) {
            return Math.max(Math.abs(ar - br), Math.max(Math.abs(ag - bg), Math.abs(ab - bb)));
        }
        double hueA = hue(ar, ag, ab, maxA, minA);
        double hueB = hue(br, bg, bb, maxB, minB);
        double diff = Math.abs(hueA - hueB);
        if (diff > 180) diff = 360 - diff;
        return diff / 180.0 * 255.0;
    }

    // 色相角 0–360
    private static double hue(double r, double g, double b, double max, double min) {
        double delta = max - min;
        double hue;
        if (max == r) hue = 60 * (((g - b) / delta) % 6);
        else if (max == g) hue = 60 * (((b - r) / delta) + 2);
        else hue = 60 * (((r - g) / delta) + 4);
        return hue < 0 ? hue + 360 : hue;
    }

    // 饱和度 0–1（HSV 定义）
    private static double saturation(int r, int g, int b) {
        double max = Math.max(r, Math.max(g, b));
        double min = Math.min(r, Math.min(g, b));
        return max == 0 ? 0 : (max - min) / max;
    }

    // OkLab 感知距离：先转线性光，再按 Ottosson 公式转 Lab，最后取欧氏距离并归一化到 0–255
    private static double oklabDistance(int ar, int ag, int ab, int br, int bg, int bb) {
        double[] labA = toOkLab(ar, ag, ab);
        double[] labB = toOkLab(br, bg, bb);
        double dl = labA[0] - labB[0], da = labA[1] - labB[1], db = labA[2] - labB[2];
        double distance = Math.sqrt(dl * dl + da * da + db * db);
        return Math.min(distance / OKLAB_MAX * 255.0, 255.0);
    }

    static double[] toOkLab(int r, int g, int b) {
        double lr = LINEAR[r], lg = LINEAR[g], lb = LINEAR[b];

        double l = 0.4122214708 * lr + 0.5363325363 * lg + 0.0514459929 * lb;
        double m = 0.2119034982 * lr + 0.6806995451 * lg + 0.1073969566 * lb;
        double s = 0.0883024619 * lr + 0.2817188376 * lg + 0.6299787005 * lb;

        double l_ = Math.cbrt(l), m_ = Math.cbrt(m), s_ = Math.cbrt(s);

        double okL = 0.2104542553 * l_ + 0.7936177850 * m_ - 0.0040720468 * s_;
        double okA = 1.9779984951 * l_ - 2.4285922050 * m_ + 0.4505937099 * s_;
        double okB = 0.0259040371 * l_ + 0.7827717662 * m_ - 0.8086757660 * s_;
        return new double[]{okL, okA, okB};
    }

    // 算法名称供日志/调试使用
    public static String typeName(int type) {
        return switch (type) {
            case TYPE_EQUAL -> "equal";
            case TYPE_DIFF -> "diff";
            case TYPE_RGB -> "rgb";
            case TYPE_RGB_PLUS -> "rgb+";
            case TYPE_HUE -> "h";
            case TYPE_HUE_SAT -> "hs";
            case TYPE_OKLAB -> "oklab";
            default -> "unknown";
        };
    }
}
