package top.bogey.touch_tool.service.display;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

// 建屏参数（A1）：预设/自定义/回退主屏与 JSON 序列化，纯逻辑单测
public class DisplayProfileTest {
    @Test
    public void followMainResolvesMainMetrics() {
        DisplayProfile profile = DisplayProfile.followMain();
        assertTrue(profile.isFollowMain());
        DisplayProfile.Resolution resolution = profile.resolve(1080, 2400, 480);
        assertEquals(1080, resolution.width);
        assertEquals(2400, resolution.height);
        assertEquals(480, resolution.densityDpi);
    }

    @Test
    public void presetAndCustomResolveOwnValues() {
        DisplayProfile preset = DisplayProfile.preset(0);
        assertEquals(DisplayProfile.MODE_PRESET, preset.getMode());
        DisplayProfile.Resolution resolution = preset.resolve(1080, 2400, 480);
        assertEquals(1280, resolution.width);
        assertEquals(720, resolution.height);
        assertEquals(240, resolution.densityDpi);

        DisplayProfile custom = DisplayProfile.custom(320, 480, 120);
        DisplayProfile.Resolution customResolution = custom.resolve(1080, 2400, 480);
        assertEquals(320, customResolution.width);
        assertEquals(480, customResolution.height);
        assertEquals(120, customResolution.densityDpi);
    }

    @Test
    public void illegalValuesAreClamped() {
        DisplayProfile custom = DisplayProfile.custom(1, 99999, 1);
        DisplayProfile.Resolution resolution = custom.resolve(1080, 2400, 480);
        assertEquals(DisplayProfile.MIN_SIZE, resolution.width);
        assertEquals(DisplayProfile.MAX_SIZE, resolution.height);
        assertEquals(DisplayProfile.MIN_DPI, resolution.densityDpi);
    }

    @Test
    public void emptyBrokenJsonFallsBackToFollowMain() {
        assertTrue(DisplayProfile.fromJson("").isFollowMain());
        assertTrue(DisplayProfile.fromJson("not json").isFollowMain());
        assertTrue(DisplayProfile.fromJson("{\"mode\":0}").isFollowMain());
    }

    @Test
    public void jsonRoundTrip() {
        DisplayProfile profile = DisplayProfile.custom(1280, 720, 240);
        DisplayProfile parsed = DisplayProfile.fromJson(profile.toJson());
        assertEquals(DisplayProfile.MODE_CUSTOM, parsed.getMode());
        assertEquals(1280, parsed.getWidth());
        assertEquals(720, parsed.getHeight());
        assertEquals(240, parsed.getDensityDpi());
        assertEquals(profile, parsed);
    }

    @Test
    public void poolKeyOnlyDependsOnProfileAndFlags() {
        DisplayProfile profile = DisplayProfile.preset(1);
        String key = profile.poolKey(1);
        // flags 预设不同才是不同的屏
        assertFalse(key.equals(profile.poolKey(0)));
        // 同一个参数档位永远返回同一个键（主屏旋转/分屏、是否销毁内容都不再制造第二块屏）
        assertEquals(key, profile.poolKey(1));
        assertFalse(key.equals(DisplayProfile.preset(0).poolKey(1)));
    }
}
