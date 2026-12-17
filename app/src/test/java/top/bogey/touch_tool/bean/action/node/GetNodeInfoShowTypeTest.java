package top.bogey.touch_tool.bean.action.node;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Collections;
import java.util.List;

import top.bogey.touch_tool.bean.pin.pin_objects.PinBase;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinSubType;
import top.bogey.touch_tool.bean.pin.pin_objects.PinType;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinMultiSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinMultiSelectDropdown;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinNodePathString;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.utils.GsonUtil;

// 获取控件信息的「显示类型」过滤：类型键必须区分文本/控件路径/整数等子类型
public class GetNodeInfoShowTypeTest {

    @Test
    public void typeKeyKeepsSubType() {
        assertEquals("STRING|NORMAL", GetNodeInfoAction.showTypeKey(new PinString("abc")));
        assertEquals("STRING|NODE_PATH", GetNodeInfoAction.showTypeKey(new PinNodePathString()));
        assertEquals("BOOLEAN|NORMAL", GetNodeInfoAction.showTypeKey(new PinBoolean(false)));
        assertEquals("NUMBER|INTEGER", GetNodeInfoAction.showTypeKey(new PinInteger(1)));
    }

    @Test
    public void emptySelectionShowsAllTypes() {
        PinString text = new PinString("abc");
        PinNodePathString path = new PinNodePathString();
        assertTrue(GetNodeInfoAction.isShowType(Collections.emptyList(), text));
        assertTrue(GetNodeInfoAction.isShowType(null, path));
    }

    @Test
    public void selectionFiltersExactTypeAndSubType() {
        PinString text = new PinString("abc");
        PinNodePathString path = new PinNodePathString();
        PinInteger integer = new PinInteger(1);

        List<String> textOnly = List.of("STRING|NORMAL");
        assertTrue(GetNodeInfoAction.isShowType(textOnly, text));
        assertFalse(GetNodeInfoAction.isShowType(textOnly, path));
        assertFalse(GetNodeInfoAction.isShowType(textOnly, integer));

        List<String> pathOnly = List.of("STRING|NODE_PATH");
        assertTrue(GetNodeInfoAction.isShowType(pathOnly, path));
        assertFalse(GetNodeInfoAction.isShowType(pathOnly, text));

        List<String> integerOnly = List.of("NUMBER|INTEGER");
        assertTrue(GetNodeInfoAction.isShowType(integerOnly, integer));
        assertFalse(GetNodeInfoAction.isShowType(integerOnly, text));
    }

    @Test
    public void dropdownCopyKeepsClassValuesAndOptions() {
        PinMultiSelectDropdown select = new PinMultiSelectDropdown(new PinString());
        select.add(new PinString("STRING|NORMAL"));
        select.addSelectObject(new PinMultiSelect.MultiSelectObject("文本", "", "STRING|NORMAL"));

        PinMultiSelectDropdown copy = select.copy();
        assertNotSame(select, copy);
        assertEquals(PinType.LIST, copy.getType());
        assertEquals(PinSubType.MULTI_SELECT_DROPDOWN, copy.getSubType());
        assertEquals(1, copy.size());
        assertEquals("STRING|NORMAL", ((PinString) copy.get(0)).getValue());
        assertEquals(1, copy.getSelectObjects().size());
        assertEquals("文本", copy.getSelectObjects().get(0).title());
    }

    @Test
    public void dropdownValueRoundTripsThroughGson() {
        PinMultiSelectDropdown select = new PinMultiSelectDropdown(new PinString());
        select.add(new PinString("STRING|NORMAL"));

        String json = GsonUtil.toJson(select);
        PinBase parsed = GsonUtil.getAsObject(json, PinBase.class, null);
        assertNotNull(parsed);
        assertTrue(parsed instanceof PinMultiSelectDropdown);
        PinMultiSelectDropdown restored = (PinMultiSelectDropdown) parsed;
        assertEquals(PinSubType.MULTI_SELECT_DROPDOWN, restored.getSubType());
        assertEquals(1, restored.size());
        assertEquals("STRING|NORMAL", ((PinString) restored.get(0)).getValue());
    }
}
