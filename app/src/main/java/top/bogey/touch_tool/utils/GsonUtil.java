package top.bogey.touch_tool.utils;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;

import java.lang.reflect.Type;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.other.log.Log;
import top.bogey.touch_tool.bean.other.log.LogInfo;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase;
import top.bogey.touch_tool.bean.pin.pin_objects.PinMap;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinApplications;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinList;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinMultiSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinMultiSelectDropdown;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinNodeFilterList;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinImage;
import top.bogey.touch_tool.bean.save.model.LiteRTModel;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;

public class GsonUtil {
    // 普通与缩进输出共用同一套适配器，避免两处注册顺序不一致
    private static GsonBuilder builder() {
        return new GsonBuilder()
                .registerTypeAdapter(Task.class, new Task.TaskDeserialize())
                .registerTypeAdapter(Variable.class, new Variable.VariableDeserialize())
                .registerTypeAdapter(Action.class, new Action.ActionDeserializer())
                .registerTypeAdapter(Pin.class, new Pin.PinDeserialize())

                .registerTypeAdapter(PinBase.class, new PinBase.PinBaseDeserializer())
                .registerTypeAdapter(PinList.class, new PinList.PinListSerializer())
                .registerTypeAdapter(PinApplications.class, new PinList.PinListSerializer())
                .registerTypeAdapter(PinMultiSelect.class, new PinList.PinListSerializer())
                .registerTypeAdapter(PinMultiSelectDropdown.class, new PinList.PinListSerializer())
                .registerTypeAdapter(PinNodeFilterList.class, new PinList.PinListSerializer())
                .registerTypeAdapter(PinMap.class, new PinMap.PinMapSerializer())
                .registerTypeAdapter(PinImage.class, new PinImage.PinImageSerializer())

                .registerTypeAdapter(LogInfo.class, new LogInfo.LogInfoDeserialize())
                .registerTypeAdapter(Log.class, new Log.LogDeserialize())

                .registerTypeAdapter(LiteRTModel.class, new LiteRTModel.LiteRTModelDeserializer());
    }

    public static final Gson gson = builder().create();

    // 带缩进，用于任务代码等给人看的文本
    public static final Gson prettyGson = builder().setPrettyPrinting().create();

    public static <T> T copy(T src, Class<T> clazz) {
        return gson.fromJson(gson.toJson(src), clazz);
    }

    public static <T> T copy(T src, Type typeOfSrc) {
        return gson.fromJson(gson.toJson(src), typeOfSrc);
    }

    public static String toJson(Object src) {
        return gson.toJson(src);
    }

    public static String toPrettyJson(Object src) {
        return prettyGson.toJson(src);
    }

    // 仅用于存档名与枚举名一致的动作和针脚类型，避免反复创建 JsonTreeReader。
    // 未知名称、显式 null 和异常输入仍交由原适配器处理，保留旧存档行为。
    public static <E extends Enum<E>> E getNamedEnum(JsonObject object, String key, Class<E> type, E fallback) {
        var value = object.get(key);
        if (value == null) return fallback;
        if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
            try {
                return Enum.valueOf(type, value.getAsString());
            } catch (IllegalArgumentException ignored) {
                // 保留 Gson 对旧名称和未识别枚举的处理。
            }
        }
        return getAsObject(object, key, type, fallback);
    }

    public static <T> T getAsObject(JsonObject jsonObject, String key, Class<T> clazz, T defaultValue) {
        if (jsonObject.has(key)) {
            try {
                return gson.fromJson(jsonObject.get(key), clazz);
            } catch (Exception e) {
                AppLog.e(e);
            }
        }
        return defaultValue;
    }

    public static <T> T getAsObject(JsonObject jsonObject, String key, Type typeOfSrc, T defaultValue) {
        if (jsonObject.has(key)) {
            try {
                return gson.fromJson(jsonObject.get(key), typeOfSrc);
            } catch (Exception e) {
                AppLog.e(e);
            }
        }
        return defaultValue;
    }

    public static <T> T getAsObject(String json, Class<T> clazz, T defaultValue) {
        if (json != null) {
            try {
                return gson.fromJson(json, clazz);
            } catch (Exception e) {
                AppLog.e(e);
            }
        }
        return defaultValue;
    }

    public static <T> T getAsObject(String json, Type typeOfSrc, T defaultValue) {
        if (json != null) {
            try {
                return gson.fromJson(json, typeOfSrc);
            } catch (Exception e) {
                AppLog.e(e);
            }
        }
        return defaultValue;
    }

    public static int getAsInt(JsonObject jsonObject, String key, int defaultValue) {
        if (jsonObject.has(key)) {
            try {
                return jsonObject.get(key).getAsInt();
            } catch (Exception e) {
                AppLog.e(e);
            }
        }
        return defaultValue;
    }

    public static float getAsFloat(JsonObject jsonObject, String key, float defaultValue) {
        if (jsonObject.has(key)) {
            try {
                return jsonObject.get(key).getAsFloat();
            } catch (Exception e) {
                AppLog.e(e);
            }
        }
        return defaultValue;
    }

    public static long getAsLong(JsonObject jsonObject, String key, long defaultValue) {
        if (jsonObject.has(key)) {
            try {
                return jsonObject.get(key).getAsLong();
            } catch (Exception e) {
                AppLog.e(e);
            }
        }
        return defaultValue;
    }

    public static double getAsDouble(JsonObject jsonObject, String key, double defaultValue) {
        if (jsonObject.has(key)) {
            try {
                return jsonObject.get(key).getAsDouble();
            } catch (Exception e) {
                AppLog.e(e);
            }
        }
        return defaultValue;
    }

    public static boolean getAsBoolean(JsonObject jsonObject, String key, boolean defaultValue) {
        if (jsonObject.has(key)) {
            try {
                return jsonObject.get(key).getAsBoolean();
            } catch (Exception e) {
                AppLog.e(e);
            }
        }
        return defaultValue;
    }


    public static String getAsString(JsonObject jsonObject, String key, String defaultValue) {
        if (jsonObject.has(key)) {
            try {
                return jsonObject.get(key).getAsString();
            } catch (Exception e) {
                AppLog.e(e);
            }
        }
        return defaultValue;
    }


}
