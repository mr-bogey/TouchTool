package top.bogey.touch_tool.service.display;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

// 按屏命令（E3）：白名单、参数注入与命令注入防护
public class DisplayCommandTest {
    @Test
    public void inputGetsDisplayFlagAndScreencapRejected() {
        DisplayCommand.Result tap = DisplayCommand.build(3, "input tap 100 200");
        assertTrue(tap.allowed);
        assertEquals("input -d 3 tap 100 200", tap.command);

        // screencap 的 -d 是 SurfaceFlinger 物理 display id，不是逻辑 displayId：
        // 直接注入会报 "Display Id '3' is not valid"，所以按屏命令通道不放行。
        DisplayCommand.Result capture = DisplayCommand.build(3, "screencap -p /sdcard/a.png");
        assertFalse(capture.allowed);
        assertNull(capture.command);
        assertTrue(capture.reason.contains("SurfaceFlinger"));
    }

    @Test
    public void amStartGetsDisplayOption() {
        DisplayCommand.Result result = DisplayCommand.build(2, "am start -n com.example/.Main");
        assertTrue(result.allowed);
        assertEquals("am start --display 2 -n com.example/.Main", result.command);
        // 已经带 --display 的不重复注入
        assertEquals("am start --display 5 -n com.example/.Main",
                DisplayCommand.build(2, "am start --display 5 -n com.example/.Main").command);
        // 非启动子命令不注入 display
        assertEquals("am force-stop com.example",
                DisplayCommand.build(2, "am force-stop com.example").command);
    }

    @Test
    public void dumpsysPassesThrough() {
        DisplayCommand.Result result = DisplayCommand.build(2, "dumpsys window displays");
        assertTrue(result.allowed);
        assertEquals("dumpsys window displays", result.command);
    }

    @Test
    public void nonWhitelistedCommandRejected() {
        assertFalse(DisplayCommand.build(2, "rm -rf /sdcard").allowed);
        assertFalse(DisplayCommand.build(2, "sh -c id").allowed);
        assertFalse(DisplayCommand.build(2, "").allowed);
        assertNull(DisplayCommand.build(2, "rm -rf /").command);
    }

    @Test
    public void shellMetacharactersRejected() {
        assertFalse(DisplayCommand.build(2, "input tap 1 1; reboot").allowed);
        assertFalse(DisplayCommand.build(2, "input tap 1 1 | id").allowed);
        assertFalse(DisplayCommand.build(2, "input tap $(id) 1").allowed);
        assertFalse(DisplayCommand.build(2, "input tap `id` 1").allowed);
        assertFalse(DisplayCommand.build(2, "input tap 1 1 && reboot").allowed);
        assertFalse(DisplayCommand.build(2, "input tap 1 1 > /sdcard/x").allowed);
        assertFalse(DisplayCommand.build(2, "input tap 1 1\nreboot").allowed);
    }

    @Test
    public void validateRawAcceptsOnlySafeWhitelisted() {
        assertTrue(DisplayCommand.validateRaw("dumpsys window displays"));
        assertTrue(DisplayCommand.validateRaw("input -d 3 tap 1 1"));
        assertFalse(DisplayCommand.validateRaw("ls /sdcard"));
        assertFalse(DisplayCommand.validateRaw("input tap 1 1; id"));
        assertFalse(DisplayCommand.validateRaw(null));
    }
}
