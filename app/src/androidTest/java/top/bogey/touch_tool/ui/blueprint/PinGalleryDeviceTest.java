package top.bogey.touch_tool.ui.blueprint;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.google.android.material.imageview.ShapeableImageView;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.node.GetNodeInfoAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.PinInfo;
import top.bogey.touch_tool.bean.pin.pin_objects.PinAdd;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinMap;
import top.bogey.touch_tool.bean.pin.pin_objects.PinNode;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.PinSubType;
import top.bogey.touch_tool.bean.pin.pin_objects.PinType;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_application.PinApplication;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinIconExecute;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinStringExecute;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinApplications;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinList;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinMultiSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinMultiSelectDropdown;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinNodeFilterList;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinDate;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinDouble;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinFloat;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinLong;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinPeriodic;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinTime;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinColor;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinImage;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinPoint;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinTouchPath;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinAutoPinString;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinFileContentString;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinNodePathString;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinNodePathTextString;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinRingtoneString;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinShortcutString;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleLineString;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinTaskString;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinUrlString;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinVariableString;
import top.bogey.touch_tool.bean.pin.special_pin.NotLinkAblePin;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.service.TaskInfoSummary;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import top.bogey.touch_tool.ui.blueprint.pin.PinBottomView;
import top.bogey.touch_tool.ui.blueprint.pin.PinLeftView;
import top.bogey.touch_tool.ui.blueprint.pin.PinView;

/** 用实际蓝图控件生成 docs/pins 中的针脚示例，不读写用户任务。 */
@RunWith(AndroidJUnit4.class)
public class PinGalleryDeviceTest {
    private final Set<PinInfo> rendered = new HashSet<>();
    private final Map<String, View> samples = new LinkedHashMap<>();
    private Context context;
    private ActionCard card;
    private File directory;

