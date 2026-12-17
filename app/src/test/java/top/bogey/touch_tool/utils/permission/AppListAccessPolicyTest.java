package top.bogey.touch_tool.utils.permission;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

// 应用列表可见性判定：声明、第三方可见性、新机兜底
public class AppListAccessPolicyTest {
    @Test
    public void notDeclaredIsUnavailable() {
        assertFalse(AppListAccessPolicy.isAvailable(false, 61, 52));
    }

    @Test
    public void visibleThirdPartyIsAvailable() {
        assertTrue(AppListAccessPolicy.isAvailable(true, 61, 52));
    }

    @Test
    public void emptyListButLauncherVisibleIsRestricted() {
        assertFalse(AppListAccessPolicy.isAvailable(true, 0, 52));
    }

    @Test
    public void brandNewDeviceIsNotMisreported() {
        assertTrue(AppListAccessPolicy.isAvailable(true, 0, 0));
    }
}
