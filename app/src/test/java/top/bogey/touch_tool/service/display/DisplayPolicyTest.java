package top.bogey.touch_tool.service.display;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

// 屏生命周期策略（A3）与注入结果聚合（B1）的纯逻辑单测
public class DisplayPolicyTest {
    @Test
    public void keepAlivePolicyMapsToFlagsAndLeasePolicy() {
        assertTrue(DisplayKeepAlivePolicy.destroy().destroyContentOnRemoval());
        assertEquals(DisplayLease.POLICY_DESTROY, DisplayKeepAlivePolicy.destroy().leasePolicy());

        assertFalse(DisplayKeepAlivePolicy.keepUntilIdle().destroyContentOnRemoval());
        assertEquals(DisplayLease.POLICY_KEEP_UNTIL_IDLE, DisplayKeepAlivePolicy.keepUntilIdle().leasePolicy());

        DisplayKeepAlivePolicy minutes = DisplayKeepAlivePolicy.keepMinutes(15);
        assertFalse(minutes.destroyContentOnRemoval());
        assertEquals(DisplayLease.POLICY_KEEP_MINUTES, minutes.leasePolicy());
        assertEquals(15, minutes.getMinutes());
        assertEquals("保留 15 分钟", minutes.label());

        // 非法值归一化，JSON 往返保持
        DisplayKeepAlivePolicy clamped = DisplayKeepAlivePolicy.of(99, 0);
        assertEquals(DisplayKeepAlivePolicy.MODE_KEEP_MINUTES, clamped.getMode());
        assertEquals(DisplayKeepAlivePolicy.DEFAULT_MINUTES, clamped.getMinutes());
        DisplayKeepAlivePolicy parsed = DisplayKeepAlivePolicy.fromJson(clamped.toJson());
        assertEquals(clamped.getMode(), parsed.getMode());
        assertEquals(clamped.getMinutes(), parsed.getMinutes());
        assertEquals(DisplayKeepAlivePolicy.MODE_DESTROY, DisplayKeepAlivePolicy.fromJson("bad").getMode());
        assertEquals(DisplayKeepAlivePolicy.MODE_DESTROY, DisplayKeepAlivePolicy.fromJson(null).getMode());
    }

    @Test
    public void injectStatsAggregatesPerChannel() {
        InjectResult.Stats stats = new InjectResult.Stats();
        assertFalse(stats.hasData());
        stats.record(InjectResult.ok(InjectResult.Channel.ACCESSIBILITY, 30));
        stats.record(InjectResult.ok(InjectResult.Channel.ACCESSIBILITY, 12));
        stats.record(InjectResult.failed(InjectResult.Channel.ACCESSIBILITY, 80, "cancelled"));
        stats.record(InjectResult.ok(InjectResult.Channel.SHELL, 120));
        assertTrue(stats.hasData());
        assertEquals(2, stats.success(InjectResult.Channel.ACCESSIBILITY));
        assertEquals(1, stats.failure(InjectResult.Channel.ACCESSIBILITY));
        assertEquals(0, stats.success(InjectResult.Channel.PRIVILEGED));
        assertTrue(stats.summary().contains("无障碍手势 成功 2/失败 1"));
        assertTrue(stats.summary().contains("input -d 成功 1/失败 0"));
        assertFalse(stats.summary().contains("特权注入"));
        assertEquals("无障碍手势成功 30ms", InjectResult.ok(InjectResult.Channel.ACCESSIBILITY, 30).describe());
    }

    @Test
    public void failureReasonMapsStartCodes() {
        assertEquals(DisplayFailureReason.NONE, DisplayFailureReason.fromStartCode(IDisplayService.START_OK));
        assertEquals(DisplayFailureReason.NO_CHANNEL, DisplayFailureReason.fromStartCode(IDisplayService.START_NO_SERVICE));
        assertEquals(DisplayFailureReason.NO_LAUNCH_ENTRY, DisplayFailureReason.fromStartCode(IDisplayService.START_NO_LAUNCH_INTENT));
        assertEquals(DisplayFailureReason.MAIN_IN_USE, DisplayFailureReason.fromStartCode(IDisplayService.START_IN_USE_ON_MAIN));
        assertEquals(DisplayFailureReason.CREATE_FAILED, DisplayFailureReason.fromStartCode(IDisplayService.START_FAILED));
        assertEquals(DisplayFailureReason.INJECT_FAILED, DisplayFailureReason.ofCode(7));
        assertTrue(DisplayFailureReason.INJECT_FAILED.logLine("三条通道失败").contains("注入失败"));
    }
}
