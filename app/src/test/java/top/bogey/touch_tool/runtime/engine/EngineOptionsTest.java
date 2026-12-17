package top.bogey.touch_tool.runtime.engine;

import org.junit.After;
import org.junit.Test;

import java.util.EnumSet;

import top.bogey.touch_tool.runtime.engine.EngineOptions.Feature;

import static org.junit.Assert.*;

public class EngineOptionsTest {
    @After public void reset() { EngineOptions.configure(false); }

    // 数据、编译和调度缺一不可，禁用后不保留新实例可见的缓存。
    @Test public void requiresAllCoreFeatures() {
        for (Feature disabled : new Feature[]{Feature.RUST_DATA, Feature.RUST_COMPILER, Feature.RUST_VM}) {
            EnumSet<Feature> enabled = EnumSet.allOf(Feature.class);
            enabled.remove(disabled);
            EngineOptions.configure(enabled);
            assertFalse(EngineOptions.enabled());
            assertEquals(0, EngineOptions.cachedBytes());
        }
    }

    // 参数变动和后一次配置都不应覆盖已选定的能力。
    @Test public void independentAndFrozenModes() {
        EnumSet<Feature> enabled = EnumSet.allOf(Feature.class);
        enabled.remove(Feature.RUST_COMPUTE);
        EngineOptions.configure(enabled);
        EngineOptions.Mode old = EngineOptions.mode();
        assertFalse(old.compute());
        assertTrue(old.complex());
        enabled.add(Feature.RUST_COMPUTE);
        enabled.remove(Feature.RUST_COMPLEX_TASK);
        EngineOptions.configure(enabled);
        assertTrue(EngineOptions.mode().compute());
        assertFalse(EngineOptions.mode().complex());
        assertFalse(old.compute());
        assertTrue(old.complex());
        EngineOptions.configure(true, true, false);
        assertTrue(EngineOptions.enabled());
        assertFalse(EngineOptions.mode().isolated());
        assertFalse(EngineOptions.mode().compute());
        assertFalse(EngineOptions.mode().complex());
    }
}
