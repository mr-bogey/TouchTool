package top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able;

import android.graphics.Point;
import android.graphics.PointF;
import android.graphics.Rect;
import android.util.Size;
import android.view.Display;

import androidx.annotation.NonNull;

import com.google.gson.JsonObject;

import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.PinType;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.GsonUtil;

// 坐标针脚：内部按「整块屏幕」的比例保存（正常点 0~1），getValue/setValue 仍以像素进出，
// 这样跨比例设备、横竖屏都按当前屏幕重新解析。比例不是 0~1 的绝对约束：
// PointOffsetAction、CropImageAction 等把点当偏移量，比例可以为负或大于 1，这里不做 [0,1] 夹取，
// 夹取只发生在浮窗渲染层（ToastFloatView / LogPositionPicker）。
public class PinPoint extends PinObject {
    private static final Pattern POINT_PATTERN = Pattern.compile("\\((-?\\d+),(-?\\d+)\\)");

    private PointF value = new PointF();

    public PinPoint() {
        super(PinType.POINT);
    }

    public PinPoint(int x, int y) {
        this();
        setValue(new Point(x, y));
    }

    public PinPoint(JsonObject jsonObject) {
        super(jsonObject);
        // 旧格式带 "screen"（像素模型专有字段），不考虑旧任务兼容，直接重置为 (0,0)；
        // 新格式没有 screen，正常读比例 value
        if (jsonObject.has("screen")) {
            value = new PointF();
        } else {
            value = GsonUtil.getAsObject(jsonObject, "value", PointF.class, new PointF());
        }
    }

    @Override
    public void reset() {
        value = new PointF();
    }

    @Override
    public void sync(PinBase value) {
        // 原实现来自 PinScaleAble.sync，恢复针脚时按比例拷贝；漏了会让 reAddPins 恢复时值丢掉
        if (value instanceof PinPoint pinPoint) {
            this.value = pinPoint.copyRatio();
        }
    }

    @Override
    public boolean cast(String value) {
        // 按像素解析，再经 setValue 归一化成比例
        Matcher matcher = POINT_PATTERN.matcher(value == null ? "" : value);
        if (matcher.find()) {
            try {
                int x = Integer.parseInt(Objects.requireNonNull(matcher.group(1)));
                int y = Integer.parseInt(Objects.requireNonNull(matcher.group(2)));
                setValue(new Point(x, y));
                return true;
            } catch (NumberFormatException e) {
                AppLog.e(e);
            }
        }
        return false;
    }

    @NonNull
    @Override
    public String toString() {
        // 对外仍是像素文本；任务代码里保存的是比例
        Point point = getValue();
        return super.toString() + "(" + point.x + "," + point.y + ")";
    }

    // 当前屏幕像素坐标；每次返回新对象，不暴露内部比例
    public Point getValue() {
        Size size = coordinateSize();
        if (!PinPointMath.isScreenSizeValid(size.getWidth(), size.getHeight())) return new Point();
        return new Point(
                PinPointMath.ratioToPixel(value.x, size.getWidth()),
                PinPointMath.ratioToPixel(value.y, size.getHeight()));
    }

    public void setValue(int x, int y) {
        setValue(new Point(x, y));
    }

    // 像素坐标 -> 比例；屏幕尺寸无效时保持原值，避免除零
    public void setValue(Point point) {
        if (point == null) return;
        Size size = coordinateSize();
        if (!PinPointMath.isScreenSizeValid(size.getWidth(), size.getHeight())) return;
        value = makeRatio(PinPointMath.pixelToRatio(point.x, size.getWidth()),
                PinPointMath.pixelToRatio(point.y, size.getHeight()));
    }

    // 任务内使用当前屏幕的像素，编辑器仍按主屏显示所保存的比例。
    private static Size coordinateSize() {
        MainApplication application = MainApplication.getInstance();
        TaskRunnable runnable = TaskRunnable.current();
        int displayId = runnable == null ? Display.DEFAULT_DISPLAY : runnable.getDisplayId();
        if (displayId == Display.DEFAULT_DISPLAY) return DisplayUtil.getScreenSize(application);
        Rect area = DisplayUtil.getScreenArea(application, displayId);
        return new Size(area.width(), area.height());
    }

    // 比例读取/写入：偏移点允许负数、大于 1，不做夹取
    public PointF getRatio() {
        return copyRatio();
    }

    public void setRatio(float x, float y) {
        value = makeRatio(x, y);
    }

    private PointF copyRatio() {
        return makeRatio(value.x, value.y);
    }

    // 直接写字段：PointF 的构造器在 JVM 单测环境里是空桩，写完字段两边都能拿到真实比例
    private static PointF makeRatio(float x, float y) {
        PointF ratio = new PointF();
        ratio.x = x;
        ratio.y = y;
        return ratio;
    }

    @Override
    public boolean equals(Object object) {
        if (this == object) return true;
        if (!(object instanceof PinPoint that)) return false;
        if (!super.equals(object)) return false;
        return Float.compare(value.x, that.value.x) == 0 && Float.compare(value.y, that.value.y) == 0;
    }

    @Override
    public int hashCode() {
        int result = super.hashCode();
        result = 31 * result + Float.hashCode(value.x);
        result = 31 * result + Float.hashCode(value.y);
        return result;
    }
}
