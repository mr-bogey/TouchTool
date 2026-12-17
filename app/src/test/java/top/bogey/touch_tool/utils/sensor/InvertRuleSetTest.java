package top.bogey.touch_tool.utils.sensor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

// 倒立触发规则集：默认参数为 200ms 持续确认、400ms 快判窗口、15° 滞回、熔断默认关闭，
// 并按参数签名把事件路由到对应卡片
public class InvertRuleSetTest {
    private final static float G = 9.8f;
    // 完全倒立（u=1）与正立（u=-1）
    private final static float[] INVERTED = {0f, -G, 0f};
    private final static float[] UPRIGHT = {0f, G, 0f};
    // 偏离完全倒立 39°：u≈0.777，只在 40° 档内
    private final static float[] TILT_39 = {0f, -7.616f, 6.168f};
    // 滞回带内（u≈0.75）与离开 70°（u≈0.338）
    private final static float[] BAND = {0f, -7.35f, 6.49f};
    private final static float[] TILT_70 = {0f, -3.3f, 9.2f};

    private static InvertConfig defaults() {
        return new InvertConfig(InvertDetector.DEFAULT_ANGLE_INDEX,
                InvertConfig.DEFAULT_RELEASE_DEG, InvertConfig.DEFAULT_DWELL_MS,
                InvertConfig.DEFAULT_QUICK_WINDOW_MS, InvertConfig.DEFAULT_FUSE_WINDOW_MS,
                InvertConfig.DEFAULT_FUSE_COUNT, InvertConfig.DEFAULT_FUSE_PAUSE_MS);
    }

    private static float u(float[] sample) {
        return -sample[1] / (float) Math.sqrt(sample[0] * sample[0] + sample[1] * sample[1] + sample[2] * sample[2]);
    }

    private static InvertRuleSet.Result feed(InvertRuleSet set, float[] sample, long now) {
        return set.update(sample[0], sample[1], sample[2], u(sample), now);
    }

    // 持续确认：不满 200ms 不触发，满 200ms 触发一次，来源为持续监听
    @Test
    public void dwellBeforeFire() {
        InvertRuleSet set = new InvertRuleSet();
        InvertConfig config = defaults();
        set.setConfigs(List.of(config));

        assertTrue(feed(set, INVERTED, 1000).fires().isEmpty());
        assertTrue(feed(set, INVERTED, 1199).fires().isEmpty());

        InvertRuleSet.Result result = feed(set, INVERTED, 1200);
        assertEquals(1, result.fires().size());
        InvertRuleSet.Fire fire = result.fires().get(0);
        assertFalse(fire.fromScreenOn());
        assertEquals(1, fire.angleIndex());
        assertEquals(config.signature(), fire.signature());
        assertEquals(1f, fire.u(), 0.001f);
    }

    // 触发一次后要离开倒立带足够远（释放滞回）才重新武装
    @Test
    public void releaseHysteresis() {
        InvertRuleSet set = new InvertRuleSet();
        InvertConfig config = new InvertConfig(1, 30, 0, 400, 10_000, 3, 30_000);
        set.setConfigs(List.of(config));

        assertEquals(1, feed(set, INVERTED, 0).fires().size());
        assertTrue(feed(set, INVERTED, 100).fires().isEmpty());
        // u≈0.75 已经离开 40° 触发带，但还没离开 40+30=70° 的滞回带，不会重新武装
        assertTrue(feed(set, BAND, 200).fires().isEmpty());
        assertTrue(feed(set, INVERTED, 300).fires().isEmpty());
        // u≈0.338 到达释放角，重新武装
        assertTrue(feed(set, TILT_70, 400).fires().isEmpty());
        assertEquals(1, feed(set, INVERTED, 500).fires().size());
    }

    // 亮屏快判：窗口内连续 2 帧命中即触发，来源标记为亮屏；窗口外的帧回到持续确认
    @Test
    public void quickWindow() {
        InvertRuleSet set = new InvertRuleSet();
        set.setConfigs(List.of(defaults()));
        set.onScreenOn(1000);

        assertTrue(feed(set, INVERTED, 1010).fires().isEmpty());
        InvertRuleSet.Result result = feed(set, INVERTED, 1020);
        assertEquals(1, result.fires().size());
        assertTrue(result.fires().get(0).fromScreenOn());

        // 窗口过期后重新走持续确认
        InvertRuleSet slow = new InvertRuleSet();
        slow.setConfigs(List.of(defaults()));
        slow.onScreenOn(2000);
        assertTrue(feed(slow, INVERTED, 2410).fires().isEmpty());
        InvertRuleSet.Result later = feed(slow, INVERTED, 2610);
        assertEquals(1, later.fires().size());
        assertFalse(later.fires().get(0).fromScreenOn());
    }

    // 快判窗口可调为 0：不参与快判，直接走持续确认
    @Test
    public void zeroQuickWindowDisablesQuickJudge() {
        InvertRuleSet set = new InvertRuleSet();
        InvertConfig config = new InvertConfig(1, 15, 200, 0, 10_000, 3, 30_000);
        set.setConfigs(List.of(config));
        set.onScreenOn(0);

        assertTrue(feed(set, INVERTED, 10).fires().isEmpty());
        // 窗口已过期，持续确认从 10ms 这一帧开始计时
        InvertRuleSet.Result result = feed(set, INVERTED, 210);
        assertEquals(1, result.fires().size());
        assertFalse(result.fires().get(0).fromScreenOn());
    }

