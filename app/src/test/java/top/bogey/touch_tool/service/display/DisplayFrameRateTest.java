package top.bogey.touch_tool.service.display;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class DisplayFrameRateTest {
    @Test
    public void idleBurstAndRecovery() {
        DisplayFrameRate rate = new DisplayFrameRate(100);
        assertEquals(5, rate.fps(100, false, false, false));
        assertEquals(1, rate.fps(5100, false, false, false));
        rate.request(5200);
        assertEquals(5, rate.fps(5200, false, false, false));
        rate.request(5400);
        assertEquals(10, rate.fps(5400, false, false, false));
        assertEquals(5, rate.fps(6400, false, false, false));
        assertEquals(1, rate.fps(10400, false, false, false));
    }

    @Test
    public void previewRecordingAndProbeOverrideIdle() {
        DisplayFrameRate rate = new DisplayFrameRate(0);
        assertEquals(30, rate.fps(6000, true, true, true));
        assertEquals(10, rate.fps(6000, false, true, true));
        assertEquals(5, rate.fps(6000, false, false, true));
        assertEquals(1, rate.fps(6000, false, false, false));
    }
}
