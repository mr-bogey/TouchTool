package top.bogey.touch_tool.debug;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Constructor;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.ActionInfo;
import top.bogey.touch_tool.bean.action.ActionMap;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.PinInfo;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import top.bogey.touch_tool.ui.blueprint.pin.PinView;
import top.bogey.touch_tool.utils.AppLog;

/**
 * debug 专用卡片渲染服务：前台服务里离屏渲染全部动作卡片（无 Activity 焦点，切后台也不中断）。
 * 统一 2 倍密度（densityDpi=320）直渲、不做缩放，出图约 816px 宽。
 * 输出：getExternalFilesDir("cards")/TYPE.png（默认状态）+ TYPE_序号.png（「方式」状态图）
 *      + _pins.csv + _texts.txt + _DONE.txt。
 */
public class CardRenderService extends Service {
    private final static String CHANNEL = "card_gallery";
    private final static int NOTIFICATION_ID = 10010;
    private final static int CARD_MAX_WIDTH = 480;
    private final static int PADDING = 24;
    // 「方式」选项数：0 身份 / 1 文本 / 2 ID / 3 正则路径 / 4 类名 / 5 描述；身份与默认状态图相同，不出状态图
    private final static int VARIANT_MODES = 6;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<String> pinColorLines = new CopyOnWriteArrayList<>();
    private final List<String> textDump = new CopyOnWriteArrayList<>();
    private Map<Integer, String> colorNames;

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startForeground();
        handler.post(this::renderAll);
        return START_NOT_STICKY;
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void startForeground() {
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            NotificationChannel channel = manager.getNotificationChannel(CHANNEL);
            if (channel == null) {
                channel = new NotificationChannel(CHANNEL, "卡片渲染", NotificationManager.IMPORTANCE_LOW);
                manager.createNotificationChannel(channel);
            }
        }
        Notification notification = new NotificationCompat.Builder(this, CHANNEL)
                .setContentTitle("卡片渲染中")
                .setSmallIcon(R.drawable.icon_widgets)
                .build();
        startForeground(NOTIFICATION_ID, notification);
    }

    private File outputDir;
    private ContextThemeWrapper themed;
    private List<RenderJob> jobs;
    private int renderIndex;
    private int success;
    private int failed;
    private final StringBuilder failLog = new StringBuilder();

    private void renderAll() {
        outputDir = getExternalFilesDir("cards");
        if (outputDir == null) return;
        if (!outputDir.exists() && !outputDir.mkdirs()) return;

        // 主题上下文：卡片颜色按应用主题解析，不依赖任何 Activity。
        // 统一用 2 倍密度（densityDpi=320）直渲：出图约 816px 宽、不做任何缩放，站点页按 max-width:480px 显示即 2x 图
        android.content.res.Configuration configuration = new android.content.res.Configuration(getResources().getConfiguration());
        configuration.densityDpi = 320;
        themed = new ContextThemeWrapper(createConfigurationContext(configuration), R.style.Theme_TouchTool_DayNight);

        Set<ActionType> types = new LinkedHashSet<>();
        for (ActionMap.ActionGroupType group : ActionMap.ActionGroupType.values()) {
            types.addAll(ActionMap.getTypes(group));
        }
        // 先排每张卡的默认状态图，再排「方式」状态图（同一张卡按不同方式各渲染一张）
        jobs = new java.util.ArrayList<>();
        for (ActionType type : types) jobs.add(new RenderJob(type, -1, 0));
        // 方式下标 0 是身份，与默认状态图同一状态，不重复出图，所以从 1 开始
        for (int i = 1; i < VARIANT_MODES; i++) {
            jobs.add(new RenderJob(ActionType.FIND_NODE, i, R.string.find_node_action_type));
            jobs.add(new RenderJob(ActionType.IS_NODE_EXIST, i, R.string.is_node_exist_action_type));
        }
        renderIndex = 0;
        success = 0;
        failed = 0;
        // 逐卡渲染，每张之间让出主线程，避免长时间阻塞输入导致 ANR
        handler.post(this::renderNext);
    }

    private void renderNext() {
        if (renderIndex >= jobs.size()) {
            finishRender();
            return;
        }
        RenderJob job = jobs.get(renderIndex++);
        File file = new File(outputDir, job.fileName());
        ActionInfo info = ActionInfo.getActionInfo(job.type);
        Action action = info == null ? null : info.newInstance();
        if (action == null) {
            failed++;
            failLog.append(job.fileName()).append(": 无法实例化\n");
        } else {
            try {
                // 先切方式再建卡片：针脚的显隐在创建视图时按当前取值判定
                if (!job.isDefault() && !applyMode(action, job.titleId, job.modeIndex)) {
                    throw new IllegalStateException("找不到方式针脚");
                }
                Task cardTask = new Task();
                cardTask.addAction(action);
                ActionCard card = createCard(themed, cardTask, action);
                if (job.isDefault()) recordPinColors(info, action, card);

                // 先测量布局再导出文本尺寸（未测量时控件宽高为 0）
                Bitmap bitmap = renderCard(card);
                if (job.isDefault()) dumpTexts(job.type, card);

                // 默认状态图已存在就跳过（便于补缺），方式状态图每次都覆盖重画
                if (job.isDefault() && file.exists()) {
                    success++;
                    if (bitmap != null) bitmap.recycle();
                } else if (bitmap == null) {
                    failed++;
                    failLog.append(job.fileName()).append(": empty bitmap\n");
                } else {
                    try (FileOutputStream stream = new FileOutputStream(file)) {
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream);
                    }
                    bitmap.recycle();
                    success++;
                }
            } catch (Throwable e) {
                failed++;
                Throwable root = e;
                while (root.getCause() != null && root.getCause() != root) root = root.getCause();
                failLog.append(job.fileName()).append(": ").append(root.getClass().getSimpleName()).append(": ").append(root.getMessage()).append("\n");
                AppLog.e("卡片渲染", "渲染失败 " + job.fileName() + " -> " + root, e);
            }
        }
        handler.post(this::renderNext);
    }

    // 把卡片的「方式」下拉切到指定序号
    private boolean applyMode(Action action, int titleId, int index) {
        for (Pin pin : action.getPins()) {
            if (pin.getTitleId() == titleId && pin.getValue() instanceof PinSingleSelect select) {
                select.setIndex(index);
                return true;
            }
        }
        return false;
    }

    // 一张待渲染的图：modeIndex < 0 是默认状态，否则是「方式」状态图
    private static class RenderJob {
        final ActionType type;
        final int modeIndex;
        final int titleId;

        RenderJob(ActionType type, int modeIndex, int titleId) {
            this.type = type;
            this.modeIndex = modeIndex;
            this.titleId = titleId;
        }

        boolean isDefault() {
            return modeIndex < 0;
        }

        String fileName() {
            // 状态图文件名用「方式」下标：1 文本 / 2 ID / 3 正则路径 / 4 类名 / 5 描述
            return isDefault() ? type.name() + ".png" : type.name() + "_" + modeIndex + ".png";
        }
    }

    private void finishRender() {
        File dir = outputDir;

        File pinFile = new File(dir, "_pins.csv");
        try (FileOutputStream stream = new FileOutputStream(pinFile)) {
            StringBuilder sb = new StringBuilder("TYPE|CARD");
            for (String line : pinColorLines) sb.append('\n').append(line);
            stream.write(sb.toString().getBytes());
        } catch (Exception ignored) {
        }

        File textFile = new File(dir, "_texts.txt");
        try (FileOutputStream stream = new FileOutputStream(textFile)) {
            StringBuilder sb = new StringBuilder();
            for (String line : textDump) sb.append(line).append('\n');
            stream.write(sb.toString().getBytes());
        } catch (Exception ignored) {
        }

        File marker = new File(dir, "_DONE.txt");
        try (FileOutputStream stream = new FileOutputStream(marker)) {
            stream.write(("success=" + success + " failed=" + failed + "\n" + failLog).getBytes());
        } catch (Exception ignored) {
        }
        AppLog.d("卡片渲染", "完成 success=" + success + " failed=" + failed);
        stopSelf();
    }

    private ActionCard createCard(android.content.Context context, Task task, Action action) throws Exception {
        ActionInfo info = ActionInfo.getActionInfo(action.getType());
        Constructor<? extends ActionCard> constructor = info.getCardClass().getConstructor(android.content.Context.class, Task.class, Action.class);
        return constructor.newInstance(context, task, action);
    }

    // 离屏渲染：按卡片自然尺寸测量布局后画到 Bitmap，四周留白，不做缩放
    private Bitmap renderCard(ActionCard card) {
        View view = card;
        int widthSpec = View.MeasureSpec.makeMeasureSpec(CARD_MAX_WIDTH, View.MeasureSpec.AT_MOST);
        int heightSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
        // 两遍测量：首遍量出自然尺寸后按确定尺寸复测一次，子布局（上下针脚）才会正确排版绘制
        view.measure(widthSpec, heightSpec);
        int width = Math.max(view.getMeasuredWidth(), 1);
        int height = Math.max(view.getMeasuredHeight(), 1);
        int exactW = View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY);
        int exactH = View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY);
        for (int i = 0; i < 2; i++) {
            view.measure(exactW, exactH);
            height = Math.max(view.getMeasuredHeight(), height);
            exactH = View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY);
        }
        view.layout(0, 0, width, height);

        Bitmap bitmap = Bitmap.createBitmap(width + PADDING * 2, height + PADDING * 2, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(Color.WHITE);
        canvas.translate(PADDING, PADDING);
        view.draw(canvas);
        // 兜底重绘文本：上下针脚（垂直针脚）的标题受容器裁剪时不会被卡片 draw 画出，这里按卡片坐标单独补画一遍
        redrawTexts(card, canvas, bitmap);
        return bitmap;
    }

    // 区域内是否已有墨迹（存在与空白背景不同的像素）
    private boolean hasInk(Bitmap bitmap, int x, int y, int w, int h) {
        if (w <= 0 || h <= 0) return false;
        int x1 = Math.min(Math.max(x, 0), bitmap.getWidth() - 1);
        int y1 = Math.min(Math.max(y, 0), bitmap.getHeight() - 1);
        int x2 = Math.min(x + w, bitmap.getWidth());
        int y2 = Math.min(y + h, bitmap.getHeight());
        if (x2 <= x1 || y2 <= y1) return false;
        int base = bitmap.getPixel(x1, y1);
        for (int px = x1; px < x2; px += 2) {
            for (int py = y1; py < y2; py += 2) {
                if (bitmap.getPixel(px, py) != base) return true;
            }
        }
        return false;
    }
    // 遍历卡片内文本控件，按相对卡片坐标逐个重绘（已画的重复画一次无副作用）
    private void redrawTexts(View card, Canvas canvas, Bitmap bitmap) {
        java.util.ArrayDeque<View> stack = new java.util.ArrayDeque<>();
        stack.push(card);
        while (!stack.isEmpty()) {
            View node = stack.pop();
            if (node instanceof android.widget.TextView textView) {
                CharSequence text = textView.getText();
                if (text != null && text.length() > 0 && textView.getWidth() > 0 && textView.getHeight() > 0) {
                    int x = 0, y = 0;
                    View cursor = textView;
                    while (cursor != null && cursor != card) {
                        x += cursor.getLeft();
                        y += cursor.getTop();
                        cursor = cursor.getParent() instanceof View parent ? parent : null;
                    }
                    // 已由卡片绘制过的区域不重复画；区域仍是纯背景色说明该文字没被画出，用画笔补画
                    boolean painted = hasInk(bitmap, PADDING + x, PADDING + y, textView.getWidth(), textView.getHeight());
                    if (!painted) {
                        android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                        paint.setColor(textView.getCurrentTextColor());
                        paint.setTextSize(textView.getTextSize());
                        paint.setTextAlign(android.graphics.Paint.Align.CENTER);
                        paint.setTypeface(textView.getTypeface());
                        float cx = x + textView.getWidth() / 2f;
                        float baseline = y + textView.getHeight() / 2f - (paint.descent() + paint.ascent()) / 2f;
                        canvas.drawText(text.toString(), cx, baseline, paint);
                    }
                }
                continue;
            }
            if (node instanceof ViewGroup group) {
                for (int i = 0; i < group.getChildCount(); i++) {
                    View child = group.getChildAt(i);
                    if (child != null) stack.push(child);
                }
            }
        }
        return;
    }

    // 记录每张卡实际可见针脚的类型与颜色
    // 诊断：记录卡片里所有文本控件的内容与尺寸（排查上下针脚文字缺失）
    private void dumpTexts(ActionType type, ActionCard card) {
        StringBuilder sb = new StringBuilder(type.name()).append(" card=").append(card.getWidth()).append('x').append(card.getHeight()).append(':');
        java.util.ArrayDeque<View> stack = new java.util.ArrayDeque<>();
        stack.push(card);
        while (!stack.isEmpty()) {
            View view = stack.pop();
            if (view instanceof android.widget.TextView textView) {
                CharSequence text = textView.getText();
                if (text != null && text.length() > 0) {
                    int x = 0, y = 0;
                    View node = textView;
                    while (node != null && node != card) {
                        x += node.getLeft();
                        y += node.getTop();
                        node = node.getParent() instanceof View parent ? parent : null;
                    }
                    sb.append(" [").append(text).append(" ts=").append(textView.getTextSize()).append(" lay=").append(textView.getLayout() == null ? 0 : 1).append(" a=").append(textView.getAlpha()).append(" c=").append(String.format("#%08X", textView.getCurrentTextColor())).append(" ").append(x).append(',').append(y).append(" ").append(" L=").append(textView.getLeft()).append(",").append(textView.getTop()).append(" H=").append(textView.getHeight()).append(" M=").append(textView.getMeasuredWidth())
                            .append("x").append(textView.getMeasuredHeight()).append(']');
                }
            }
            if (view instanceof ViewGroup group) {
                for (int i = 0; i < group.getChildCount(); i++) {
                    View child = group.getChildAt(i);
                    if (child != null) stack.push(child);
                }
            }
        }
        synchronized (textDump) {
            textDump.add(sb.toString());
        }
    }

    private void recordPinColors(ActionInfo info, Action action, ActionCard card) {
        StringBuilder line = new StringBuilder();
        line.append(action.getType().name()).append('|').append(info.getTitle());
        for (Pin pin : collectVisiblePins(card)) {
            PinBase value = pin.getValue();
            if (value == null) continue;
            PinInfo pinInfo = PinInfo.getPinInfo(value.getType(), value.getSubType());
            int color = pinInfo == null ? 0 : pinInfo.getColor(card.getContext());
            String colorName = colorNameOf(color);
            String title = pin.getTitleId() == 0 ? "" : MainApplication.getInstance().getString(pin.getTitleId());
            String direction = pin.isOut() ? "输出" : "输入";
            line.append('|').append(title).append('~').append(direction).append('~').append(value.getType().name()).append('~').append(colorName).append('~').append("可见");
        }
        synchronized (pinColorLines) {
            pinColorLines.add(line.toString());
        }
    }

    private List<Pin> collectVisiblePins(ActionCard card) {
        List<Pin> result = new java.util.ArrayList<>();
        java.util.ArrayDeque<View> stack = new java.util.ArrayDeque<>();
        stack.push(card);
        while (!stack.isEmpty()) {
            View view = stack.pop();
            if (view.getVisibility() != View.VISIBLE) continue;
            if (view instanceof PinView pinView) {
                result.add(pinView.getPin());
                continue;
            }
            if (view instanceof ViewGroup group) {
                for (int i = 0; i < group.getChildCount(); i++) {
                    View child = group.getChildAt(i);
                    if (child != null) stack.push(child);
                }
            }
        }
        return result;
    }

    private String colorNameOf(int color) {
        if (color == 0) return "无色";
        if (colorNames == null) {
            colorNames = new HashMap<>();
            for (java.lang.reflect.Field field : R.color.class.getFields()) {
                try {
                    colorNames.put(getColor(field.getInt(null)), field.getName());
                } catch (Exception ignored) {
                }
            }
        }
        String name = colorNames.get(color);
        return name != null ? name : String.format("#%06X", color & 0xFFFFFF);
    }
}
