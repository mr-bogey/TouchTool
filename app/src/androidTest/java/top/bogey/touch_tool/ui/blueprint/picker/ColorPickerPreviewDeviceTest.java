package top.bogey.touch_tool.ui.blueprint.picker;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import android.os.Build;
import android.widget.EditText;
import android.widget.TextView;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.google.android.material.color.DynamicColors;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.concurrent.FutureTask;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinColor;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.ThemeUtil;

@RunWith(AndroidJUnit4.class)
public class ColorPickerPreviewDeviceTest {
    // 用没有 Activity 主题的上下文模拟无障碍服务打开取色悬浮窗。
    @Test
    public void editRgbWithDynamicColors() throws Exception {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        boolean enabled = SettingSaver.DYNAMIC_COLOR.get();
        int source = SettingSaver.DYNAMIC_COLOR_OPTIONS.get();
        try {
            SettingSaver.DYNAMIC_COLOR.set(true);
            SettingSaver.DYNAMIC_COLOR_OPTIONS.set(Color.BLUE);
            FutureTask<Void> check = new FutureTask<>(() -> {
                Context base = instrumentation.getTargetContext().createConfigurationContext(new Configuration());
                Context ctx = ThemeUtil.wrap(base);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && DynamicColors.isDynamicColorAvailable()) {
                    assertNotEquals(ctx.getColor(R.color.theme_primary),
                            DisplayUtil.getAttrColor(ctx, androidx.appcompat.R.attr.colorPrimary));
                }
                ColorPickerPreview preview = new ColorPickerPreview(ctx, null,
                        new PinColor.ColorInfo(Color.BLACK, 0, Integer.MAX_VALUE));
                ((EditText) preview.findViewById(R.id.redEdit)).setText("64");
                ((EditText) preview.findViewById(R.id.greenEdit)).setText("128");
                ((EditText) preview.findViewById(R.id.blueEdit)).setText("192");
                assertEquals("#4080C0", ((TextView) preview.findViewById(R.id.colorHexText)).getText().toString());
            }, null);
            instrumentation.runOnMainSync(check);
            check.get();
        } finally {
            SettingSaver.DYNAMIC_COLOR_OPTIONS.set(source);
            SettingSaver.DYNAMIC_COLOR.set(enabled);
        }
    }
}
