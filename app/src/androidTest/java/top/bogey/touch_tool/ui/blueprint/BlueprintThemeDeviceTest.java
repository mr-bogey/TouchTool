package top.bogey.touch_tool.ui.blueprint;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatDelegate;
import androidx.appcompat.view.ContextThemeWrapper;
import androidx.core.graphics.ColorUtils;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.filters.SdkSuppress;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.DynamicColors;

import org.junit.Test;
import org.junit.runner.RunWith;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.databinding.ViewBlueprintBinding;
import top.bogey.touch_tool.databinding.ViewBlueprintOverflowBinding;
import top.bogey.touch_tool.databinding.ViewBlueprintSearchBinding;
import top.bogey.touch_tool.databinding.ViewBlueprintSelectionToolbarBinding;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import top.bogey.touch_tool.ui.blueprint.widget.BlueprintIconButton;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.ThemeUtil;

@RunWith(AndroidJUnit4.class)
public class BlueprintThemeDeviceTest {
    // 用两种自选色各建一张真卡，核对底色、标题、工具按钮与取消选中后的颜色。
    @Test
    @SdkSuppress(minSdkVersion = 31)
    public void cardUsesCustomColorsInBothModes() {
        org.junit.Assume.assumeTrue(DynamicColors.isDynamicColorAvailable());
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            int previous = AppCompatDelegate.getDefaultNightMode();
            boolean enabled = SettingSaver.DYNAMIC_COLOR.get();
            int source = SettingSaver.DYNAMIC_COLOR_OPTIONS.get();
            try {
                SettingSaver.DYNAMIC_COLOR.set(true);
                for (int mode : new int[]{AppCompatDelegate.MODE_NIGHT_NO, AppCompatDelegate.MODE_NIGHT_YES}) {
                    AppCompatDelegate.setDefaultNightMode(mode);
                    assertNotEquals(checkCustomCard(0xFFFF82AC), checkCustomCard(Color.BLUE));
                }
            } finally {
                SettingSaver.DYNAMIC_COLOR_OPTIONS.set(source);
                SettingSaver.DYNAMIC_COLOR.set(enabled);
                AppCompatDelegate.setDefaultNightMode(previous);
            }
        });
    }

    // 直接从主题核对主色，避免连续换色时测试和卡片同时命中旧缓存。
    private static int checkCustomCard(int seed) {
        SettingSaver.DYNAMIC_COLOR_OPTIONS.set(seed);
        Context context = ThemeUtil.wrap(ApplicationProvider.getApplicationContext());
        TypedValue value = new TypedValue();
        assertTrue(context.getTheme().resolveAttribute(androidx.appcompat.R.attr.colorPrimary, value, true));
        int primary = value.data;
        assertEquals(primary, DisplayUtil.getAttrColor(context, androidx.appcompat.R.attr.colorPrimary));
        checkToolbars(context, primary);
        Task task = new Task();
        DelayAction action = new DelayAction();
        task.addAction(action);
        ActionCard card = new CardFactory().create(context, task, action);
        int surface = card.getCardBackgroundColor().getDefaultColor();
        int stroke = card.getStrokeColor();
        assertNotEquals(DisplayUtil.getAttrColor(context, com.google.android.material.R.attr.colorSurfaceContainerLow), surface);
        assertNotEquals(DisplayUtil.getAttrColor(context, com.google.android.material.R.attr.colorOutlineVariant), stroke);
        BlueprintIconButton edit = card.findViewById(R.id.editButton);
        // 顶部执行针脚也有 title，只在编辑按钮所在行查找卡片标题。
        TextView title = ((View) edit.getParent()).findViewById(R.id.title);
        assertEquals(primary, title.getCurrentTextColor());
        assertEquals(primary, edit.getSupportImageTintList().getDefaultColor());
        assertReadable(primary, surface);
        card.setSelected(true);
        assertEquals(primary, card.getStrokeColor());
        assertReadable(primary, card.getCardBackgroundColor().getDefaultColor());
        card.setSelected(false);
        assertEquals(surface, card.getCardBackgroundColor().getDefaultColor());
        assertEquals(stroke, card.getStrokeColor());
        return surface;
    }

    // 检查常驻工具栏、首次选卡才加载的工具栏和窄屏第二行。
    private static void checkToolbars(Context context, int primary) {
        LayoutInflater inflater = LayoutInflater.from(context);
        var view = ViewBlueprintBinding.inflate(inflater);
        var selection = ViewBlueprintSelectionToolbarBinding.bind(view.selectionToolbarStub.inflate());
        var overflow = ViewBlueprintOverflowBinding.bind(view.overflowStub.inflate());
        var search = ViewBlueprintSearchBinding.inflate(inflater, view.searchColumn, true);
        int surface = BlueprintCardColors.resolve(context).surface();
        int onPrimary = DisplayUtil.getAttrColor(context, com.google.android.material.R.attr.colorOnPrimary);
        for (var bar : new MaterialCardView[]{
                view.backBox, view.saveBox, view.baseToolBar, selection.getRoot(), search.searchBox}) {
            assertEquals(surface, bar.getCardBackgroundColor().getDefaultColor());
        }
        assertReadable(primary, surface);
        assertEquals(primary, view.title.getCurrentTextColor());
        for (var button : new MaterialButton[]{view.backButton, view.undoButton, view.redoButton, view.searchButton,
                view.runButton, view.saveButton, view.auxButton, view.moreButton, view.editButton, view.sortButton,
                view.pasteButton, view.savedGroupBarButton, selection.savedGroupButton, selection.exchangeButton,
                selection.lockButton, selection.copyButton, selection.deleteButton, overflow.overflowUndoButton,
                overflow.overflowRedoButton, overflow.overflowAuxButton, search.preButton, search.nextButton}) {
            assertEquals(context.getResources().getResourceEntryName(button.getId()), primary, iconColor(button));
        }
        view.redoButton.setEnabled(false);
        assertEquals(ColorUtils.setAlphaComponent(primary, Math.round(255 * 0.38f)), iconColor(view.redoButton));
        assertEquals(primary, view.addButton.getBackgroundTintList().getDefaultColor());
        assertEquals(onPrimary, iconColor(view.addButton));
        for (var toggle : new MaterialButton[]{view.searchButton, view.auxButton, view.editButton,
                selection.lockButton, overflow.overflowAuxButton}) {
            toggle.setChecked(true);
            assertEquals(onPrimary, iconColor(toggle));
            assertEquals(primary, toggle.getBackgroundTintList().getColorForState(toggle.getDrawableState(), 0));
            toggle.setChecked(false);
            assertEquals(primary, iconColor(toggle));
        }
        selection.deleteButton.setChecked(true);
        assertEquals(DisplayUtil.getAttrColor(context, com.google.android.material.R.attr.colorOnError),
                iconColor(selection.deleteButton));
    }

    // 在实际昼夜主题下取方向盘中心像素，确认两种模式可辨识且点击仍可来回切换。
    @Test public void wheelAndDeleteConfirmationsFollowTheme() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            for (int mode : new int[]{Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES}) {
                Context context = themedContext(mode);
                var wheel = new SteeringWheelView(context);
                wheel.layout(0, 0, 200, 200);
                Bitmap pixels = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888);
                Canvas canvas = new Canvas(pixels);
                int primary = DisplayUtil.getAttrColor(context, R.attr.canvasControlPrimary);
                int onPrimary = DisplayUtil.getAttrColor(context, com.google.android.material.R.attr.colorOnPrimary);
                assertReadable(onPrimary, primary);
                for (boolean jump : new boolean[]{false, true}) {
                    assertEquals(jump, wheel.isJumpEnabled());
                    wheel.draw(canvas);
                    assertEquals(jump ? onPrimary : primary, pixels.getPixel(100, 100));
                    assertEquals(jump ? primary : DisplayUtil.getAttrColor(context, R.attr.canvasControlContainer),
                            pixels.getPixel(110, 100));
                    MotionEvent tap = MotionEvent.obtain(0, 1, MotionEvent.ACTION_UP, 100, 100, 0);
                    wheel.onTouchEvent(tap);
                    tap.recycle();
                }
                pixels.recycle();
                assertFalse(wheel.isJumpEnabled());
                for (int layout : new int[]{R.layout.dialog_select_action_task_item,
                        R.layout.dialog_select_action_variable_item, R.layout.view_tool_model_manager_item}) {
                    View row = LayoutInflater.from(context).inflate(layout, null);
                    MaterialButton button = row.findViewById(layout == R.layout.view_tool_model_manager_item
                            ? R.id.delete : R.id.deleteButton);
                    button.setChecked(true);
                    int background = button.getBackgroundTintList().getColorForState(button.getDrawableState(), 0);
                    assertEquals(DisplayUtil.getAttrColor(context, androidx.appcompat.R.attr.colorError), background);
                    assertEquals(DisplayUtil.getAttrColor(context, com.google.android.material.R.attr.colorOnError), iconColor(button));
                    assertReadable(iconColor(button), background);
                    button.setChecked(false);
                    assertEquals(primary, iconColor(button));
                }
            }
        });
    }

    // 读取按钮当前状态实际使用的图标色。
    private static int iconColor(MaterialButton button) {
        return button.getIconTint().getColorForState(button.getDrawableState(), 0);
    }

    // 标题在普通和选中底色上均应保持可读。
    private static void assertReadable(int ink, int background) {
        double contrast = ColorUtils.calculateContrast(ink, background);
        assertTrue(Integer.toHexString(ink) + " / " + Integer.toHexString(background) + " = " + contrast, contrast >= 4.5);
    }

    @Test
    public void cardsAndPinsUseTheSameDayNightPaletteAsInflatedText() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            Context light = themedContext(Configuration.UI_MODE_NIGHT_NO);
            Context dark = themedContext(Configuration.UI_MODE_NIGHT_YES);
            assertNotEquals(light.getColor(R.color.StringPinColor), dark.getColor(R.color.StringPinColor));
            checkBlueprintColors(light);
            checkBlueprintColors(dark);
        });
    }

    @Test
    public void newOverlayFollowsAppModeWhenBaseContextUsesOppositeMode() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            int previous = AppCompatDelegate.getDefaultNightMode();
            try {
                AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES);
                Context dark = ThemeUtil.wrap(themedContext(Configuration.UI_MODE_NIGHT_NO));
                assertEquals(Configuration.UI_MODE_NIGHT_YES, nightMode(dark));
                assertCanvasContrast(dark);

                AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO);
                Context light = ThemeUtil.wrap(themedContext(Configuration.UI_MODE_NIGHT_YES));
                assertEquals(Configuration.UI_MODE_NIGHT_NO, nightMode(light));
                assertCanvasContrast(light);
            } finally {
                AppCompatDelegate.setDefaultNightMode(previous);
            }
        });
    }

    // 混合 XML 与 Java 构建卡片，覆盖白底浅字回归和图标默认色。
    private static void checkBlueprintColors(Context context) {
        Task task = new Task();
        DelayAction action = new DelayAction();
        task.addAction(action);
        ActionCard card = new CardFactory().create(context, task, action);
        int surface = card.getCardBackgroundColor().getDefaultColor();
        assertEquals(context.getColor(R.color.theme_surface_container_low), surface);
        BlueprintIconButton edit = card.findViewById(R.id.editButton);
        TextView title = ((View) edit.getParent()).findViewById(R.id.title);
        assertTrue(ColorUtils.calculateContrast(title.getCurrentTextColor(), surface) >= 4.5);
        TextView position = card.findViewById(R.id.position);
        int positionColor = ColorUtils.setAlphaComponent(position.getCurrentTextColor(),
                Math.round(android.graphics.Color.alpha(position.getCurrentTextColor()) * position.getAlpha()));
        assertTrue(ColorUtils.calculateContrast(positionColor, surface) >= 4.5);
        assertTrue(ColorUtils.calculateContrast(edit.getSupportImageTintList().getDefaultColor(), surface) >= 3);

        int canvas = DisplayUtil.getAttrColor(context, com.google.android.material.R.attr.colorSurface);
        assertCanvasContrast(context);
        int executionLine = card.getPinView(action.getOutPin().getId()).getPinColor();
        assertTrue(ColorUtils.calculateContrast(executionLine, canvas) >= 3);
        int[] pinColors = {R.color.StringPinColor, R.color.IntegerPinColor, R.color.FloatPinColor,
                R.color.LongPinColor, R.color.BooleanPinColor, R.color.ValueAreaPinColor, R.color.PointPinColor,
                R.color.AreaPinColor, R.color.SelectPinColor, R.color.TouchPinColor, R.color.NodePinColor,
                R.color.ImagePinColor, R.color.ColorPinColor, R.color.AppPinColor};
        int slotSurface = DisplayUtil.getAttrColor(context, com.google.android.material.R.attr.colorSurfaceVariant);
        for (int id : pinColors) {
            int pinColor = context.getColor(id);
            assertTrue(ColorUtils.calculateContrast(pinColor, canvas) >= 3);
            assertTrue(ColorUtils.calculateContrast(pinColor, slotSurface) >= 3);
        }
    }

    private static void assertCanvasContrast(Context context) {
        int canvas = DisplayUtil.getAttrColor(context, com.google.android.material.R.attr.colorSurface);
        int text = DisplayUtil.getAttrColor(context, com.google.android.material.R.attr.colorOnSurface);
        assertTrue(ColorUtils.calculateContrast(text, canvas) >= 4.5);
    }

    private static Context themedContext(int nightMode) {
        Context base = ApplicationProvider.getApplicationContext();
        Configuration override = new Configuration();
        override.uiMode = (base.getResources().getConfiguration().uiMode & ~Configuration.UI_MODE_NIGHT_MASK) | nightMode;
        ContextThemeWrapper wrapper = new ContextThemeWrapper(base, R.style.Theme_TouchTool_DayNight);
        wrapper.applyOverrideConfiguration(override);
        return wrapper;
    }

    private static int nightMode(Context context) {
        return context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
    }
}
