package top.bogey.touch_tool.utils.sensor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;

import org.junit.Test;

// 倒立判定参数：默认值与原内置判定一致，越界统一夹紧，同一组参数得到同一个签名
public class InvertConfigTest {
    private static InvertConfig defaults() {
        return new InvertConfig(InvertDetector.DEFAULT_ANGLE_INDEX,
                InvertConfig.DEFAULT_RELEASE_DEG, InvertConfig.DEFAULT_DWELL_MS,
                InvertConfig.DEFAULT_QUICK_WINDOW_MS, InvertConfig.DEFAULT_FUSE_WINDOW_MS,
                InvertConfig.DEFAULT_FUSE_COUNT, InvertConfig.DEFAULT_FUSE_PAUSE_MS);
    }

    // 默认值：释放 3°、持续 200ms、快判 400ms、熔断默认关闭（窗口 0 秒、次数 5、暂停 30 秒）
    @Test
    public void defaultsMatchCardParameters() {
        InvertConfig config = defaults();
        assertEquals(1, config.angleIndex());
        assertEquals(40, config.triggerDeg());
        assertEquals(3, config.releaseDeg());
        assertEquals(200, config.dwellMs());
        assertEquals(400, config.quickWindowMs());
        assertEquals(0, config.fuseWindowMs());
        assertEquals(5, config.fuseCount());
        assertEquals(30_000, config.fusePauseMs());
    }

    // 越界值按边界夹紧（角度档、度数、时长、次数都有上界）
    @Test
    public void outOfRangeValuesAreClamped() {
        InvertConfig config = new InvertConfig(9, -5, -1, 99_999, 9_999_999, 99_999, -3);
        assertEquals(InvertDetector.ANGLE_DEGREES.length - 1, config.angleIndex());
        assertEquals(0, config.releaseDeg());
        assertEquals(0, config.dwellMs());
        assertEquals(InvertConfig.MAX_QUICK_WINDOW_MS, config.quickWindowMs());
        assertEquals(InvertConfig.MAX_FUSE_WINDOW_MS, config.fuseWindowMs());
        assertEquals(InvertConfig.MAX_FUSE_COUNT, config.fuseCount());
        assertEquals(0, config.fusePauseMs());
    }

    // 同一组参数签名相同、彼此相等；任一项不同签名就不同
    @Test
    public void signatureIdentifiesParameterSet() {
        assertEquals(defaults().signature(), defaults().signature());
        assertEquals(defaults(), defaults());
        assertEquals(defaults().hashCode(), defaults().hashCode());

        InvertConfig base = new InvertConfig(1, 15, 200, 400, 10_000, 3, 30_000);
        assertEquals(base.signature(), new InvertConfig(1, 15, 200, 400, 10_000, 3, 30_000).signature());
        assertNotEquals(base.signature(), new InvertConfig(0, 15, 200, 400, 10_000, 3, 30_000).signature());
        assertNotEquals(base.signature(), new InvertConfig(1, 30, 200, 400, 10_000, 3, 30_000).signature());
        assertNotEquals(base.signature(), new InvertConfig(1, 15, 0, 400, 10_000, 3, 30_000).signature());
        assertNotEquals(base.signature(), new InvertConfig(1, 15, 200, 0, 10_000, 3, 30_000).signature());
        assertNotEquals(base.signature(), new InvertConfig(1, 15, 200, 400, 5_000, 3, 30_000).signature());
        assertNotEquals(base.signature(), new InvertConfig(1, 15, 200, 400, 10_000, 5, 30_000).signature());
        assertNotEquals(base.signature(), new InvertConfig(1, 15, 200, 400, 10_000, 3, 60_000).signature());
    }

    // 熔断次数 0 表示不熔断，是合法配置
    @Test
    public void zeroFuseCountIsKept() {
        InvertConfig config = new InvertConfig(1, 15, 200, 400, 10_000, 0, 30_000);
        assertEquals(0, config.fuseCount());
    }

    // 熔断窗口 0 表示不熔断，是默认配置
    @Test
    public void zeroFuseWindowIsKept() {
        InvertConfig config = new InvertConfig(1, 15, 200, 400, 0, 5, 30_000);
        assertEquals(0, config.fuseWindowMs());
        assertEquals(5, config.fuseCount());
    }
}
