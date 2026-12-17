package top.bogey.touch_tool.utils.gamepad;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

public class UhidGamepadProtocolTest {

    @Test
    public void descriptorIsStableAndValidLength() {
        byte[] descriptor = UhidGamepadProtocol.descriptor();
        assertEquals(91, descriptor.length);
        assertEquals(0x05, descriptor[0] & 0xFF);
        assertEquals(0xC0, descriptor[descriptor.length - 1] & 0xFF);
    }

    @Test
    public void create2WritesHeaderAndDescriptor() {
        byte[] packet = UhidGamepadProtocol.create2("TouchTool Virtual Pad 3", "port:3");
        assertEquals(280 + 91, packet.length);
        ByteBuffer buffer = ByteBuffer.wrap(packet).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(UhidGamepadProtocol.UHID_CREATE2, buffer.getInt());
        assertEquals(UhidGamepadProtocol.BUS_USB, buffer.getShort(4 + 258) & 0xFFFF);
        assertEquals(91, buffer.getShort(4 + 256) & 0xFFFF);
        assertEquals(UhidGamepadProtocol.VENDOR_ID, buffer.getInt(264));
        assertEquals(UhidGamepadProtocol.PRODUCT_ID, buffer.getInt(268));
        byte[] descriptor = UhidGamepadProtocol.descriptor();
        byte[] payload = new byte[descriptor.length];
        buffer.position(280);
        buffer.get(payload);
        assertArrayEquals(descriptor, payload);
        String name = new String(packet, 4, 127).trim();
        assertEquals("TouchTool Virtual Pad 3", name);
        String phys = new String(packet, 4 + 128, 64).trim();
        assertEquals("port:3", phys);
    }

    @Test
    public void input2WrapsReport() {
        byte[] report = new byte[]{1, 2, 3};
        byte[] packet = UhidGamepadProtocol.input2(report);
        assertEquals(6 + 3, packet.length);
        ByteBuffer buffer = ByteBuffer.wrap(packet).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(UhidGamepadProtocol.UHID_INPUT2, buffer.getInt());
        assertEquals(3, buffer.getShort(4) & 0xFFFF);
        assertEquals(1, packet[6]);
        assertEquals(2, packet[7]);
        assertEquals(3, packet[8]);
    }

    @Test
    public void reportMapsFaceButtonAndCenterAxes() {
        int mask = UhidGamepadProtocol.canonicalMask(GamepadButton.BUTTON_SOUTH);
        byte[] report = UhidGamepadProtocol.report(mask, 0, 0, 0, 0, 0, 0);
        assertEquals(UhidGamepadProtocol.REPORT_LENGTH, report.length);
        assertEquals(0x01, report[0] & 0xFF);
        assertEquals(0x0F, report[2] & 0x0F);
        for (int i = 3; i < report.length; i++) {
            assertEquals(0, report[i]);
        }
    }

    @Test
    public void reportMapsShouldersTriggersAndThumbClicks() {
        int mask = 0;
        for (GamepadButton button : new GamepadButton[]{
                GamepadButton.SHOULDER_LEFT, GamepadButton.SHOULDER_RIGHT,
                GamepadButton.TRIGGER_LEFT, GamepadButton.TRIGGER_RIGHT,
                GamepadButton.STICK_LEFT, GamepadButton.STICK_RIGHT,
                GamepadButton.START, GamepadButton.SELECT}) {
            mask |= UhidGamepadProtocol.canonicalMask(button);
        }
        int hid = UhidGamepadProtocol.hidButtonBits(mask);
        // L1/R1/L2/R2/L3/R3 对应 HID 按钮 7/8/9/10/14/15，Start/Select 对应 12/11
        assertEquals((1 << 6) | (1 << 7) | (1 << 8) | (1 << 9)
                | (1 << 13) | (1 << 14) | (1 << 11) | (1 << 10), hid);
    }

    @Test
    public void hatCombinesOppositeDirections() {
        int up = UhidGamepadProtocol.canonicalMask(GamepadButton.DPAD_UP);
        int down = UhidGamepadProtocol.canonicalMask(GamepadButton.DPAD_DOWN);
        int left = UhidGamepadProtocol.canonicalMask(GamepadButton.DPAD_LEFT);
        int right = UhidGamepadProtocol.canonicalMask(GamepadButton.DPAD_RIGHT);
        assertEquals(0, UhidGamepadProtocol.hat(up));
        assertEquals(2, UhidGamepadProtocol.hat(right));
        assertEquals(1, UhidGamepadProtocol.hat(up | right));
        assertEquals(7, UhidGamepadProtocol.hat(up | left));
        assertEquals(5, UhidGamepadProtocol.hat(down | left));
        assertEquals(0x0F, UhidGamepadProtocol.hat(up | down));
        assertEquals(0x0F, UhidGamepadProtocol.hat(left | right));
        assertEquals(0x0F, UhidGamepadProtocol.hat(up | down | left | right));
    }

    @Test
    public void stickAndTriggerValuesAreClampedAndScaled() {
        byte[] report = UhidGamepadProtocol.report(0, 1f, -1f, 0.5f, -0.5f, 1f, 1f);
        ByteBuffer buffer = ByteBuffer.wrap(report).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(32767, buffer.getShort(3));
        assertEquals(-32767, buffer.getShort(5));
        assertEquals(16384, buffer.getShort(7));
        assertEquals(-16383, buffer.getShort(9));
        assertEquals(255, buffer.get(11) & 0xFF);
        assertEquals(255, buffer.get(12) & 0xFF);

        byte[] clamped = UhidGamepadProtocol.report(0, 2f, -2f, 0, 0, -1f, 2f);
        buffer = ByteBuffer.wrap(clamped).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(32767, buffer.getShort(3));
        assertEquals(-32767, buffer.getShort(5));
        assertEquals(0, buffer.get(11) & 0xFF);
        assertEquals(255, buffer.get(12) & 0xFF);
    }

    @Test
    public void canonicalMaskIsUniquePerPhysicalButton() {
        int seen = 0;
        GamepadButton[] physical = {
                GamepadButton.BUTTON_SOUTH, GamepadButton.BUTTON_EAST,
                GamepadButton.BUTTON_WEST, GamepadButton.BUTTON_NORTH,
                GamepadButton.DPAD_UP, GamepadButton.DPAD_DOWN,
                GamepadButton.DPAD_LEFT, GamepadButton.DPAD_RIGHT,
                GamepadButton.SHOULDER_LEFT, GamepadButton.SHOULDER_RIGHT,
                GamepadButton.TRIGGER_LEFT, GamepadButton.TRIGGER_RIGHT,
                GamepadButton.STICK_LEFT, GamepadButton.STICK_RIGHT,
                GamepadButton.START, GamepadButton.SELECT
        };
        for (GamepadButton button : physical) {
            int mask = UhidGamepadProtocol.canonicalMask(button);
            assertEquals("重复位 " + button, 0, seen & mask);
            seen |= mask;
        }
        assertEquals(0xFFFF, seen);
        assertEquals(0, UhidGamepadProtocol.canonicalMask(GamepadButton.STICK_LEFT_UP));
    }
}
