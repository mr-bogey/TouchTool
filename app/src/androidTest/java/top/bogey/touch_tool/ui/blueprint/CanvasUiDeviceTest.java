package top.bogey.touch_tool.ui.blueprint;

import static org.junit.Assert.*;
import static top.bogey.touch_tool.ui.blueprint.CanvasDeviceTest.*;

import android.app.Activity;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.ContextThemeWrapper;
import android.view.PixelCopy;
import android.view.ViewGroup;

import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.ActionInfo;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import top.bogey.touch_tool.utils.DisplayUtil;

/** 在真机窗口捕获自绘浏览、原生编辑与动态卡片同时可见的画面。 */
public class CanvasUiDeviceTest {
    @Test public void portraitAndLandscape() throws Exception {
        Activity activity = Bench.foreground(false);
        int request = activity.getRequestedOrientation();
        try {
            sample(activity, false, .20f);
            sample(activity, true, .75f);
        } finally {
            ui(() -> {
                activity.setRequestedOrientation(request);
                return null;
            });
        }
    }

    private static void sample(Activity activity, boolean dark, float scale) throws Exception {
        int orientation = dark ? Configuration.ORIENTATION_LANDSCAPE : Configuration.ORIENTATION_PORTRAIT;
        ui(() -> {
            activity.setRequestedOrientation(dark ? ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                    : ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
            return null;
        });
        await(() -> activity.getResources().getConfiguration().orientation == orientation);
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();

        // 保留执行链中间的卡片，窗口外仍是连续动作，不依赖任何本地用户任务。
        Task task = Bench.chain(1000, false);
        DelayAction first = (DelayAction) task.getActions().get(1);
        DelayAction second = (DelayAction) task.getActions().get(2);
        for (int i = 3; i < task.getActions().size(); i++) task.getActions().get(i).setPos(300 + i * 30, 500);
        task.getActions().get(0).setPos(0, -200);
        first.setPos(0, 0);
        second.setPos(dark ? 40 : 0, dark ? 0 : 30);
        first.setDescription("应用启动后\n等待页面稳定");
        second.setDescription("重试前等待");
        first.setExpandType(Action.ExpandType.FULL);
        second.setExpandType(Action.ExpandType.FULL);
        first.getDelay().setValue(new PinValueArea(500, 500));
        second.getDelay().setValue(new PinValueArea(200, 400));
        Action sum = ActionInfo.getActionInfo(ActionType.NUMBER_ADD).newInstance();
        sum.setPos(dark ? 0 : -42, dark ? 31 : 0);
        sum.setExpandType(Action.ExpandType.FULL);
        task.addAction(sum);
        var layout = ui(() -> {
            Configuration cfg = new Configuration(activity.getResources().getConfiguration());
            cfg.uiMode = (cfg.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
                    | (dark ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO);
            var context = new ContextThemeWrapper(activity.createConfigurationContext(cfg), R.style.Theme_TouchTool_DayNight);
            var view = new CardLayoutView(context, null);
            view.setBackgroundColor(DisplayUtil.getAttrColor(context, com.google.android.material.R.attr.colorSurface));
            activity.addContentView(view, new ViewGroup.LayoutParams(-1, -1));
            view.setTask(task);
            return view;
        });
        try {
            await(() -> find(layout, first) instanceof BlueprintRenderer.Layer layer && layer.painted);
            ui(() -> {
                layout.setScaleValue(scale);
                return null;
            });
            await(() -> find(layout, second) instanceof BlueprintRenderer.Layer layer && layer.painted);
            ui(() -> {
                var editor = layout.getActionCard(second);
                assertTrue(editor.isNeedDraw());
                assertNotNull(editor.findViewById(R.id.lowEdit));
                assertNotNull(editor.findViewById(R.id.highEdit));
                return null;
            });
            await(() -> find(layout, first) instanceof BlueprintRenderer.Layer
                    && find(layout, second) instanceof ActionCard card && card.isWidgetsEnsured()
                    && (dark || find(layout, sum) instanceof ActionCard nativeSum && nativeSum.isWidgetsEnsured()));
            SystemClock.sleep(550);
            assertEquals(scale, ui(layout::getScaleValue), 0f);
            capture(activity, layout, dark ? "r7-ui-edit.png" : "r7-ui-min.png");
        } finally {
            unmount(layout);
        }
    }

    // 只截取应用测试画布区域，保留原生像素，不采集状态栏、导航栏或其它窗口。
    private static void capture(Activity activity, CardLayoutView layout, String file) throws Exception {
        CompletableFuture<Integer> done = new CompletableFuture<>();
        Bitmap pixels = ui(() -> {
            int[] origin = new int[2];
            layout.getLocationInWindow(origin);
            Rect rect = new Rect(origin[0], origin[1], origin[0] + layout.getWidth(), origin[1] + layout.getHeight());
            Bitmap result = Bitmap.createBitmap(rect.width(), rect.height(), Bitmap.Config.ARGB_8888);
            PixelCopy.request(activity.getWindow(), rect, result, done::complete, new Handler(Looper.getMainLooper()));
            return result;
        });
        try {
            assertEquals(PixelCopy.SUCCESS, (int) done.get(5, TimeUnit.SECONDS));
            File dest = new File(Bench.app.getExternalFilesDir(null), file);
            try (FileOutputStream out = new FileOutputStream(dest)) {
                assertTrue(pixels.compress(Bitmap.CompressFormat.PNG, 100, out));
            }
        } finally {
            pixels.recycle();
        }
    }
}
