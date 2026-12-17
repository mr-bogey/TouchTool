package top.bogey.touch_tool.utils.event;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

public class EventEmitterTest {
    private final EventEmitter emitter = new EventEmitter();

    @Test
    public void emitReachesListeners() {
        List<String> received = new ArrayList<>();
        emitter.on("a", (event, args) -> received.add(event + ":" + args[0]));

        boolean handled = emitter.emit("a", 1);

        assertTrue(handled);
        assertEquals(List.of("a:1"), received);
        assertFalse(emitter.emit("b", 1));
    }

    @Test
    public void onceFiresOnlyOnce() {
        int[] count = {0};
        emitter.once("ping", (event, args) -> count[0]++);

        emitter.emit("ping");
        emitter.emit("ping");

        assertEquals(1, count[0]);
        assertEquals(0, emitter.listenerCount("ping"));
    }

    // 递归 emit 时 once 监听器必须已经摘掉，否则会重复触发
    @Test
    public void onceNotRetriggeredByRecursiveEmit() {
        int[] count = {0};
        emitter.once("loop", (event, args) -> {
            count[0]++;
            if (count[0] < 3) emitter.emit("loop");
        });

        emitter.emit("loop");

        assertEquals(1, count[0]);
    }

    @Test
    public void prependListenerRunsFirst() {
        List<String> order = new ArrayList<>();
        emitter.on("x", (event, args) -> order.add("second"));
        emitter.prependListener("x", (event, args) -> order.add("first"));

        emitter.emit("x");

        assertEquals(List.of("first", "second"), order);
    }

    @Test
    public void offRemovesOnlyThatListener() {
        int[] a = {0};
        int[] b = {0};
        EventEmitter.Listener first = (event, args) -> a[0]++;
        EventEmitter.Listener second = (event, args) -> b[0]++;
        emitter.on("y", first);
        emitter.on("y", second);

        emitter.off("y", first);
        emitter.emit("y");

        assertEquals(0, a[0]);
        assertEquals(1, b[0]);
        assertEquals(1, emitter.listenerCount("y"));
    }

    @Test
    public void removeAllListenersClearsEverything() {
        emitter.on("z", (event, args) -> {
        });
        emitter.on("z", (event, args) -> {
        });

        emitter.removeAllListeners();

        assertEquals(0, emitter.listenerCount("z"));
        assertTrue(emitter.eventNames().isEmpty());
    }

    // sticky：后注册的监听器立刻收到最近一次发射的参数
    @Test
    public void stickyReplaysLatestArgs() {
        emitter.emitSticky("state", "ready");

        List<Object> received = new ArrayList<>();
        emitter.on("state", (event, args) -> received.add(args[0]));

        assertEquals(List.of("ready"), received);
        assertEquals("ready", emitter.getSticky("state")[0]);
    }

    @Test
    public void plainEmitDoesNotReplay() {
        emitter.emit("state", "ready");

        int[] count = {0};
        emitter.on("state", (event, args) -> count[0]++);

        assertEquals(0, count[0]);
        assertNull(emitter.getSticky("state"));
    }

    @Test
    public void stickyOnceIsConsumed() {
        emitter.emitSticky("state", "ready");

        int[] count = {0};
        emitter.once("state", (event, args) -> count[0]++);
        emitter.emit("state");

        assertEquals(1, count[0]);
        assertEquals(0, emitter.listenerCount("state"));
    }

    @Test
    public void maxListenersWarnsWithoutThrowing() {
        List<String> warnings = new ArrayList<>();
        emitter.setMaxListeners(2);
        emitter.setWarningHandler((event, count) -> warnings.add(event + ":" + count));

        for (int i = 0; i < 4; i++) {
            emitter.on("busy", (event, args) -> {
            });
        }

        assertEquals(2, warnings.size());
        assertEquals("busy:3", warnings.get(0));
        assertEquals("busy:4", warnings.get(1));
        assertEquals(4, emitter.listenerCount("busy"));
    }

    @Test
    public void zeroMaxListenersDisablesWarning() {
        List<String> warnings = new ArrayList<>();
        emitter.setMaxListeners(0);
        emitter.setWarningHandler((event, count) -> warnings.add(event));

        for (int i = 0; i < 20; i++) {
            emitter.on("busy", (event, args) -> {
            });
        }

        assertTrue(warnings.isEmpty());
    }

    @Test
    public void listenerCanRemoveItselfWhileDispatching() {
        int[] count = {0};
        EventEmitter.Listener[] holder = new EventEmitter.Listener[1];
        holder[0] = (event, args) -> {
            count[0]++;
            emitter.off("self", holder[0]);
        };
        emitter.on("self", holder[0]);

        emitter.emit("self");
        emitter.emit("self");

        assertEquals(1, count[0]);
    }
}
