package top.bogey.touch_tool.utils.sensor;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

// 倒立判定：u = -y/|g|，触发阈值 cosθ、释放滞回（可调）、持续时长与模长窗口
// 三档为 30° / 40° / 55°，下面按档位取「档内 1°」「档外 1°」的夹具
public class InvertDetectorTest {
    // 完全倒立 / 正立 / 平放
    private final static float G = 9.8f;
    // 偏离完全倒立 29°：u = cos29° ≈ 0.8746，落在 30° 档的倒立带内
    private final static float TILT_29_Y = -8.570f;
    private final static float TILT_29_Z = 4.751f;
    // 偏离 31°：u ≈ 0.857，在 40° 档内、30° 档外
    private final static float TILT_31_Y = -8.400f;
    private final static float TILT_31_Z = 5.048f;
    // 偏离 39°：u ≈ 0.777，在 40° 档内、30° 档外
    private final static float TILT_39_Y = -7.616f;
    private final static float TILT_39_Z = 6.168f;
    // 偏离 41°：u ≈ 0.755，在 55° 档内、40° 档外
    private final static float TILT_41_Y = -7.396f;
    private final static float TILT_41_Z = 6.429f;
    // 偏离 56°：u ≈ 0.559，55° 档外
    private final static float TILT_56_Y = -5.480f;
    private final static float TILT_56_Z = 8.125f;
    // 滞回带内（u≈0.75）与释放点（u≈0.70）
    private final static float BAND_Y = -7.35f;
    private final static float BAND_Z = 6.49f;
    private final static float RELEASE_Y = -6.86f;
    private final static float RELEASE_Z = 7.0f;
    // 偏离 60°：u ≈ 0.495，离开 30°+30° 的滞回带（释放点 cos60° = 0.5）
    private final static float TILT_60_Y = -4.85f;
    private final static float TILT_60_Z = 8.51f;

    // 完全倒立：持续时长 0 时首帧就触发
    @Test
    public void invertedTriggers() {
        assertTrue(new InvertDetector(30, 15, 0).update(0, -G, 0, 0));
    }

    // 正立、平放（朝上/朝下）、横屏都不算倒立
    @Test
    public void otherPosturesDoNotTrigger() {
        assertFalse(new InvertDetector(30, 15, 0).update(0, G, 0, 0));
        assertFalse(new InvertDetector(30, 15, 0).update(0, 0, G, 0));
        assertFalse(new InvertDetector(30, 15, 0).update(0, 0, -G, 0));
        assertFalse(new InvertDetector(30, 15, 0).update(G, 0, 0, 0));
        assertFalse(new InvertDetector(30, 15, 0).update(-G, 0, 0, 0));
    }

    // 角度档位：29° 在 30° 档内触发；31° 不在 30° 档、在 40° 档内；41° 在 55° 档内、40° 档外
    @Test
    public void angleThreshold() {
        assertTrue(new InvertDetector(30, 15, 0).update(0, TILT_29_Y, TILT_29_Z, 0));
        assertFalse(new InvertDetector(30, 15, 0).update(0, TILT_31_Y, TILT_31_Z, 0));
        assertTrue(new InvertDetector(40, 15, 0).update(0, TILT_31_Y, TILT_31_Z, 0));
        assertFalse(new InvertDetector(40, 15, 0).update(0, TILT_41_Y, TILT_41_Z, 0));
        assertTrue(new InvertDetector(55, 15, 0).update(0, TILT_41_Y, TILT_41_Z, 0));
        assertFalse(new InvertDetector(55, 15, 0).update(0, TILT_56_Y, TILT_56_Z, 0));
    }

    // 默认档（适中 40°）要能接住手持倒立常见的 39° 倾斜；同一姿态在 30° 档仍不触发
    @Test
    public void defaultBandAcceptsMoreTilt() {
        assertTrue(new InvertDetector(40, 15, 0).update(0, TILT_39_Y, TILT_39_Z, 0));
        assertFalse(new InvertDetector(30, 15, 0).update(0, TILT_39_Y, TILT_39_Z, 0));
        assertFalse(new InvertDetector(40, 15, 0).update(0, TILT_41_Y, TILT_41_Z, 0));
    }

    // 持续时长：不满 dwell 不触发，满了才触发
    @Test
    public void dwellIsRequired() {
        InvertDetector detector = new InvertDetector(30, 15, 400);
        assertFalse(detector.update(0, -G, 0, 1000));
        assertFalse(detector.update(0, -G, 0, 1399));
        assertTrue(detector.update(0, -G, 0, 1400));
    }

    // 持续时长为 0 时首帧触发（可调参数的边界）
    @Test
    public void zeroDwellTriggersImmediately() {
        assertTrue(new InvertDetector(30, 15, 0).update(0, -G, 0, 1000));
    }

    // 中途离开倒立带要重新计时
    @Test
    public void leavingBandResetsCandidate() {
        InvertDetector detector = new InvertDetector(30, 15, 400);
        assertFalse(detector.update(0, -G, 0, 0));
        assertFalse(detector.update(0, G, 0, 300));
        assertFalse(detector.update(0, -G, 0, 600));
        assertFalse(detector.update(0, -G, 0, 999));
        assertTrue(detector.update(0, -G, 0, 1000));
    }

    // 一直倒着拿不重复触发；离开倒立带后重新武装，再倒过来才会再触发
    @Test
    public void noRepeatUntilReleased() {
        InvertDetector detector = new InvertDetector(30, 15, 0);
        assertTrue(detector.update(0, -G, 0, 0));
        assertFalse(detector.update(0, -G, 0, 100));
        assertFalse(detector.update(0, BAND_Y, BAND_Z, 200));
        assertFalse(detector.update(0, -G, 0, 300));
        assertFalse(detector.update(0, RELEASE_Y, RELEASE_Z, 400));
        assertTrue(detector.update(0, -G, 0, 500));
    }

    // 释放滞回可调：15° 时到 u≈0.70 就重新武装；30° 时要离开到 u≤0.5 才重新武装
    @Test
    public void releaseHysteresisIsConfigurable() {
        InvertDetector tight = new InvertDetector(30, 15, 0);
        assertTrue(tight.update(0, -G, 0, 0));
        assertFalse(tight.update(0, RELEASE_Y, RELEASE_Z, 100));
        assertTrue(tight.update(0, -G, 0, 200));

        InvertDetector loose = new InvertDetector(30, 30, 0);
        assertTrue(loose.update(0, -G, 0, 0));
        assertFalse(loose.update(0, RELEASE_Y, RELEASE_Z, 100));
        assertFalse(loose.update(0, -G, 0, 200));
        assertFalse(loose.update(0, BAND_Y, BAND_Z, 300));
        assertFalse(loose.update(0, TILT_60_Y, TILT_60_Z, 400));
        assertTrue(loose.update(0, -G, 0, 500));
    }

    // 失重、甩动、剧烈运动的数据直接丢弃
    @Test
    public void invalidMagnitudeIgnored() {
        InvertDetector detector = new InvertDetector(30, 15, 0);
        assertFalse(detector.update(0, 0, 0, 0));
        assertFalse(detector.update(0, -5f, 0, 100));
        assertFalse(detector.update(0, -30f, 0, 200));
        assertTrue(detector.update(0, -G, 0, 300));
    }

    // reset 之后可以再次触发
    @Test
    public void resetRearms() {
        InvertDetector detector = new InvertDetector(30, 15, 0);
        assertTrue(detector.update(0, -G, 0, 0));
        assertFalse(detector.update(0, -G, 0, 100));
        detector.reset();
        assertTrue(detector.update(0, -G, 0, 200));
    }
}
