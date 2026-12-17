package top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;

import org.junit.Test;

import top.bogey.touch_tool.bean.pin.pin_objects.PinSubType;
import top.bogey.touch_tool.bean.pin.pin_objects.PinType;

// 坐标针脚的比例模型：比例读写、重置、同步、JSON 往返与旧格式重置。
// 依赖 DisplayUtil/MainApplication 的像素换算只做真机/仪器测试，这里不碰。
public class PinPointTest {

    @Test
    public void ratioRoundTrip() {
        PinPoint point = new PinPoint();
        point.setRatio(0.5f, 0.8f);

        assertEquals(0.5f, point.getRatio().x, 0.0001f);
        assertEquals(0.8f, point.getRatio().y, 0.0001f);
        assertEquals(PinType.POINT, point.getType());
        assertEquals(PinSubType.NORMAL, point.getSubType());
    }

    // 偏移点允许负数、大于 1：比例模型不能擅自夹到 [0,1]
    @Test
    public void ratioAllowsNegativeAndOverOne() {
        PinPoint point = new PinPoint();
        point.setRatio(-0.2f, 1.4f);

        assertEquals(-0.2f, point.getRatio().x, 0.0001f);
        assertEquals(1.4f, point.getRatio().y, 0.0001f);
    }

    // getRatio 返回副本，外部改它不能影响针脚内部比例
    @Test
    public void getRatioReturnsCopy() {
        PinPoint point = new PinPoint();
        point.setRatio(0.25f, 0.75f);
        point.getRatio().x = 9f;

        assertEquals(0.25f, point.getRatio().x, 0.0001f);
    }

    @Test
    public void resetClearsRatio() {
        PinPoint point = new PinPoint();
        point.setRatio(0.5f, 0.8f);
        point.reset();

        assertEquals(0f, point.getRatio().x, 0.0001f);
        assertEquals(0f, point.getRatio().y, 0.0001f);
    }

    @Test
    public void syncCopiesRatio() {
        PinPoint source = new PinPoint();
        source.setRatio(-0.2f, 1.4f);

        PinPoint target = new PinPoint();
        target.setRatio(0.5f, 0.5f);
        target.sync(source);

        assertEquals(-0.2f, target.getRatio().x, 0.0001f);
        assertEquals(1.4f, target.getRatio().y, 0.0001f);
    }

    // 新格式：value 就是 0~1 的比例，JSON 往返后保持不变
    @Test
    public void jsonReadsRatioValue() {
        JsonObject json = new JsonObject();
        json.addProperty("type", "POINT");
        json.addProperty("subType", "NORMAL");
        JsonObject value = new JsonObject();
        value.addProperty("x", 0.25);
        value.addProperty("y", 0.75);
        json.add("value", value);

        PinPoint point = new PinPoint(json);
        assertEquals(0.25f, point.getRatio().x, 0.0001f);
        assertEquals(0.75f, point.getRatio().y, 0.0001f);
    }

    // 旧格式带 screen（像素模型专有），不考虑兼容：直接重置为 (0,0)，避免巨大像素值进入比例模型
    @Test
    public void jsonWithLegacyScreenResetsToOrigin() {
        JsonObject json = new JsonObject();
        json.addProperty("type", "POINT");
        json.addProperty("subType", "NORMAL");
        json.addProperty("screen", 1440);
        json.addProperty("anchor", "TOP_LEFT");
        JsonObject value = new JsonObject();
        value.addProperty("x", 720);
        value.addProperty("y", 2560);
        json.add("value", value);

        PinPoint point = new PinPoint(json);
        assertEquals(0f, point.getRatio().x, 0.0001f);
        assertEquals(0f, point.getRatio().y, 0.0001f);
    }

    // copy 走 Gson：PinPoint(JsonObject) 必须能正确读 PointF；newCopy 会重置
    @Test
    public void copyKeepsRatioAndNewCopyResets() {
        PinPoint point = new PinPoint();
        point.setRatio(0.5f, 0.8f);

        PinPoint copy = (PinPoint) point.copy();
        assertEquals(0.5f, copy.getRatio().x, 0.0001f);
        assertEquals(0.8f, copy.getRatio().y, 0.0001f);
        assertEquals(point, copy);

        PinPoint fresh = (PinPoint) point.newCopy();
        assertEquals(0f, fresh.getRatio().x, 0.0001f);
        assertEquals(0f, fresh.getRatio().y, 0.0001f);
    }

    @Test
    public void equalsAndHashCodeUseRatio() {
        PinPoint left = new PinPoint();
        left.setRatio(0.5f, 0.8f);
        PinPoint right = new PinPoint();
        right.setRatio(0.5f, 0.8f);
        PinPoint other = new PinPoint();
        other.setRatio(0.5f, 0.9f);

        assertEquals(left, right);
        assertEquals(left.hashCode(), right.hashCode());
        assertNotEquals(left, other);
    }

    // 比例不夹取：同步/拷贝也不能把负偏移或大于 1 的值改掉
    @Test
    public void copyKeepsOutOfBoundsRatio() {
        PinPoint point = new PinPoint();
        point.setRatio(-1.5f, 2.5f);

        PinPoint copy = (PinPoint) point.copy();
        assertEquals(-1.5f, copy.getRatio().x, 0.0001f);
        assertEquals(2.5f, copy.getRatio().y, 0.0001f);
        assertTrue(copy.getRatio().x < 0f);
    }
}
