package top.bogey.touch_tool.utils.gamepad;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.InputDevice;

import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

// 手柄映射状态机：去重、交错释放、扳机迟滞、摇杆方向与回中、长按阈值、断连清理
public class GamepadMapperTest {
    private static final GamepadDevice DEVICE = new GamepadDevice(1, "pad-descriptor", "Test Pad");

    private final List<GamepadEvent> events = new ArrayList<>();
    private final List<String> analogs = new ArrayList<>();
    private GamepadMapper mapper;

    @Before
    public void setUp() {
        events.clear();
        analogs.clear();
        mapper = new GamepadMapper();
        mapper.setListener(new GamepadMapper.Listener() {
            @Override
            public void onEvent(GamepadEvent event) {
                events.add(event);
            }

            @Override
            public void onAnalog(GamepadDevice device, GamepadButton button, float value) {
                analogs.add(button + "@" + value);
            }
        });
    }

    @Test
    public void faceButtonPressRelease() {
        assertTrue(mapper.onKey(DEVICE, KeyEvent.KEYCODE_BUTTON_A, true, 0, 1000));
        assertTrue(mapper.onKey(DEVICE, KeyEvent.KEYCODE_BUTTON_A, false, 0, 1150));

        assertEquals(2, events.size());
        assertEquals(GamepadButton.BUTTON_SOUTH, events.get(0).button());
        assertEquals(GamepadEvent.Kind.PRESS, events.get(0).kind());
        assertEquals(GamepadEvent.Source.KEY, events.get(0).source());
        assertEquals(GamepadEvent.Kind.RELEASE, events.get(1).kind());
        assertEquals(150, events.get(1).holdMs());
        assertFalse(mapper.isHeld(DEVICE.id(), GamepadButton.BUTTON_SOUTH));
    }

    @Test
    public void repeatEventsOnlyKeepState() {
        mapper.onKey(DEVICE, KeyEvent.KEYCODE_BUTTON_A, true, 0, 0);
        mapper.onKey(DEVICE, KeyEvent.KEYCODE_BUTTON_A, true, 3, 50);
        mapper.onKey(DEVICE, KeyEvent.KEYCODE_BUTTON_A, true, 8, 120);

        assertEquals(1, events.size());
        assertEquals(GamepadEvent.Kind.PRESS, events.get(0).kind());
    }

    @Test
    public void unmappedKeyIsIgnored() {
        assertFalse(mapper.onKey(DEVICE, KeyEvent.KEYCODE_BACK, true, 0, 0));
        assertFalse(mapper.onKey(DEVICE, KeyEvent.KEYCODE_VOLUME_UP, true, 0, 0));
        assertTrue(events.isEmpty());
    }

    // 同一次 D-pad 按压：键值先到、轴值后到，只产生一次按下/松开
    @Test
    public void dpadKeyThenHatProducesSinglePair() {
        mapper.onKey(DEVICE, KeyEvent.KEYCODE_DPAD_UP, true, 0, 0);
        mapper.onHat(DEVICE, 0f, -1f, 10);
        mapper.onKey(DEVICE, KeyEvent.KEYCODE_DPAD_UP, false, 0, 20);
        mapper.onHat(DEVICE, 0f, 0f, 30);

        assertEquals(2, events.size());
        assertEquals(GamepadButton.DPAD_UP, events.get(0).button());
        assertEquals(GamepadEvent.Kind.PRESS, events.get(0).kind());
        assertEquals(GamepadEvent.Kind.RELEASE, events.get(1).kind());
    }

    // 反向顺序：轴值先到、键值先释放，仍只有一对事件
    @Test
    public void hatThenDpadKeyReleasesOnce() {
        mapper.onHat(DEVICE, 0f, -1f, 0);
        mapper.onKey(DEVICE, KeyEvent.KEYCODE_DPAD_UP, true, 0, 10);
        mapper.onHat(DEVICE, 0f, 0f, 20);
        mapper.onKey(DEVICE, KeyEvent.KEYCODE_DPAD_UP, false, 0, 30);

        assertEquals(2, events.size());
        assertEquals(GamepadEvent.Kind.PRESS, events.get(0).kind());
        assertEquals(GamepadEvent.Source.HAT, events.get(0).source());
        assertEquals(GamepadEvent.Kind.RELEASE, events.get(1).kind());
    }

