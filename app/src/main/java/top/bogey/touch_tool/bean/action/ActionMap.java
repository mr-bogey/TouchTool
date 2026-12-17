package top.bogey.touch_tool.bean.action;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;

public class ActionMap {

    public static List<ActionType> getTypes(ActionGroupType groupType) {
        ArrayList<ActionType> list = new ArrayList<>();
        switch (groupType) {
            case START -> list.addAll(Arrays.asList(
                    ActionType.MANUAL_START,
                    ActionType.APPLICATION_START,
                    ActionType.APPLICATION_QUIT_START,
                    ActionType.APPLICATION_FREEFORM_START,
                    ActionType.TIME_START,
                    ActionType.COUNTDOWN_START,
                    ActionType.CRON_TRIGGER,
                    ActionType.CUSTOM_START,
                    ActionType.CUSTOM_END
            ));

            case EVENT -> list.addAll(Arrays.asList(
                    ActionType.NOTIFICATION_START,
                    ActionType.NETWORK_START,
                    ActionType.BATTERY_START,
                    ActionType.SCREEN_START,
                    ActionType.INVERT_START,
                    ActionType.BLUETOOTH_START,
                    ActionType.RECEIVED_SHARE_START,
                    ActionType.BROADCAST_START,
                    ActionType.OUT_CALL_START,
                    ActionType.UDP_RECEIVE_START,
                    ActionType.VARIABLE_CHANGE_START,
                    ActionType.HTTP_SERVER_START,
                    ActionType.SUNRISE_SUNSET_START,
                    ActionType.SENSOR_START,
                    ActionType.VOLUME_KEY_START,
                    ActionType.MEDIA_BUTTON_START,
                    ActionType.GAMEPAD_START,
                    ActionType.APPLICATION_INSTALLED_START,
                    ActionType.LOGCAT_START
            ));

            case LOGIC -> list.addAll(Arrays.asList(
                    ActionType.IF_LOGIC,
                    ActionType.WAIT_IF_LOGIC,
                    ActionType.FOR_LOGIC,
                    ActionType.WHILE_LOGIC,
                    ActionType.RANDOM_LOGIC,
                    ActionType.SEQUENCE_LOGIC,
                    ActionType.PARALLEL_LOGIC,
                    ActionType.SWITCH_LOGIC,
                    ActionType.CHOICE_LOGIC,
                    ActionType.WAIT_NODE,
                    ActionType.SELECTION_DIALOG,
                    ActionType.SCRIPT
            ));

            case NORMAL -> list.addAll(Arrays.asList(
                    ActionType.DELAY,
                    ActionType.WAIT_SCREEN_CHANGE,

                    ActionType.LOG,
                    ActionType.STICK,
                    ActionType.CLOSE_STICK,

                    ActionType.INPUT_CONFIG,
                    ActionType.SHOW_TEXT
            ));

            case TASK -> list.addAll(Arrays.asList(
                    ActionType.STOP_TASK,
                    ActionType.SWITCH_TASK,
                    ActionType.IS_TASK_RUNNING,
                    ActionType.GET_ALL_RUNNING_TASK
            ));

            case CLICK -> list.addAll(Arrays.asList(
                    ActionType.TOUCH,
                    ActionType.TOUCH_POINT,
                    ActionType.NODE_TOUCH,
                    ActionType.TOUCH_IMAGE,
                    ActionType.TOUCH_COLOR
            ));

            case GESTURE -> list.addAll(Arrays.asList(
                    ActionType.GESTURE,
                    ActionType.MULTI_TOUCH_GESTURE
            ));

            case APP -> list.addAll(Arrays.asList(
                    ActionType.OPEN_APP,
                    ActionType.OPEN_URI_SCHEME,
                    ActionType.OPEN_SHORTCUT,
                    ActionType.GET_CURRENT_APPLICATION,
                    ActionType.CHECK_IN_APPLICATION,
                    ActionType.STRING_TO_APP,
                    ActionType.WAIT_IN_APPLICATION,
                    ActionType.WAIT_FREEFORM,
                    // 虚拟屏：运行中切屏（D2）与「投到虚拟屏并保持」（F1）
                    ActionType.MOVE_APP_DISPLAY,
                    ActionType.HOME_TAKEOVER,
                    ActionType.CAST_APP
            ));

            case SYSTEM -> list.addAll(Arrays.asList(
                    ActionType.SHELL,
                    ActionType.SHARE_TO,
                    ActionType.SYSTEM_KEY,
                    ActionType.SEND_GAMEPAD_INPUT,
                    ActionType.SYSTEM_SETTING,

                    ActionType.SWITCH_SCREEN,
                    ActionType.SCREEN_OFF,
                    ActionType.INVERT_STATE,
                    ActionType.GET_SCREEN_STATUS,

                    ActionType.SWITCH_CAPTURE,
                    ActionType.CHECK_CAPTURE_READY,

                    ActionType.GET_BATTERY_STATUS,

                    ActionType.GET_VOLUME,
                    ActionType.SET_VOLUME,

                    ActionType.GET_CURRENT_DATE,
                    ActionType.GET_CURRENT_TIME,

                    ActionType.SENSOR_WATCH
            ));

            case MESSAGE -> list.addAll(Arrays.asList(
                    ActionType.SEND_NOTIFICATION,
                    ActionType.NOTIFICATION_REPLY,
                    ActionType.NOTIFICATION_BUTTON,
                    ActionType.NOTIFICATION_CLEAR,
                    ActionType.SEND_TOAST,
                    ActionType.SEND_BROADCAST
            ));

            case MEDIA -> list.addAll(Arrays.asList(
                    ActionType.PLAY_RINGTONE,
                    ActionType.STOP_RINGTONE,
                    ActionType.TEXT_TO_SPEECH,
                    ActionType.VIBRATE
            ));

            case NETWORK -> list.addAll(Arrays.asList(
                    ActionType.HTTP_REQUEST,
                    ActionType.UDP_SEND,
                    ActionType.HTTP_SERVER_RESPONSE,
                    ActionType.LLM_QUERY,

                    ActionType.WS_CONNECT,
                    ActionType.WS_SEND,
                    ActionType.WS_RECEIVE,
                    ActionType.WS_CLOSE,

                    ActionType.GET_NETWORK_STATUS,
                    ActionType.GET_WIFI_INFO,
                    ActionType.GET_BLUETOOTH_DEVICES,
                    ActionType.CONNECT_WIFI,
                    ActionType.CONNECT_BLUETOOTH
            ));

            case CLIPBOARD -> list.addAll(Arrays.asList(
                    ActionType.WRITE_TO_CLIPBOARD,
                    ActionType.READ_FROM_CLIPBOARD
            ));

            case NUMBER -> list.addAll(Arrays.asList(
                    ActionType.NUMBER_ADD,
                    ActionType.NUMBER_SUB,
                    ActionType.NUMBER_MUL,
                    ActionType.NUMBER_DIV,
                    ActionType.NUMBER_MOD,
                    ActionType.NUMBER_GREATER,
                    ActionType.NUMBER_RANDOM,
                    ActionType.NUMBER_TO_INT,
                    ActionType.NUMBER_ABS,

                    ActionType.CHECK_NUMBER_IN_VALUE_AREA,
                    ActionType.NUMBER_TO_VALUE_AREA,

                    ActionType.MATH_EXPRESSION
            ));

            case STRING -> list.addAll(Arrays.asList(
                    ActionType.STRING_TO_NUMBER,
                    ActionType.STRING_APPEND,
                    ActionType.STRING_SUBSTRING,
                    ActionType.STRING_REGEX,
                    ActionType.STRING_SPLIT,
                    ActionType.STRING_EQUAL,
                    ActionType.STRING_REPLACE,
                    ActionType.STRING_ENCODE,
                    ActionType.STRING_DECODE,
                    ActionType.STRING_ENCRYPT,
                    ActionType.CRYPTO,
                    ActionType.PARSE_JSON,
                    ActionType.STRING_FROM_OBJECT,
                    ActionType.STRING_TO_SINGLE_SELECT
            ));

            case RECOGNIZE -> list.addAll(Arrays.asList(
                    ActionType.GET_OCR_TEXT,
                    ActionType.FIND_OCR_TEXT,
                    ActionType.IS_OCR_TEXT_EXIST,
                    ActionType.READ_SCREEN_TEXT,
                    ActionType.PARSE_BARCODE,
                    ActionType.SPEECH_RECOGNIZE
            ));

             case BOOLEAN -> list.addAll(Arrays.asList(
                      ActionType.BOOLEAN_AND,
                       ActionType.BOOLEAN_NOT
             ));

            case NODE -> list.addAll(Arrays.asList(
                    ActionType.FIND_NODE,
                    ActionType.IS_NODE_EXIST,
                    ActionType.GET_NODE_INFO,
                    ActionType.GET_NODE_CHILDREN,
                    ActionType.GET_NODE_PARENT,
                    ActionType.GET_WINDOWS,
                    ActionType.CHECK_NODE_VALID,

                    ActionType.TOUCH_NODE_FIND
            ));

            case NODE_OPERATE -> list.addAll(Arrays.asList(
                    ActionType.NODE_TOUCH,
                    ActionType.EDITTEXT_INPUT,
                    ActionType.EDITTEXT_PASTE,
                    ActionType.PICK_NODE,
                    ActionType.SCROLL_CONTAINER,
                    ActionType.GET_VIEW_TEXT,
                    ActionType.EXPORT_UI_TREE
            ));

            case IMAGE -> list.addAll(Arrays.asList(
                    ActionType.GET_IMAGE,
                    ActionType.LOAD_IMAGE,
                    ActionType.CROP_IMAGE,
                    ActionType.RESIZE_IMAGE,
                    ActionType.SAVE_IMAGE,
                    ActionType.FIND_IMAGE,
                    ActionType.FIND_IMAGES,
                    ActionType.FIND_IMAGE_BATCH,
                    ActionType.IS_IMAGE_EXIST,
                    ActionType.TOUCH_IMAGE,
                    ActionType.YOLO_DETECT
            ));

            case QRCODE -> list.addAll(Arrays.asList(
                    ActionType.CREATE_QRCODE,
                    ActionType.PARSE_QRCODE
            ));

            case COLOR -> list.addAll(Arrays.asList(
                    ActionType.GET_COLOR,
                    ActionType.FIND_COLORS,
                    ActionType.FIND_MULTI_COLORS,
                    ActionType.IS_COLOR_EXIST,
                    ActionType.COLOR_EQUAL,
                    ActionType.TOUCH_COLOR
            ));

            case AREA -> list.addAll(Arrays.asList(
                    ActionType.AREA_TO_INT,
                    ActionType.AREA_FROM_INT,
                    ActionType.AREA_OFFSET,
                    ActionType.CHECK_AREA_CONTAIN_POS,
                    ActionType.CHECK_AREA_RELATION,
                    ActionType.GET_AREA_INTERSECTION,
                    ActionType.GET_AREA_CENTER,
                    ActionType.GET_AREA_RANDOM,
                    ActionType.PICK_AREA,
                    ActionType.MARK_AREA
            ));

            case POINT -> list.addAll(Arrays.asList(
                    ActionType.POINT_FROM_INT,
                    ActionType.POINT_TO_INT,
                    ActionType.POINT_OFFSET,
                    ActionType.POINT_TO_TOUCH,
                    ActionType.POINTS_TO_TOUCH,
                    ActionType.TOUCH,
                    ActionType.TOUCH_POINT
            ));

            case LIST -> list.addAll(Arrays.asList(
                    ActionType.LIST_MAKE,
                    ActionType.LIST_FOREACH,
                    ActionType.LIST_ADD,
                    ActionType.LIST_GET,
                    ActionType.LIST_CHOICE,
                    ActionType.LIST_SET,
                    ActionType.LIST_SIZE,
                    ActionType.LIST_IS_EMPTY,
                    ActionType.LIST_CONTAIN,
                    ActionType.LIST_REMOVE,
                    ActionType.LIST_REMOVE_OBJECT,
                    ActionType.LIST_APPEND,
                    ActionType.LIST_CLEAR,
                    ActionType.LIST_INDEX_OF,
                    ActionType.LIST_SUBLIST,
                    ActionType.LIST_SORT,
                    ActionType.LIST_REVERSE
            ));

            case MAP -> list.addAll(Arrays.asList(
                    ActionType.MAP_MAKE,
                    ActionType.MAP_FOREACH,
                    ActionType.MAP_GET,
                    ActionType.MAP_SIZE,
                    ActionType.MAP_IS_EMPTY,
                    ActionType.MAP_CONTAIN_KEY,
                    ActionType.MAP_CONTAIN_VALUE,
                    ActionType.MAP_SET,
                    ActionType.MAP_REMOVE,
                    ActionType.MAP_APPEND,
                    ActionType.MAP_CLEAR,
                    ActionType.MAP_KEYS,
                    ActionType.MAP_VALUES
            ));

            case THREAD -> list.addAll(Arrays.asList(
                    ActionType.MUTEX_LOCK,
                    ActionType.MUTEX_UNLOCK,
                    ActionType.ATOMIC_ADD,
                    ActionType.ASYNC,
                    ActionType.AWAIT_ASYNC,
                    ActionType.CANCEL_ASYNC
            ));

            case FILE -> list.addAll(Arrays.asList(
                    ActionType.READ_FILE,
                    ActionType.WRITE_FILE,
                    ActionType.FILE_EXISTS,
                    ActionType.DELETE_FILE,
                    ActionType.LIST_DIR,
                    ActionType.COPY_FILE,
                    ActionType.READ_FILE_LINE,
                    ActionType.READ_ALL_FILE_LINES,
                    ActionType.WRITE_FILE_LINE,
                    ActionType.CREATE_FILE,
                    ActionType.ZIP_ARCHIVE
            ));
        }
        return list;
    }

    public enum ActionGroupType {
        START, EVENT, LOGIC, NORMAL, TASK, CLICK, GESTURE, APP, SYSTEM, MESSAGE, MEDIA, NETWORK, CLIPBOARD,
        NUMBER, STRING, RECOGNIZE, BOOLEAN, NODE, NODE_OPERATE, IMAGE, QRCODE, COLOR, AREA, POINT, LIST, MAP, FILE, THREAD;

        public String getName() {
            String[] strings = MainApplication.getInstance().getResources().getStringArray(R.array.action_group);
            return strings[ordinal()];
        }
    }
}
