package top.bogey.touch_tool.runtime.nativecore;

import org.json.JSONObject;
import org.junit.Test;

import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.engine.TaskSnapshot;

import static org.junit.Assume.assumeTrue;

/** 真机以同一任务实际快照验证版本隔离、重复回调、句柄回收与原生错误定位。 */
public final class RustLifecycleDeviceTest {
    @Test public void versionsAndRaces() throws Exception {
        assumeTrue(RustCore.isAvailable());
        var task = Bench.chain(1, false);
        var delay = (DelayAction) task.getActions().get(1);
        delay.getDelay().setValue(new PinValueArea(4, 4));
        byte[] before = TaskSnapshot.capture(task).payload();
        delay.getDelay().setValue(new PinValueArea(7, 7));
        byte[] after = TaskSnapshot.capture(task).payload();
        int rounds = 128;
        RustLifecycleContract.verify(before, after, rounds);
        Bench.emit(new JSONObject().put("kind", "rustRaces").put("rounds", rounds)
                .put("workers", 8).put("accepted", rounds * 2).put("live", RustCore.activeHandles()));
    }
}
