package top.bogey.touch_tool.bean.save.log;

import java.util.Map;

import top.bogey.touch_tool.bean.other.log.ActionLog;
import top.bogey.touch_tool.bean.other.log.LogInfo;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.utils.GsonUtil;

/** 在任务线程冻结内容。只缓存拼接缓冲区，交给存储层的只有不可变字符串。 */
final class DetailCodec {
    private static final ThreadLocal<StringBuilder> SCRATCH = ThreadLocal.withInitial(() -> new StringBuilder(768));
    private static final String HEX = "0123456789abcdef";

    // 复杂针脚仍走项目的 Gson 适配器，图片和可变集合在返回前已完成编码。
    static String freeze(LogInfo info) {
        if (!(info.getLogObject() instanceof ActionLog action)) return GsonUtil.toJson(info.getLogObject());
        StringBuilder out = SCRATCH.get();
        out.setLength(0);
        try {
            out.append("{\"index\":").append(action.getIndex()).append(",\"topTaskId\":");
            quote(out, action.getTopTaskId());
            out.append(",\"taskId\":");
            quote(out, action.getTaskId());
            out.append(",\"actionId\":");
            quote(out, action.getActionId());
            out.append(",\"execute\":").append(action.isExecute()).append(",\"values\":{");
            boolean first = true;
            for (Map.Entry<String, PinObject> e : action.getValues().entrySet()) {
                if (!first) out.append(',');
                first = false;
                quote(out, e.getKey());
                out.append(':');
                PinObject value = e.getValue();
                if (value != null && value.getClass() == PinValueArea.class) {
                    PinValueArea area = (PinValueArea) value;
                    // getter 会排序并回写，日志必须直接读原始两个端点。
                    out.append("{\"min\":").append(area.rawMin()).append(",\"max\":").append(area.rawMax());
                    types(out, value);
                } else if (value != null && value.getClass() == PinInteger.class && ((PinInteger) value).getValue() != null) {
                    out.append("{\"value\":").append(((PinInteger) value).intValue());
                    types(out, value);
                } else {
                    out.append(GsonUtil.toJson(value));
                }
            }
            out.append("},\"type\":\"ACTION\"");
            if (action.getLog() != null) {
                out.append(",\"log\":");
                quote(out, action.getLog());
            }
            return out.append('}').toString();
        } finally {
            if (out.capacity() > 16384) SCRATCH.remove();
        }
    }

    // 保留类型，不按父类猜测子类型。
    private static void types(StringBuilder out, PinObject value) {
        out.append(",\"type\":\"").append(value.getType().name())
                .append("\",\"subType\":\"").append(value.getSubType().name()).append("\"}");
    }

    // 根编号或子节点 UUID 确定后拼装外层。子列表在持有 LogSave 锁的操作内读取。
    static String record(LogInfo info, String payload) {
        StringBuilder out = SCRATCH.get();
        out.setLength(0);
        out.append("{\"uid\":");
        quote(out, info.getUid());
        out.append(",\"time\":").append(info.getTime()).append(",\"log\":").append(payload)
                .append(",\"children\":");
        if (info.hasChildren()) out.append(GsonUtil.toJson(info.childrenFrom(0)));
        else out.append("[]");
        if (out.capacity() > 16384) SCRATCH.remove();
        return out.append('}').toString();
    }

    // 用户文本可能含控制符、引号和未配对代理项。以 UTF-16 码元保留原值。
    private static void quote(StringBuilder out, String s) {
        if (s == null) {
            out.append("null");
            return;
        }
        out.append('"');
        int from = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= ' ' && c != '"' && c != '\\' && !Character.isSurrogate(c)) continue;
            out.append(s, from, i);
            if (c == '"' || c == '\\') out.append('\\').append(c);
            else out.append("\\u").append(HEX.charAt(c >>> 12)).append(HEX.charAt((c >>> 8) & 15))
                    .append(HEX.charAt((c >>> 4) & 15)).append(HEX.charAt(c & 15));
            from = i + 1;
        }
        out.append(s, from, s.length()).append('"');
    }
}
