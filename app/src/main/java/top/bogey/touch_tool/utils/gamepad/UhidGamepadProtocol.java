package top.bogey.touch_tool.utils.gamepad;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/**
 * UHID 虚拟手柄的字节层协议：标准 HID 手柄报告描述符 + Linux uhid 事件打包。
 * 只做纯计算，真正的 /dev/uhid 读写放在特权进程的宿主里，便于单测。
 */
public final class UhidGamepadProtocol {
    public static final int UHID_CREATE2 = 11;
    public static final int UHID_INPUT2 = 12;
    public static final int UHID_GET_REPORT = 9;

    // Linux uhid.h：BUS_USB 让 Android 按普通 USB 手柄枚举；vendor/product 用测试区间
    public static final int BUS_USB = 0x03;
    public static final int VENDOR_ID = 0x0B05;
    public static final int PRODUCT_ID = 0x7900;

    public static final String NAME_PREFIX = "TouchTool Virtual Pad";
    public static final String PORT_PREFIX = "touch-tool-pad:";

    // 16 字节按钮 + 1 字节 hat(4bit)+padding(4bit) + 4 个 16 位摇杆轴 + 两个 8 位扳机
    public static final int REPORT_LENGTH = 13;

    // 面键按物理位置：1=A(下方)、2=B(右侧)、4=X(左侧)、5=Y(上方)，6/7=L1/R1，9/10=L2/R2，
    // 11/12=Select/Start，14/15=L3/R3；3/6 号按钮（C/Z）本目录不用。
    private static final byte[] DESCRIPTOR = new byte[]{
            0x05, 0x01, 0x09, 0x05, (byte) 0xA1, 0x01,
            0x15, 0x00, 0x25, 0x01, 0x35, 0x00, 0x45, 0x01, 0x75, 0x01, (byte) 0x95, 0x10,
            0x05, 0x09, 0x19, 0x01, 0x29, 0x10, (byte) 0x81, 0x02,
            0x05, 0x01, 0x25, 0x07, 0x46, 0x3B, 0x01, 0x75, 0x04, (byte) 0x95, 0x01, 0x65, 0x14,
            0x09, 0x39, (byte) 0x81, 0x42, 0x65, 0x00,
            0x75, 0x04, (byte) 0x95, 0x01, (byte) 0x81, 0x03,
            0x05, 0x01, 0x09, 0x30, 0x09, 0x31, 0x09, 0x32, 0x09, 0x35,
            0x16, 0x00, (byte) 0x80, 0x26, (byte) 0xFF, 0x7F, 0x75, 0x10, (byte) 0x95, 0x04, (byte) 0x81, 0x02,
            0x05, 0x02, 0x09, (byte) 0xC4, 0x09, (byte) 0xC5, 0x15, 0x00, 0x26, (byte) 0xFF, 0x00,
            0x75, 0x08, (byte) 0x95, 0x02, (byte) 0x81, 0x02,
            (byte) 0xC0
    };

    private UhidGamepadProtocol() {
    }

    public static byte[] descriptor() {
        return DESCRIPTOR.clone();
    }

    // 日志键码（GamepadButton 逻辑键）的规范位，与 HID 报告里的按钮位不是同一套
    public static int canonicalMask(GamepadButton button) {
        if (button == null) return 0;
        return switch (button) {
            case BUTTON_SOUTH -> 1 << 0;
            case BUTTON_EAST -> 1 << 1;
            case BUTTON_WEST -> 1 << 2;
            case BUTTON_NORTH -> 1 << 3;
            case SHOULDER_LEFT -> 1 << 4;
            case SHOULDER_RIGHT -> 1 << 5;
            case TRIGGER_LEFT -> 1 << 6;
            case TRIGGER_RIGHT -> 1 << 7;
            case STICK_LEFT -> 1 << 8;
            case STICK_RIGHT -> 1 << 9;
            case START -> 1 << 10;
            case SELECT -> 1 << 11;
            case DPAD_UP -> 1 << 12;
            case DPAD_DOWN -> 1 << 13;
            case DPAD_LEFT -> 1 << 14;
            case DPAD_RIGHT -> 1 << 15;
            default -> 0;
        };
    }

