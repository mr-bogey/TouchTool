package top.bogey.touch_tool.utils.tree;

import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

// 读屏质量评估 + OCR 行合并：判断无障碍树够不够用，不够时只补树里没有的文字行
public final class TreeQuality {
    public enum Quality {GOOD, PARTIAL, POOR}

    public static final class Metrics {
        public final Quality quality;
        public final int namedNodes;
        public final int clickableNodes;
        public final int namedClickableNodes;
        public final int largeUnnamed;

        Metrics(Quality quality, int namedNodes, int clickableNodes, int namedClickableNodes, int largeUnnamed) {
            this.quality = quality;
            this.namedNodes = namedNodes;
            this.clickableNodes = clickableNodes;
            this.namedClickableNodes = namedClickableNodes;
            this.largeUnnamed = largeUnnamed;
        }

        public float namedClickableRatio() {
            return clickableNodes <= 0 ? 1f : (float) namedClickableNodes / clickableNodes;
        }

        public boolean shouldOcr() {
            return quality != Quality.GOOD;
        }

        @Override
        public String toString() {
            return "quality=" + quality + ",named=" + namedNodes + ",clickable=" + clickableNodes
                    + ",namedClickable=" + namedClickableNodes + ",largeUnnamed=" + largeUnnamed;
        }
    }

    private static final int MAX_DEPTH = 40;
    private static final int MAX_NODES = 800;
    private static final Pattern PURE_SYMBOL = Pattern.compile("^[\\p{Punct}\\s]+$");
    private static final Pattern ALNUM_SHORT = Pattern.compile("^[A-Za-z0-9\\s.,:;!?+\\-*/=]+$");
    private static final Pattern HAS_CJK = Pattern.compile("[\\u4e00-\\u9fff]");

    private TreeQuality() {
    }

    // 纯计数版本：便于单测；真实树遍历只负责收集这几个数
    public static Metrics evaluateCounts(int namedNodes, int clickableNodes, int namedClickableNodes, int largeUnnamed) {
        Quality quality;
        float namedClickableRatio = clickableNodes <= 0 ? 1f : (float) namedClickableNodes / clickableNodes;
        if (namedNodes >= 8 && namedClickableRatio >= 0.5f && largeUnnamed == 0) {
            quality = Quality.GOOD;
        } else if (namedNodes >= 3) {
            quality = Quality.PARTIAL;
        } else {
            quality = Quality.POOR;
        }
        return new Metrics(quality, namedNodes, clickableNodes, namedClickableNodes, largeUnnamed);
    }

    public static Metrics evaluate(AccessibilityNodeInfo root, int screenWidth, int screenHeight) {
        if (root == null || screenWidth <= 0 || screenHeight <= 0) {
            return evaluateCounts(0, 0, 0, 0);
        }
        int[] counts = new int[4];
        walk(root, 0, screenWidth, screenHeight, counts, new int[]{0});
        return evaluateCounts(counts[0], counts[1], counts[2], counts[3]);
    }

    private static void walk(AccessibilityNodeInfo node, int depth, int screenWidth, int screenHeight,
                             int[] counts, int[] visited) {
        if (node == null || depth > MAX_DEPTH || visited[0] >= MAX_NODES) return;
        visited[0]++;
        boolean named = hasText(node.getText()) || hasText(node.getContentDescription());
        if (named) counts[0]++;
        if (node.isClickable()) {
            counts[1]++;
            if (named) counts[2]++;
        }
        if (!named && node.getChildCount() > 0) {
            Rect bounds = new Rect();
            node.getBoundsInScreen(bounds);
            float area = (float) bounds.width() * bounds.height() / ((float) screenWidth * screenHeight);
            if (area >= 0.15f) counts[3]++;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            walk(node.getChild(i), depth + 1, screenWidth, screenHeight, counts, visited);
        }
    }

    private static boolean hasText(CharSequence text) {
        return text != null && text.toString().trim().length() > 0;
    }

    // 合并 OCR 行：过滤纯符号/低置信度/中文屏里的零碎西文数字串，只补树里没有的行
    public static MergeResult mergeOcr(String treeText, List<String> ocrLines, boolean treeGood) {
        if (ocrLines == null || ocrLines.isEmpty()) return new MergeResult(treeText == null ? "" : treeText, 0);
        String tree = treeText == null ? "" : treeText.trim();
        boolean cjk = HAS_CJK.matcher(tree).find();
        List<String> added = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (String line : ocrLines) {
            if (line == null) continue;
            String text = line.trim();
            if (text.length() < 2 || PURE_SYMBOL.matcher(text).matches()) continue;
            if (tree.contains(text) || !seen.add(text)) continue;
            if (cjk && ALNUM_SHORT.matcher(text).matches()) continue;
            added.add(text);
        }
        // 树本身够用时，补出的行少于 3 行视为噪声，不采用
        if (treeGood && added.size() < 3) return new MergeResult(tree, 0);
        if (added.isEmpty()) return new MergeResult(tree, 0);
        StringBuilder builder = new StringBuilder(tree);
        for (String line : added) {
            if (builder.length() > 0) builder.append('\n');
            builder.append(line);
        }
        return new MergeResult(builder.toString(), added.size());
    }

    public static final class MergeResult {
        public final String text;
        public final int addedLines;

        MergeResult(String text, int addedLines) {
            this.text = text;
            this.addedLines = addedLines;
        }
    }
}
