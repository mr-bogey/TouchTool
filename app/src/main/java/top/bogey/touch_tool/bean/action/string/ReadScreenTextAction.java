package top.bogey.touch_tool.bean.action.string;

import android.graphics.Bitmap;
import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;

import com.google.gson.JsonObject;

import java.util.List;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.action.parent.SyncAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.save.model.LiteRTModel;
import top.bogey.touch_tool.bean.save.model.ModelResult;
import top.bogey.touch_tool.bean.save.model.ModelSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.runtime.adapter.BusinessAction;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.service.display.DisplaySession;
import top.bogey.touch_tool.utils.AppUtil;
import top.bogey.touch_tool.utils.tree.TreeQuality;

public class ReadScreenTextAction extends ExecuteAction implements SyncAction, BusinessAction {
    // C5 文本缓存：按「屏 + 帧时间戳 + 区域」失效，同一帧同一区域不重复跑 OCR
    private static volatile String cachedKey;
    private static volatile String cachedText;

    private final transient Pin textPin = new Pin(new PinString(), R.string.read_screen_text_action_text, true);

    public ReadScreenTextAction() {
        super(ActionType.READ_SCREEN_TEXT);
        addPins(textPin);
    }

    public ReadScreenTextAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(textPin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        executeNext(runnable, perform(runnable));
    }

    // 业务只返回出口，避免原生调度时再次递归执行后继卡片。
    @Override
    public Pin perform(TaskRunnable runnable) {
        sync(runnable.getTask());

        String text = "";
        MainAccessibilityService service = MainApplication.getInstance().getService();
        if (service != null) {
            int displayId = runnable.requireDisplay();
            // 第一步：优先收集无障碍树上的文本（按任务所在屏取窗口根）
            AccessibilityNodeInfo root = AppUtil.getActiveWindow(service, displayId);
            String treeText = "";
            Rect roi = null;
            if (root != null) {
                Rect bounds = new Rect();
                root.getBoundsInScreen(bounds);
                if (!bounds.isEmpty()) roi = bounds;
                StringBuilder builder = new StringBuilder();
                collectText(root, builder);
                treeText = builder.toString().trim();
            }
            text = treeText;

            // 第二步：树质量不够时再 OCR，只补树里没有的文字行
            TreeQuality.Metrics metrics = TreeQuality.evaluate(root,
                    service.getResources().getDisplayMetrics().widthPixels,
                    service.getResources().getDisplayMetrics().heightPixels);
            boolean ocrNeeded = treeText.isEmpty() || metrics.shouldOcr();
            if (ocrNeeded) {
                DisplaySession.FrameSnapshot frame = runnable.tryGetScreenFrame();
                Bitmap bitmap = frame == null ? null : frame.bitmap();
                List<LiteRTModel> models = ModelSaver.getInstance().getModelList(LiteRTModel.ModelType.OCR);
                if (bitmap != null && !models.isEmpty()) {
                    // C5：OCR 只在「该屏当前可见窗口区域」内跑
                    Rect ocrRoi = clampRoi(roi, bitmap);
                    DisplaySession.FrameInfo info = frame.info();
                    String key = info == null ? null : info.sessionId() + ":" + info.version() + ":"
                            + ocrRoi.left + "," + ocrRoi.top + "," + ocrRoi.right + "," + ocrRoi.bottom;
                    if (key != null && key.equals(cachedKey)) {
                        text = mergeCachedText(treeText, cachedText, metrics);
                        runnable.addLog("读屏质量 " + metrics.quality + "，命中 OCR 缓存（" + ocrRoi.width()
                                + "×" + ocrRoi.height() + "）");
                    } else {
                        Bitmap region = Bitmap.createBitmap(bitmap, ocrRoi.left, ocrRoi.top,
                                ocrRoi.width(), ocrRoi.height());
                        List<ModelResult> results;
                        try {
                            results = models.get(0).execute(service, region, 0.6f);
                        } finally {
                            if (region != bitmap && !region.isRecycled()) region.recycle();
                        }
                        List<String> ocrLines = new java.util.ArrayList<>();
                        for (ModelResult result : results) {
                            if (result == null || result.getValue() < 0.5f) continue;
                            if (result.getText() != null) ocrLines.add(result.getText());
                        }
                        String ocrText = String.join("\n", ocrLines);
                        TreeQuality.MergeResult merged = TreeQuality.mergeOcr(treeText, ocrLines, metrics.quality == TreeQuality.Quality.GOOD);
                        if (merged.addedLines > 0) {
                            text = merged.text;
                            cachedKey = key;
                            cachedText = ocrText;
                            runnable.addLog("读屏质量 " + metrics.quality + "，OCR 补 "
                                    + merged.addedLines + " 行（区域 " + ocrRoi.width() + "×" + ocrRoi.height() + "）");
                        } else {
                            runnable.addLog("读屏质量 " + metrics.quality + "，OCR 无有效补字");
                        }
                    }
                } else if (bitmap != null) {
                    runnable.addLog("读屏质量 " + metrics.quality + "，未导入 OCR 模型");
                }
                if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
            } else {
                runnable.addLog("读屏质量 " + metrics.quality + "，无需 OCR");
            }
        }

        textPin.getValue(PinString.class).setValue(text);
        return outPin;
    }

    // 缓存命中：把缓存的 OCR 文本按树质量合并规则再算一次（树文本可能变了，以树为准）
    private String mergeCachedText(String treeText, String ocrText, TreeQuality.Metrics metrics) {
        if (ocrText == null || ocrText.isEmpty()) return treeText;
        List<String> lines = new java.util.ArrayList<>();
        for (String line : ocrText.split("\n")) {
            if (!line.isEmpty()) lines.add(line);
        }
        return TreeQuality.mergeOcr(treeText, lines, metrics.quality == TreeQuality.Quality.GOOD).text;
    }

    // ROI 与位图求交；不可用时退回整屏
    private static Rect clampRoi(Rect roi, Bitmap bitmap) {
        Rect full = new Rect(0, 0, bitmap.getWidth(), bitmap.getHeight());
        if (roi == null || roi.isEmpty()) return full;
        Rect area = new Rect(roi);
        if (!area.intersect(full)) return full;
        return area;
    }

    // 递归收集无障碍节点文本：直接用原生 getChildCount/getChild 遍历，避开 NodeInfo 缓存与实时子数量错位的问题
    private void collectText(AccessibilityNodeInfo node, StringBuilder builder) {
        if (node == null) return;

        CharSequence nodeText = node.getText();
        if (nodeText != null && nodeText.length() > 0) {
            builder.append(nodeText).append("\n");
        }

        for (int i = 0; i < node.getChildCount(); i++) {
            collectText(node.getChild(i), builder);
        }
    }

    @Override
    public void sync(Task context) {
        // 暂无需要同步的选项
    }
}