    // 扳机：数字键与轴值合并成一个逻辑扳机，按 0.60/0.40 迟滞
    @Test
    public void triggerMergesDigitalAndAnalogWithHysteresis() {
        mapper.onTriggerAxis(DEVICE, MotionEvent.AXIS_LTRIGGER, 0.50f, 0);
        assertEquals(0, events.size());

        mapper.onTriggerAxis(DEVICE, MotionEvent.AXIS_LTRIGGER, 0.61f, 10);
        assertEquals(1, events.size());
        assertEquals(GamepadButton.TRIGGER_LEFT, events.get(0).button());

        // 数字键再按下不应重复触发
        mapper.onKey(DEVICE, KeyEvent.KEYCODE_BUTTON_L2, true, 0, 20);
        assertEquals(1, events.size());

        // 数字键松开、轴值 0.45 仍高于释放阈值，保持按下
        mapper.onKey(DEVICE, KeyEvent.KEYCODE_BUTTON_L2, false, 0, 30);
        mapper.onTriggerAxis(DEVICE, MotionEvent.AXIS_LTRIGGER, 0.45f, 40);
        assertEquals(1, events.size());

        mapper.onTriggerAxis(DEVICE, MotionEvent.AXIS_LTRIGGER, 0.40f, 50);
        assertEquals(2, events.size());
        assertEquals(GamepadEvent.Kind.RELEASE, events.get(1).kind());
    }

    @Test
    public void triggerDigitalOnly() {
        mapper.onKey(DEVICE, KeyEvent.KEYCODE_BUTTON_R2, true, 0, 0);
        mapper.onKey(DEVICE, KeyEvent.KEYCODE_BUTTON_R2, false, 0, 20);

        assertEquals(2, events.size());
        assertEquals(GamepadButton.TRIGGER_RIGHT, events.get(0).button());
        assertEquals(GamepadEvent.Kind.RELEASE, events.get(1).kind());
    }

    @Test
    public void stickDirectionUsesHysteresisAndSwitchesOnce() {
        mapper.onStick(DEVICE, true, 0f, -0.60f, 0);
        assertEquals(1, events.size());
        assertEquals(GamepadButton.STICK_LEFT_UP, events.get(0).button());

        // 回落到方向阈值以下但在释放阈值以上：保持方向
        mapper.onStick(DEVICE, true, 0f, -0.40f, 10);
        assertEquals(1, events.size());
        assertTrue(analogs.stream().anyMatch(text -> text.startsWith("STICK_LEFT_UP@")));

        // 换方向：先松开旧方向，再按下新方向
        mapper.onStick(DEVICE, true, 0.7f, -0.2f, 20);
        assertEquals(3, events.size());
        assertEquals(GamepadEvent.Kind.RELEASE, events.get(1).kind());
        assertEquals(GamepadButton.STICK_LEFT_UP, events.get(1).button());
        assertEquals(GamepadButton.STICK_LEFT_RIGHT, events.get(2).button());

        // 回中
        mapper.onStick(DEVICE, true, 0.1f, 0.1f, 30);
        assertEquals(4, events.size());
        assertEquals(GamepadEvent.Kind.RELEASE, events.get(3).kind());
        assertEquals(GamepadButton.STICK_LEFT_RIGHT, events.get(3).button());
    }

    // 方向在释放阈值与按下阈值之间变化：先释放、不立刻按下，等再次越过按下阈值
    @Test
    public void stickDirectionInDeadBandOnlyReleases() {
        mapper.onStick(DEVICE, false, 0f, -0.60f, 0);
        assertEquals(1, events.size());

        mapper.onStick(DEVICE, false, 0.45f, 0f, 10);
        assertEquals(2, events.size());
        assertEquals(GamepadEvent.Kind.RELEASE, events.get(1).kind());

        mapper.onStick(DEVICE, false, 0.45f, 0f, 20);
        assertEquals(2, events.size());

        mapper.onStick(DEVICE, false, 0.7f, 0f, 30);
        assertEquals(3, events.size());
        assertEquals(GamepadButton.STICK_RIGHT_RIGHT, events.get(2).button());
    }

    @Test
    public void longPressFiresOncePerThreshold() {
        mapper.setLongPressThresholds(List.of(300L, 800L));
        mapper.onKey(DEVICE, KeyEvent.KEYCODE_BUTTON_A, true, 0, 0);

        assertEquals(300, mapper.nextDeadline(0));
        mapper.tick(299);
        assertEquals(1, events.size());

        mapper.tick(300);
        assertEquals(2, events.size());
        assertEquals(GamepadEvent.Kind.LONG_PRESS, events.get(1).kind());
        assertEquals(300, events.get(1).holdMs());
        assertEquals(800, mapper.nextDeadline(300));

        mapper.tick(800);
        assertEquals(3, events.size());
        assertEquals(800, events.get(2).holdMs());

        mapper.tick(1500);
        assertEquals(3, events.size());

        mapper.onKey(DEVICE, KeyEvent.KEYCODE_BUTTON_A, false, 0, 900);
        assertEquals(4, events.size());
        assertEquals(GamepadEvent.Kind.RELEASE, events.get(3).kind());
        assertEquals(900, events.get(3).holdMs());
        assertEquals(Long.MAX_VALUE, mapper.nextDeadline(900));
    }

