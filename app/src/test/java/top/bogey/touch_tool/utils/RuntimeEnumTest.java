package top.bogey.touch_tool.utils;

import static org.junit.Assert.*;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;

import org.junit.Test;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.pin.pin_objects.PinSubType;
import top.bogey.touch_tool.bean.pin.pin_objects.PinType;

/** 动作与针脚的存档名必须和 Gson 适配器一致。 */
public class RuntimeEnumTest {
    @Test public void archiveNamesMatchGson() {
        verify(ActionType.class);
        verify(Action.ExpandType.class);
        verify(PinType.class);
        verify(PinSubType.class);
    }

    // 穷举正常名称，并区分字段缺失、显式空和未知旧值。
    private static <E extends Enum<E>> void verify(Class<E> type) {
        JsonObject row = new JsonObject();
        E fallback = type.getEnumConstants()[0];
        assertSame(fallback, GsonUtil.getNamedEnum(row, "type", type, fallback));
        for (E item : type.getEnumConstants()) {
            row.add("type", GsonUtil.gson.toJsonTree(item));
            assertEquals(item.name(), row.get("type").getAsString());
            assertSame(item, GsonUtil.getNamedEnum(row, "type", type, fallback));
            assertSame(item, GsonUtil.getAsObject(row, "type", type, fallback));
        }
        row.add("type", JsonNull.INSTANCE);
        assertSame(GsonUtil.getAsObject(row, "type", type, fallback),
                GsonUtil.getNamedEnum(row, "type", type, fallback));
        row.addProperty("type", "UNKNOWN_OLD_VALUE");
        assertSame(GsonUtil.getAsObject(row, "type", type, fallback),
                GsonUtil.getNamedEnum(row, "type", type, fallback));
    }
}