    // 熔断：窗口内第 4 次触发被暂停，暂停期间不判定，暂停结束后重新武装再触发
    @Test
    public void fuseWindowCountAndPause() {
        InvertRuleSet set = new InvertRuleSet();
        InvertConfig config = new InvertConfig(1, 15, 0, 400, 10_000, 3, 30_000);
        set.setConfigs(List.of(config));

        assertEquals(1, feed(set, INVERTED, 0).fires().size());
        feed(set, UPRIGHT, 400);
        assertEquals(1, feed(set, INVERTED, 1000).fires().size());
        feed(set, UPRIGHT, 1400);
        assertEquals(1, feed(set, INVERTED, 2000).fires().size());
        feed(set, UPRIGHT, 2400);

        InvertRuleSet.Result fourth = feed(set, INVERTED, 3000);
        assertTrue(fourth.fires().isEmpty());
        assertEquals(1, fourth.pauses().size());
        assertEquals(30_000, fourth.pauses().get(0).pauseMs());

        // 暂停到 33000，期间既不触发也不重新武装
        assertTrue(feed(set, UPRIGHT, 32_000).isEmpty());
        assertTrue(feed(set, INVERTED, 32_500).fires().isEmpty());
        assertTrue(feed(set, UPRIGHT, 33_100).fires().isEmpty());
        assertEquals(1, feed(set, INVERTED, 33_200).fires().size());
    }

    // 默认熔断关闭（窗口 0 秒、次数 5）：连续多次触发都不熔断
    @Test
    public void defaultConfigNeverFuses() {
        InvertRuleSet set = new InvertRuleSet();
        set.setConfigs(List.of(defaults()));
        for (int i = 0; i < 6; i++) {
            long now = i * 1000L;
            assertTrue(feed(set, INVERTED, now).fires().isEmpty());
            assertEquals(1, feed(set, INVERTED, now + 200).fires().size());
            feed(set, UPRIGHT, now + 400);
        }
    }

    // 熔断次数为 0 时不熔断
    @Test
    public void zeroFuseCountNeverPauses() {
        InvertRuleSet set = new InvertRuleSet();
        set.setConfigs(List.of(new InvertConfig(1, 15, 0, 400, 10_000, 0, 30_000)));
        for (int i = 0; i < 6; i++) {
            long now = i * 1000L;
            assertEquals(1, feed(set, INVERTED, now).fires().size());
            feed(set, UPRIGHT, now + 400);
        }
    }

    // 参数按签名路由：快判只命中与姿态所在档位一致的那条规则
    @Test
    public void firesCarryMatchingSignature() {
        InvertRuleSet set = new InvertRuleSet();
        InvertConfig strict = new InvertConfig(0, 15, 0, 400, 10_000, 3, 30_000);
        InvertConfig medium = new InvertConfig(1, 15, 0, 400, 10_000, 3, 30_000);
        set.setConfigs(List.of(strict, medium));
        set.onScreenOn(0);

        assertTrue(feed(set, TILT_39, 10).fires().isEmpty());
        InvertRuleSet.Result result = feed(set, TILT_39, 20);
        assertEquals(1, result.fires().size());
        assertEquals(medium.signature(), result.fires().get(0).signature());
        assertEquals(1, result.fires().get(0).angleIndex());
    }

    // 参数不同的事件互不干扰：持续监听的同一帧可以各自触发一条
    @Test
    public void distinctConfigsFireIndependently() {
        InvertRuleSet set = new InvertRuleSet();
        InvertConfig strict = new InvertConfig(0, 15, 0, 400, 10_000, 3, 30_000);
        InvertConfig medium = new InvertConfig(1, 15, 0, 400, 10_000, 3, 30_000);
        set.setConfigs(List.of(strict, medium));

        InvertRuleSet.Result result = feed(set, INVERTED, 1000);
        assertEquals(2, result.fires().size());
        assertNotEquals(result.fires().get(0).signature(), result.fires().get(1).signature());
    }

    // 参数相同的卡片共用一条规则，事件只出现一次
    @Test
    public void duplicateConfigsShareOneRule() {
        InvertRuleSet set = new InvertRuleSet();
        set.setConfigs(List.of(defaults(), defaults()));
        assertEquals(1, set.size());
        assertTrue(feed(set, INVERTED, 1000).fires().isEmpty());
        assertEquals(1, feed(set, INVERTED, 1200).fires().size());
    }

    // 参数变化后旧规则被移除，新参数从新状态开始
    @Test
    public void setConfigsReplacesRules() {
        InvertRuleSet set = new InvertRuleSet();
        set.setConfigs(List.of(defaults()));
        assertEquals(1, set.size());

        InvertConfig changed = new InvertConfig(1, 20, 300, 400, 10_000, 3, 30_000);
        set.setConfigs(List.of(changed));
        assertEquals(1, set.size());
        assertTrue(feed(set, INVERTED, 1000).fires().isEmpty());
        assertEquals(1, feed(set, INVERTED, 1300).fires().size());

        set.setConfigs(List.of());
        assertTrue(set.isEmpty());
        assertTrue(feed(set, INVERTED, 5000).isEmpty());
    }
}