    @Test
    public void defaultLongPressThresholdIsRestored() {
        mapper.setLongPressThresholds(List.of());
        assertEquals(1, mapper.getLongPressThresholds().size());
        assertEquals(GamepadMapper.DEFAULT_LONG_PRESS_MS, mapper.getLongPressThresholds().first().longValue());
    }

    // 断连：直接清掉按住状态与计时，不补发松开；重连后再次按下能正常触发
    @Test
    public void deviceRemovalClearsHeldStateWithoutRelease() {
        mapper.onKey(DEVICE, KeyEvent.KEYCODE_BUTTON_A, true, 0, 0);
        mapper.onDeviceRemoved(DEVICE.id());

        mapper.tick(1000);
        assertEquals(1, events.size());
        assertEquals(Long.MAX_VALUE, mapper.nextDeadline(1000));
        assertFalse(mapper.isHeld(DEVICE.id(), GamepadButton.BUTTON_SOUTH));

        mapper.onKey(DEVICE, KeyEvent.KEYCODE_BUTTON_A, true, 0, 2000);
        assertEquals(2, events.size());
        assertEquals(GamepadEvent.Kind.PRESS, events.get(1).kind());
    }

    @Test
    public void resetClearsEverything() {
        mapper.onKey(DEVICE, KeyEvent.KEYCODE_BUTTON_A, true, 0, 0);
        mapper.reset();

        mapper.tick(500);
        assertEquals(1, events.size());
        assertEquals(Long.MAX_VALUE, mapper.nextDeadline(1000));
    }

    @Test
    public void unknownButtonCodeReturnsNull() {
        assertNull(GamepadButton.fromCode("NOT_A_BUTTON"));
        assertNull(GamepadButton.fromCode(""));
        assertEquals(GamepadButton.BUTTON_SOUTH, GamepadButton.fromCode("BUTTON_SOUTH"));
    }

    // 来源判断必须按完整来源位比较：键盘/DPAD 遥控器也带 SOURCE_CLASS_BUTTON 位，不能被当成手柄
    @Test
    public void sourceFilterExcludesKeyboardsAndRemotes() {
        assertFalse(GamepadInputManager.isGamepadSources(InputDevice.SOURCE_KEYBOARD));
        assertFalse(GamepadInputManager.isGamepadSources(InputDevice.SOURCE_DPAD));
        assertFalse(GamepadInputManager.isGamepadSources(InputDevice.SOURCE_TOUCHSCREEN));
        assertFalse(GamepadInputManager.isGamepadSources(InputDevice.SOURCE_MOUSE));
        assertTrue(GamepadInputManager.isGamepadSources(InputDevice.SOURCE_GAMEPAD));
        assertTrue(GamepadInputManager.isGamepadSources(InputDevice.SOURCE_JOYSTICK));
        assertTrue(GamepadInputManager.isGamepadSources(InputDevice.SOURCE_GAMEPAD | InputDevice.SOURCE_JOYSTICK));
    }

    // 目录里一个键码/轴只能归属一个逻辑键，否则运行期映射会随机落到枚举顺序靠前的那个
    @Test
    public void catalogKeyCodeAndAxisAreUnique() {
        Set<Integer> keyCodes = new HashSet<>();
        Set<Integer> axes = new HashSet<>();
        for (GamepadButton button : GamepadButton.values()) {
            for (int keyCode : button.getKeyCodes()) {
                assertTrue("重复键码 " + keyCode + " @ " + button, keyCodes.add(keyCode));
                assertEquals(button, GamepadButton.fromKeyCode(keyCode));
            }
            for (int axis : button.getTriggerAxes()) {
                assertTrue("重复扳机轴 " + axis + " @ " + button, axes.add(axis));
                assertEquals(button, GamepadButton.fromTriggerAxis(axis));
            }
        }
        assertFalse(keyCodes.isEmpty());
        assertTrue(axes.contains(MotionEvent.AXIS_LTRIGGER));
        assertTrue(axes.contains(MotionEvent.AXIS_RTRIGGER));
    }
}
