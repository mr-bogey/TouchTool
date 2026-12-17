package top.bogey.touch_tool.service.display;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

// 虚拟屏 flags 守卫：数值与方案 1.2.3 的表格一致，改表/改版本门槛必须同步
public class DisplayFlagsTest {
    private static final int BASE = DisplayFlags.PUBLIC
            | DisplayFlags.OWN_CONTENT_ONLY
            | DisplayFlags.SUPPORTS_TOUCH
            | DisplayFlags.DESTROY_CONTENT_ON_REMOVAL;

    @Test
    public void baseFlagsForOldSystem() {
        assertEquals(BASE, DisplayFlags.of(30, true));
        assertEquals(BASE, DisplayFlags.of(30, false));
        assertEquals(329, BASE);
    }

    @Test
    public void touchFeedbackFrom33() {
        assertEquals(BASE | DisplayFlags.TOUCH_FEEDBACK_DISABLED, DisplayFlags.of(33, false));
    }

    @Test
    public void trustedFlagsFrom33() {
        int expected = BASE | DisplayFlags.TOUCH_FEEDBACK_DISABLED
                | DisplayFlags.TRUSTED | DisplayFlags.OWN_DISPLAY_GROUP | DisplayFlags.ALWAYS_UNLOCKED;
        assertEquals(expected, DisplayFlags.of(33, true));
    }

    @Test
    public void ownFocusFrom34OnlyWhenTrusted() {
        int expected = BASE | DisplayFlags.TOUCH_FEEDBACK_DISABLED
                | DisplayFlags.TRUSTED | DisplayFlags.OWN_DISPLAY_GROUP | DisplayFlags.ALWAYS_UNLOCKED
                | DisplayFlags.OWN_FOCUS | DisplayFlags.STEAL_TOP_FOCUS_DISABLED;
        assertEquals(expected, DisplayFlags.of(34, true));
        assertEquals(BASE | DisplayFlags.TOUCH_FEEDBACK_DISABLED, DisplayFlags.of(34, false));
    }

    // A4：只有三档预设，且每档的 flags 值固定；改表必须同步这里
    @Test
    public void compatPresetRemovesTrustedAndOwnFocus() {
        int compat = DisplayFlags.of(34, true, DisplayFlags.PRESET_COMPAT, true);
        assertEquals(BASE | DisplayFlags.TOUCH_FEEDBACK_DISABLED, compat);
        assertEquals(0, compat & (DisplayFlags.TRUSTED | DisplayFlags.OWN_FOCUS
                | DisplayFlags.STEAL_TOP_FOCUS_DISABLED | DisplayFlags.OWN_DISPLAY_GROUP));
    }

    @Test
    public void exclusivePresetAddsOwnFocusAndStealTopFocus() {
        int exclusive = DisplayFlags.of(34, true, DisplayFlags.PRESET_EXCLUSIVE, true);
        assertEquals(BASE | DisplayFlags.TOUCH_FEEDBACK_DISABLED
                | DisplayFlags.TRUSTED | DisplayFlags.OWN_DISPLAY_GROUP | DisplayFlags.ALWAYS_UNLOCKED
                | DisplayFlags.OWN_FOCUS | DisplayFlags.STEAL_TOP_FOCUS_DISABLED, exclusive);
        int untrusted = DisplayFlags.of(34, false, DisplayFlags.PRESET_EXCLUSIVE, true);
        assertEquals(BASE | DisplayFlags.TOUCH_FEEDBACK_DISABLED
                | DisplayFlags.OWN_FOCUS | DisplayFlags.STEAL_TOP_FOCUS_DISABLED, untrusted);
    }

    // A3：保留策略在建屏时去掉 DESTROY_CONTENT_ON_REMOVAL
    @Test
    public void keepAlivePolicyDropsDestroyFlag() {
        int keep = DisplayFlags.of(33, true, DisplayFlags.PRESET_DEFAULT, false);
        assertEquals(BASE & ~DisplayFlags.DESTROY_CONTENT_ON_REMOVAL, DisplayFlags.of(30, true, DisplayFlags.PRESET_DEFAULT, false));
        assertEquals((BASE | DisplayFlags.TOUCH_FEEDBACK_DISABLED
                | DisplayFlags.TRUSTED | DisplayFlags.OWN_DISPLAY_GROUP | DisplayFlags.ALWAYS_UNLOCKED)
                & ~DisplayFlags.DESTROY_CONTENT_ON_REMOVAL, keep);
        assertEquals(2, DisplayFlags.clampPreset(99));
        assertEquals(0, DisplayFlags.clampPreset(-3));
    }
}
