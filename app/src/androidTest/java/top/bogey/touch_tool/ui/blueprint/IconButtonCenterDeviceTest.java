package top.bogey.touch_tool.ui.blueprint;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.view.LayoutInflater;
import android.view.View;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.google.android.material.button.MaterialButton;

import org.junit.Test;
import org.junit.runner.RunWith;

import top.bogey.touch_tool.R;

@RunWith(AndroidJUnit4.class)
public class IconButtonCenterDeviceTest {
    // 使用真实的范围针脚，覆盖锁定、解锁换图和不同宽度的按钮。
    @Test
    public void iconStaysCenteredAfterChangingStateAndWidth() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            Context context = new ContextThemeWrapper(ApplicationProvider.getApplicationContext(),
                    R.style.Theme_TouchTool_DayNight);
            MaterialButton lock = LayoutInflater.from(context).inflate(R.layout.pin_widget_value_area, null)
                    .findViewById(R.id.lockButton);
            assertCentered(lock, 36);
            lock.setChecked(true);
            lock.setIconResource(R.drawable.icon_lock);
            assertCentered(lock, 36);
            lock.setChecked(false);
            lock.setIconResource(R.drawable.icon_lock_open);
            assertCentered(lock, 36);

            for (int style : new int[]{R.attr.defaultIconButton, R.attr.iconButtonFilled,
                    R.attr.iconButtonOutlined, R.attr.iconButtonTonal}) {
                MaterialButton button = new MaterialButton(context, null, style);
                button.setIconResource(R.drawable.icon_add);
                for (int width : new int[]{24, 32, 36, 40}) assertCentered(button, width);
            }
        });
    }

    // 单独标色后测实际图案边界，同时覆盖按钮内边距和矢量图自身的留白。
    private static void assertCentered(MaterialButton button, int widthDp) {
        int size = Math.round(widthDp * button.getResources().getDisplayMetrics().density);
        int spec = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY);
        button.setIconTint(ColorStateList.valueOf(Color.MAGENTA));
        button.measure(spec, spec);
        button.layout(0, 0, size, size);
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        button.draw(new Canvas(bitmap));
        Rect ink = new Rect();
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                if (bitmap.getPixel(x, y) == Color.MAGENTA) ink.union(x, y, x + 1, y + 1);
            }
        }
        assertFalse(ink.isEmpty());
        assertEquals(widthDp + "dp X", size / 2f, ink.exactCenterX(), 1f);
        assertEquals(widthDp + "dp Y", size / 2f, ink.exactCenterY(), 1f);
    }
}
