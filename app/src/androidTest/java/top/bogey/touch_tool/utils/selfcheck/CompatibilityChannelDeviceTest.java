package top.bogey.touch_tool.utils.selfcheck;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;

import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.service.super_user.SuperUser;
import top.bogey.touch_tool.utils.selfcheck.CompatibilityCheck.Item;
import top.bogey.touch_tool.utils.selfcheck.CompatibilityCheck.Report;
import top.bogey.touch_tool.utils.selfcheck.CompatibilityCheck.Severity;

@RunWith(AndroidJUnit4.class)
public class CompatibilityChannelDeviceTest {
    // 只在两条通道均已授权并显式指定测试时切换，结束后恢复原选项。
    @Test
    public void checksImmediatelyAfterEachSwitch() {
        Assume.assumeTrue("需要已授权的 Root 和 Shizuku",
                "true".equals(InstrumentationRegistry.getArguments().getString("checkChannelSwitch")));
        int original = SettingSaver.PERMISSION_SUPER_USER.get();
        try {
            selectMode(1);
            checkMode("Shizuku");
            selectMode(2);
            checkMode("Root");
            selectMode(1);
            checkMode("Shizuku");
        } finally {
            if (SettingSaver.PERMISSION_SUPER_USER.get() != original) selectMode(original);
        }
    }

    // 和设置页一样在主线程发起初始化，不等待连接回调就开始自检。
    private void selectMode(int mode) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            SettingSaver.PERMISSION_SUPER_USER.set(mode);
            SuperUser.getInstance().init(success -> {});
        });
    }

    // 首份报告必须对应新通道，并实际完成建屏。
    private void checkMode(String mode) {
        Report report = CompatibilityCheck.run();
        assertNotNull(report);
        int checked = 0;
        for (Item item : report.items) {
            if (item.code.equals("super_user") || item.code.equals("display_channel")) {
                assertTrue(item.detail, item.detail.contains(mode));
            } else if (!item.code.equals("display_build")) {
                continue;
            }
            assertEquals(item.name + " " + item.detail, Severity.PASS, item.severity);
            checked++;
        }
        assertEquals(3, checked);
    }
}