    public static byte[] create2(String name, String phys) {
        byte[] desc = DESCRIPTOR;
        ByteBuffer buffer = ByteBuffer.allocate(280 + desc.length).order(ByteOrder.LITTLE_ENDIAN);
        buffer.putInt(UHID_CREATE2);
        byte[] nameBytes = (name == null || name.isEmpty() ? NAME_PREFIX : name).getBytes(StandardCharsets.UTF_8);
        buffer.put(nameBytes, 0, Math.min(nameBytes.length, 127));
        buffer.position(4 + 128);
        byte[] physBytes = (phys == null ? "" : phys).getBytes(StandardCharsets.US_ASCII);
        buffer.put(physBytes, 0, Math.min(physBytes.length, 63));
        buffer.position(4 + 256);
        buffer.putShort((short) desc.length);
        buffer.putShort((short) BUS_USB);
        buffer.putInt(VENDOR_ID);
        buffer.putInt(PRODUCT_ID);
        buffer.putInt(0);
        buffer.putInt(0);
        buffer.put(desc);
        return buffer.array();
    }

    public static byte[] input2(byte[] data) {
        ByteBuffer buffer = ByteBuffer.allocate(6 + data.length).order(ByteOrder.LITTLE_ENDIAN);
        buffer.putInt(UHID_INPUT2);
        buffer.putShort((short) data.length);
        buffer.put(data);
        return buffer.array();
    }

    /**
     * @param canonicalMask 规范按钮位（canonicalMask 的并集）
     * @param lx/ly/rx/ry    归一化摇杆值，[-1,1]
     * @param lt/rt          归一化扳机值，[0,1]
     */
    public static byte[] report(int canonicalMask, float lx, float ly, float rx, float ry, float lt, float rt) {
        int hidButtons = hidButtonBits(canonicalMask);
        int hat = hat(canonicalMask);
        ByteBuffer buffer = ByteBuffer.allocate(REPORT_LENGTH).order(ByteOrder.LITTLE_ENDIAN);
        buffer.putShort((short) (hidButtons & 0xFFFF));
        buffer.put((byte) ((hat & 0x0F) | 0xF0));
        buffer.putShort(axis(lx));
        buffer.putShort(axis(ly));
        buffer.putShort(axis(rx));
        buffer.putShort(axis(ry));
        buffer.put((byte) trigger(lt));
        buffer.put((byte) trigger(rt));
        return buffer.array();
    }

    // 规范位 → HID 按钮位（bit0 = HID button 1）
    public static int hidButtonBits(int canonicalMask) {
        int bits = 0;
        bits |= bit(canonicalMask, 1 << 0, 0);
        bits |= bit(canonicalMask, 1 << 1, 1);
        bits |= bit(canonicalMask, 1 << 2, 3);
        bits |= bit(canonicalMask, 1 << 3, 4);
        bits |= bit(canonicalMask, 1 << 4, 6);
        bits |= bit(canonicalMask, 1 << 5, 7);
        bits |= bit(canonicalMask, 1 << 6, 8);
        bits |= bit(canonicalMask, 1 << 7, 9);
        bits |= bit(canonicalMask, 1 << 8, 13);
        bits |= bit(canonicalMask, 1 << 9, 14);
        bits |= bit(canonicalMask, 1 << 10, 11);
        bits |= bit(canonicalMask, 1 << 11, 10);
        return bits;
    }

    // HID hat：0 上、1 右上、2 右、3 右下、4 下、5 左下、6 左、7 左上；0x0F 回中
    public static int hat(int canonicalMask) {
        boolean up = (canonicalMask & (1 << 12)) != 0;
        boolean down = (canonicalMask & (1 << 13)) != 0;
        boolean left = (canonicalMask & (1 << 14)) != 0;
        boolean right = (canonicalMask & (1 << 15)) != 0;
        if (up == down && left == right) return 0x0F;
        if (up) return left ? 7 : right ? 1 : 0;
        if (down) return left ? 5 : right ? 3 : 4;
        return left ? 6 : 2;
    }

    private static int bit(int mask, int canonical, int hid) {
        return (mask & canonical) == 0 ? 0 : 1 << hid;
    }

    private static short axis(float value) {
        float clamped = Math.max(-1f, Math.min(1f, value));
        return (short) Math.round(clamped * 32767f);
    }

    private static int trigger(float value) {
        return Math.round(Math.max(0f, Math.min(1f, value)) * 255f);
    }
}
