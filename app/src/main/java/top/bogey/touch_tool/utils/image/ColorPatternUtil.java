package top.bogey.touch_tool.utils.image;

// 多点找色的点阵文本解析：首行是首色，之后每行「横偏移,纵偏移,颜色」。
// 纯 Java 实现（手工解析十六进制），便于 JVM 单测。
public class ColorPatternUtil {
    // colors[0] 为首色，offsets 为后续各点相对首色的 dx,dy 对
    public record Pattern(int[] colors, int[] offsets) {
        public int size() {
            return colors.length;
        }
    }

    private ColorPatternUtil() {
    }

    public static Pattern parse(String text) {
        if (text == null) return null;

        java.util.List<Integer> colors = new java.util.ArrayList<>();
        java.util.List<Integer> offsets = new java.util.ArrayList<>();

        for (String rawLine : text.split("\n")) {
            String line = rawLine.trim();
            if (line.isEmpty()) continue;

            String[] parts = line.split("[,，\\s]+");
            try {
                if (colors.isEmpty()) {
                    // 首色：只有颜色一项，带了偏移也忽略
                    colors.add(parseColor(parts[parts.length - 1]));
                } else {
                    if (parts.length < 3) return null;
                    offsets.add(Integer.parseInt(parts[0].trim()));
                    offsets.add(Integer.parseInt(parts[1].trim()));
                    colors.add(parseColor(parts[2]));
                }
            } catch (Exception e) {
                return null;
            }
        }
        if (colors.isEmpty()) return null;

        int[] colorArray = new int[colors.size()];
        for (int i = 0; i < colors.size(); i++) colorArray[i] = colors.get(i);
        int[] offsetArray = new int[offsets.size()];
        for (int i = 0; i < offsets.size(); i++) offsetArray[i] = offsets.get(i);
        return new Pattern(colorArray, offsetArray);
    }

    // #RRGGBB / RRGGBB / #AARRGGBB：带 alpha 的写法按 RGB 处理
    static int parseColor(String text) {
        String value = text == null ? "" : text.trim();
        if (value.startsWith("#")) value = value.substring(1);
        if (value.length() == 8) value = value.substring(2);
        if (value.length() != 6) throw new IllegalArgumentException("颜色长度不合法：" + text);
        int rgb = Integer.parseInt(value, 16);
        return 0xFF000000 | rgb;
    }
}
