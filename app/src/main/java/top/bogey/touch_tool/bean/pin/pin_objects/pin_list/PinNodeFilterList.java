package top.bogey.touch_tool.bean.pin.pin_objects.pin_list;

import com.google.gson.JsonObject;

import top.bogey.touch_tool.bean.pin.pin_objects.PinMap;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.PinSubType;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;

// 组合条件的「条件列表」：每个元素是一个 PinMap（key=类型内部名，value=参数）
public class PinNodeFilterList extends PinList {
    public PinNodeFilterList() {
        super(PinSubType.NODE_FILTER, new PinMap(new PinString(), new PinString()));
    }

    public PinNodeFilterList(JsonObject jsonObject) {
        super(jsonObject);
        restoreLegacyRows();
    }

    // 旧版查找控件把附加条件保存为普通列表，仅在该针脚恢复时转换。
    public static PinNodeFilterList fromLegacy(PinList list) {
        PinNodeFilterList result = new PinNodeFilterList();
        result.addAll(list);
        result.restoreLegacyRows();
        return result;
    }

    // 旧弹窗把条件名和参数误存到了空字典的键值类型中。
    private void restoreLegacyRows() {
        for (int i = 0; i < size(); i++) {
            if (get(i) instanceof PinMap map && map.isEmpty()
                    && map.getKeyType() instanceof PinString key && !key.toString().isEmpty()
                    && map.getValueType() instanceof PinString param) {
                set(i, condition(key.toString(), param.toString()));
            }
        }
    }

    // 每个字典存一对实际的条件名和参数，状态条件的参数为空字符串。
    public static PinMap condition(String type, String parameter) {
        PinMap row = new PinMap(new PinString(), new PinString());
        row.put(new PinString(type), new PinString(parameter));
        return row;
    }

    // 撤销、重做及粘贴需要保留具体值类，以便按注册类型创建编辑控件。
    @Override
    public PinNodeFilterList copy() {
        PinNodeFilterList copy = new PinNodeFilterList();
        for (PinObject row : this) copy.add((PinObject) row.copy());
        return copy;
    }
}
