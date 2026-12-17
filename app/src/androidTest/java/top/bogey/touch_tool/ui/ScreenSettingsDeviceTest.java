package top.bogey.touch_tool.ui;

import static org.junit.Assert.*;

import android.content.Intent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inspector.WindowInspector;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.SdkSuppress;
import androidx.test.platform.app.InstrumentationRegistry;

import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.textfield.TextInputLayout;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.concurrent.atomic.AtomicInteger;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.service.display.ScreenConfig;
import top.bogey.touch_tool.ui.display.ScreenActivity;
import top.bogey.touch_tool.ui.setting.widget.SettingInputDialog;

@RunWith(AndroidJUnit4.class)
public class ScreenSettingsDeviceTest {
    // 只写独立配置，不启动屏幕，也不改全局默认值。
    @Test public void detailSelectionSurvivesRecreation() {
        var screen = new ScreenConfig();
        screen.name = "选择组测试";
        ScreenConfig.save(screen);
        var context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        var intent = new Intent(context, ScreenActivity.class).putExtra("screen", screen.id);
        try (ActivityScenario<ScreenActivity> scenario = ActivityScenario.launch(intent)) {
            for (int index : new int[]{0, 1, 2, 2}) {
                scenario.onActivity(page -> {
                    tabs(page).getChildAt(index).performClick();
                    assertSelected(page, index);
                });
            }
            scenario.recreate();
            scenario.onActivity(page -> assertSelected(page, 2));
        } finally {
            ScreenConfig.delete(screen.id);
        }
    }

    // 切换会重建详情，必须读取新组。
    private static MaterialButtonToggleGroup tabs(ScreenActivity page) {
        return page.findViewById(R.id.screenDetailTabs);
    }

    private static void assertSelected(ScreenActivity page, int index) {
        var group = tabs(page);
        assertEquals(1, group.getCheckedButtonIds().size());
        assertEquals(group.getChildAt(index).getId(), group.getCheckedButtonId());
    }

    // 无提示的数字框同样要拦截越界值，改正后才允许回调。
    @Test @SdkSuppress(minSdkVersion = 29)
    public void numberValidationKeepsDialogOpen() {
        AtomicInteger result = new AtomicInteger(-1);
        try (var scenario = ActivityScenario.launch(ScreenActivity.class)) {
            scenario.onActivity(page -> SettingInputDialog.showNumber(page, R.string.display_keep_alive_minutes,
                    5, 1, 120, result::set));
            scenario.onActivity(page -> {
                for (View root : WindowInspector.getGlobalWindowViews()) {
                    View apply = root.findViewById(android.R.id.button1);
                    if (apply == null || !apply.isShown()) continue;
                    var field = findField(root);
                    assertNotNull(field);
                    field.getEditText().setText("121");
                    apply.performClick();
                    assertNotNull(field.getError());
                    assertEquals(-1, result.get());
                    field.getEditText().setText("120");
                    assertNull(field.getError());
                    apply.performClick();
                    break;
                }
                assertEquals(120, result.get());
            });
        }
    }

    private static TextInputLayout findField(View view) {
        if (view instanceof TextInputLayout field) return field;
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                var field = findField(group.getChildAt(i));
                if (field != null) return field;
            }
        }
        return null;
    }
}