    // 用独立的浅色主题渲染，确保每个注册项都有且仅有一张图。
    @Test
    public void renderPinGallery() throws InterruptedException {
        TaskInfoSummary.getInstance().resetApps();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            Context base = ApplicationProvider.getApplicationContext();
            Configuration config = new Configuration();
            config.setLocale(Locale.SIMPLIFIED_CHINESE);
            config.uiMode = Configuration.UI_MODE_NIGHT_NO;
            config.fontScale = 1f;
            context = new ContextThemeWrapper(base.createConfigurationContext(config), R.style.Theme_TouchTool_DayNight);
            directory = base.getExternalFilesDir("pins");
            assertNotNull(directory);
            createSamples();
            for (PinType type : PinType.values()) {
                for (PinSubType sub : PinSubType.values()) {
                    PinInfo info = PinInfo.getPinInfo(type, sub);
                    if (info != null) assertTrue("缺少渲染图 " + name(info), rendered.contains(info));
                }
            }
        });
        // 等待 Material 输入框的浮动标签动画结束，主线程保持空闲。
        Thread.sleep(500);
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> samples.forEach(this::save));
    }

    // 用真实的显示类型选项生成整卡和下拉多选的局部图。
    private void createSamples() {
        Task task = new Task();
        task.setId("demo");
        GetNodeInfoAction action = new GetNodeInfoAction();
        action.setId("node");
        for (Pin pin : action.getPins()) pin.setOwnerId(action.getId());
        task.addAction(action);
        Pin filter = action.getPins().stream().filter(p -> p.getValue() instanceof PinMultiSelectDropdown)
                .findFirst().orElseThrow();
        PinMultiSelectDropdown selection = filter.getValue();
        selection.add(new PinString(GetNodeInfoAction.showTypeKey(new PinString())));
        selection.add(new PinString(GetNodeInfoAction.showTypeKey(new PinBoolean())));
        filter.notifyValueUpdated(task);
        action.setExpandType(Action.ExpandType.HALF);
        card = new CardFactory().create(context, task, action);
        assertEquals(View.GONE, card.getPinView(action.getPinByTitle(context.getString(R.string.pin_area)).getId()).getVisibility());
        samples.put("GET_NODE_INFO", card);
        render(card.getPinView(filter.getId()));

        PinIconExecute icon = new PinIconExecute();
        icon.setImage(star());
        icon.setValue("收藏");
        PinStringExecute branch = new PinStringExecute();
        branch.setValue("确认");
        sample("执行", new PinExecute());
        sample("执行", icon);
        sample("执行", branch);
        sample("添加针脚", new PinAdd(new Pin(new PinString())));
        sample("对象", new PinObject());
        sample("动态对象", new PinObject(PinSubType.DYNAMIC));
        sample("文本列表", new PinList(new PinString()));
        sample("字典", new PinMap(new PinString(), new PinInteger()));
        PinMultiSelect multi = new PinMultiSelect(new PinString());
        for (String title : List.of("可点击", "可见")) {
            multi.addSelectObject(new PinMultiSelect.MultiSelectObject(title, "", title));
            multi.add(new PinString(title));
        }
        sample("多选", multi);
        sample("条件列表", new PinNodeFilterList());
        sample("文本", new PinString("你好，蓝图"));
        sample("链接", new PinUrlString());
        sample("快捷方式", new PinShortcutString());
        sample("铃声", new PinRingtoneString());
        sample("公式", new PinAutoPinString("a+b*2"));
        sample("文件内容", new PinFileContentString("{\"id\": 1}"));
        sample("单行文本", new PinSingleLineString("任务名称"));
        sample("控件身份", new PinNodePathString());
        sample("正则路径", new PinNodePathTextString(".*Button"));
        PinSingleSelect single = new PinSingleSelect(List.of("文本", "身份"));
        single.setIndex(0);
        sample("方式", single);
        Task child = new Task();
        child.setTitle("查询天气");
        task.addTask(child);
        for (PinSubType type : List.of(PinSubType.TASK_ID, PinSubType.ALL_TASK_ID)) {
            PinTaskString target = new PinTaskString(type);
            target.setValue(child.getId());
            sample(type == PinSubType.TASK_ID ? "任务" : "全部任务", target);
        }
        Variable variable = new Variable(new PinString());
        variable.setTitle("城市");
        task.addVariable(variable);
        for (PinSubType type : List.of(PinSubType.VARIABLE_ID, PinSubType.ALL_VARIABLE_ID)) {
            PinVariableString target = new PinVariableString(type);
            target.setValue(variable.getId());
            sample(type == PinSubType.VARIABLE_ID ? "变量" : "全部变量", target);
        }
        sample("整数", new PinInteger(12));
        sample("小数", new PinFloat(0.75f));
        sample("长整数", new PinLong(1704067200000L));
        sample("数值", new PinDouble(3.14159));
        sample("日期", new PinDate(1704067200000L));
        sample("时间", new PinTime(1704067200000L));
        sample("间隔", new PinPeriodic(90000L));
        sample("条件", new PinBoolean(true));
        sample("数值区域", new PinValueArea(100, 500));
        sample("位置", new PinPoint(120, 360));
        sample("区域", new PinArea(new Rect(20, 40, 240, 160)));
        sample("手势", new PinTouchPath(List.of(new PinTouchPath.PathPart(0, 120, 600),
                new PinTouchPath.PathPart(300, 480, 120))));
        sample("控件", new PinNode());
        PinImage image = new PinImage();
        image.setImage(star());
        sample("图片", image);
        sample("颜色", new PinColor(new PinColor.ColorInfo(0xFF67E2BA, 0, 0)));
        sample("应用", new PinApplication(context.getPackageName()));
        PinApplications apps = new PinApplications(PinSubType.MULTI_APP, context.getPackageName());
        apps.add(new PinApplication("com.android.settings"));
        sample("应用列表", apps);
    }

    // 使用应用内置图标，避免在示例中展示真实截屏。
    private Bitmap star() {
        Bitmap bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888);
        Drawable icon = context.getDrawable(R.drawable.icon_star).mutate();
        icon.setTint(0xFFE89808);
        icon.setBounds(0, 0, 64, 64);
        icon.draw(new Canvas(bitmap));
        return bitmap;
    }

    // 执行分支使用下方针脚，普通参数使用左侧针脚。
    private void sample(String title, PinBase value) {
        Pin pin = switch (value.getSubType()) {
            case TASK_ID, ALL_TASK_ID, VARIABLE_ID, ALL_VARIABLE_ID, URL, SHORTCUT -> new NotLinkAblePin(value);
            default -> new Pin(value, value instanceof PinExecute);
        };
        pin.setTitle(title);
        render(pin.isVertical() ? new PinBottomView(context, card, pin) : new PinLeftView(context, card, pin));
    }

    // 以注册项命名，避免共用注册项的不同模式重复出图。
    private String name(PinInfo info) {
        return info.getType().name() + "_" + info.getSubType().name();
    }

    // 对反射失败导致的空控件直接报错，避免把只有标题的空行写进文档。
    private void render(PinView view) {
        PinInfo info = PinInfo.getPinInfo(view.getPin().getValue());
        assertNotNull(info);
        assertTrue("重复渲染 " + name(info), rendered.add(info));
        view.ensureWidget();
        if (info.getWidget() != null) assertEquals(name(info), 1, view.getWidgetBox().getChildCount());
        samples.put(name(info), view);
    }

    // 离屏 View 没有窗口统一分发预绘制，居中文本需要在此阶段校正滚动位置。
    private void prepareDraw(View view) {
        if (view instanceof ShapeableImageView) view.setLayerType(View.LAYER_TYPE_NONE, null);
        if (view instanceof TextView text) text.onPreDraw();
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) prepareDraw(group.getChildAt(i));
        }
    }

    // 以控件自然尺寸在卡片底色上绘制，留出 8dp 边距。
    private void save(String name, View view) {
        int free = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
        view.measure(View.MeasureSpec.makeMeasureSpec(1800, View.MeasureSpec.AT_MOST), free);
        int width = view.getMeasuredWidth();
        int height = view.getMeasuredHeight();
        assertTrue(name, width > 0 && height > 0);
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        view.layout(0, 0, width, height);
        prepareDraw(view);
        int pad = Math.round(context.getResources().getDisplayMetrics().density * 8);
        Bitmap bitmap = Bitmap.createBitmap(width + pad * 2, height + pad * 2, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        if (view != card) canvas.drawColor(card.getCardBackgroundColor().getDefaultColor());
        canvas.saveLayer(null, null);
        canvas.translate(pad, pad);
        view.draw(canvas);
        canvas.restore();
        try (FileOutputStream stream = new FileOutputStream(new File(directory, name + ".png"))) {
            assertTrue(name, bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream));
        } catch (IOException e) {
            throw new AssertionError(name, e);
        } finally {
            bitmap.recycle();
        }
    }
}
