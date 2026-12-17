package top.bogey.touch_tool.bean.pin.pin_objects;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;

import org.junit.After;
import org.junit.Test;

import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.*;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinPoint;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinUrlString;
import top.bogey.touch_tool.utils.GsonUtil;

/** 对照存档路径与直拷路径，源值每次使用同一份对象。 */
public class FastPinCopyTest {
    private final boolean original = PinBase.FAST_PIN_COPY;

    @After public void restore() {
        PinBase.FAST_PIN_COPY = original;
    }

    private void compare(PinBase source) {
        String before = GsonUtil.toJson(source);
        assertNotNull(FastPinCopy.tryCopy(source));
        for (boolean reset : new boolean[]{false, true}) {
            PinBase.FAST_PIN_COPY = false;
            PinBase legacy = reset ? source.newCopy() : source.copy();
            PinBase.FAST_PIN_COPY = true;
            PinBase result = reset ? source.newCopy() : source.copy();
            assertNotSame(source, result);
            assertEquals(legacy.getClass(), result.getClass());
            assertSame(legacy.getType(), result.getType());
            assertSame(legacy.getSubType(), result.getSubType());
            assertEquals(GsonUtil.toJson(legacy), GsonUtil.toJson(result));
            result.reset();
            assertEquals(before, GsonUtil.toJson(source));
        }
    }

    @Test public void scalarRoundTrip() {
        for (int i : new int[]{Integer.MIN_VALUE, -1, 0, Integer.MAX_VALUE}) compare(new PinInteger(i));
        for (long i : new long[]{Long.MIN_VALUE, -1, 0, Long.MAX_VALUE}) compare(new PinLong(i));
        for (float f : new float[]{-Float.MAX_VALUE, -0f, 0f, Float.MIN_VALUE, Float.MAX_VALUE}) compare(new PinFloat(f));
        for (double d : new double[]{-Double.MAX_VALUE, -0d, 0d, Double.MIN_VALUE, Math.PI, Double.MAX_VALUE})
            compare(new PinDouble(d));
        for (PinNumber<?> number : new PinNumber[]{new PinInteger(), new PinLong(), new PinFloat(), new PinDouble()}) {
            number.setValue(null);
            compare(number);
        }
        for (String s : new String[]{null, "", "中文\n\t😀<>&"}) compare(new PinString(s));
        compare(new PinBoolean(true));
        compare(new PinBoolean(false));
        JsonObject legacy = GsonUtil.gson.toJsonTree(new PinDouble(-9.25)).getAsJsonObject();
        legacy.remove("subType");
        compare(new PinDouble(legacy));
    }

    @Test public void rawValuesAreNotNormalized() {
        compare(new PinValueArea(Integer.MAX_VALUE, Integer.MIN_VALUE));
        PinPoint point = new PinPoint();
        point.setRatio(-0.1234567f, 1.9876543f);
        compare(point);
        PinPoint copy = (PinPoint) point.copy();
        copy.setRatio(1, 1);
        assertEquals(-0.1234567f, point.getRatio().x, 0f);
    }

    @Test public void nonFiniteStillRejected() {
        for (double d : new double[]{Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
            PinPoint point = new PinPoint();
            point.setRatio((float) d, 0f);
            for (PinBase source : new PinBase[]{new PinDouble(d), new PinFloat((float) d), point}) {
                PinBase.FAST_PIN_COPY = false;
                var error = assertThrows(IllegalArgumentException.class, source::copy);
                PinBase.FAST_PIN_COPY = true;
                assertEquals(error.getMessage(), assertThrows(IllegalArgumentException.class, source::copy).getMessage());
                assertThrows(IllegalArgumentException.class, source::newCopy);
            }
        }
    }

    @Test public void unregisteredAndSpecializedTypesUseExistingPath() {
        assertNull(FastPinCopy.tryCopy(new PinString(PinSubType.URL)));
        assertNull(FastPinCopy.tryCopy(new PinUrlString()));
        assertNull(FastPinCopy.tryCopy(new PinLong(3) {}));
        assertNull(FastPinCopy.tryCopy(new PinTime()));
        PinDouble mixed = new PinDouble();
        mixed.sync(new PinFloat(1.25f));
        assertNull(FastPinCopy.tryCopy(mixed));
        assertEquals(1.25d, ((PinDouble) mixed.copy()).doubleValue(), 0d);
    }
}
