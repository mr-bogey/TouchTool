package top.bogey.touch_tool.service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

// 自愈控制器的纯逻辑：从启用列表里摘掉自身组件，不能动其它服务
public class A11yServiceControllerTest {
    private static final String SELF = "top.bogey.touch_tool/com.google.android.accessibility.selecttospeak.SelectToSpeakService";
    private static final String OTHER_A = "com.example.a/com.example.a.Service";
    private static final String OTHER_B = "com.example.b/com.example.b.Service";

    @Test
    public void removesSelfAndKeepsOrder() {
        String current = OTHER_A + ":" + SELF + ":" + OTHER_B;

        assertEquals(OTHER_A + ":" + OTHER_B, A11yServiceController.removeComponent(current, SELF));
    }

    @Test
    public void removesSelfFromHead() {
        assertEquals(OTHER_B, A11yServiceController.removeComponent(SELF + ":" + OTHER_B, SELF));
    }

    @Test
    public void emptyWhenOnlySelf() {
        assertEquals("", A11yServiceController.removeComponent(SELF, SELF));
    }

    @Test
    public void emptyInputStaysEmpty() {
        assertEquals("", A11yServiceController.removeComponent(null, SELF));
        assertEquals("", A11yServiceController.removeComponent("", SELF));
    }

    @Test
    public void unrelatedComponentUntouched() {
        String current = OTHER_A + ":" + OTHER_B;
        assertEquals(current, A11yServiceController.removeComponent(current, SELF));
    }

    @Test
    public void duplicateSelfEntriesAllRemoved() {
        String current = SELF + ":" + OTHER_A + ":" + SELF;
        assertEquals(OTHER_A, A11yServiceController.removeComponent(current, SELF));
    }

    // 记录重绑各阶段对系统列表的修改，模拟系统连接和其它应用的并发变化。
    private static class FakeAccess extends A11yServiceController.Access {
        String current = OTHER_A + ":" + SELF;
        int writes;
        int waits;
        boolean needsRepair = true;
        boolean restoreAfterStop;

        @Override
        boolean canRestoreAfterStop() {
            return restoreAfterStop;
        }

        FakeAccess() {
            super(null);
        }

        @Override
        String read() {
            return current;
        }

        @Override
        boolean write(String value) {
            writes++;
            current = value;
            return true;
        }

        @Override
        boolean needsRepair() {
            return needsRepair;
        }

        @Override
        void awaitRemoval() {
            waits++;
        }

        @Override
        void pause() {
        }
    }

    // 捕获周期和回调，验证调度行为时不需要等待一分钟。
    private static class TestScheduler extends ScheduledThreadPoolExecutor {
        Runnable action;
        int registrations;

        TestScheduler() {
            super(1);
            setRemoveOnCancelPolicy(true);
        }

        @Override
        public ScheduledFuture<?> scheduleWithFixedDelay(Runnable task, long initial, long delay, TimeUnit unit) {
            assertEquals(60_000, unit.toMillis(initial));
            assertEquals(60_000, unit.toMillis(delay));
            registrations++;
            action = task;
            return super.scheduleWithFixedDelay(task, initial, delay, unit);
        }
    }

    @Test
    public void minuteCheckKeepsSingleScheduleAndCancelsOnDisable() {
        TestScheduler scheduler = new TestScheduler();
        try {
            Runnable task = () -> {};
            A11yServiceController.MinuteCheck timer = new A11yServiceController.MinuteCheck(scheduler, task);
            timer.setEnabled(false);
            assertEquals(0, scheduler.registrations);
            timer.setEnabled(true);
            timer.setEnabled(true);
            assertEquals(1, scheduler.registrations);
            assertSame(task, scheduler.action);
            assertEquals(1, scheduler.getQueue().size());
            timer.setEnabled(false);
            assertTrue(scheduler.getQueue().isEmpty());
            timer.setEnabled(true);
            assertEquals(2, scheduler.registrations);
            assertEquals(1, scheduler.getQueue().size());
        } finally {
            scheduler.shutdownNow();
        }
    }

    @Test
    public void backgroundCheckStaysScheduledForHealthyAndDisconnectedServices() {
        assertTrue(A11yServiceController.needsBackgroundCheck(true, true, null, SELF));
        assertTrue(A11yServiceController.needsBackgroundCheck(true, false, OTHER_A + ":" + SELF, SELF));
    }

    @Test
    public void disabledRecoveryNeverKeepsJobEvenWhenConnected() {
        assertFalse(A11yServiceController.needsBackgroundCheck(false, true, SELF, SELF));
        assertFalse(A11yServiceController.needsBackgroundCheck(false, false, SELF, SELF));
    }

    @Test
    public void missingOrDifferentComponentDoesNotEnableBackgroundRecovery() {
        assertFalse(A11yServiceController.needsBackgroundCheck(true, false, "", SELF));
        assertFalse(A11yServiceController.needsBackgroundCheck(true, false, OTHER_A + ":" + SELF + "Old", SELF));
    }

    @Test
    public void recoveryCancelledBeforeRemovalLeavesHealthyBindingAlone() {
        FakeAccess access = new FakeAccess();
        access.needsRepair = false;
        assertFalse(A11yServiceController.rebind(access, SELF, true));
        assertEquals(0, access.writes);
    }

    @Test
    public void automaticRepairDoesNotUndoSystemRevocation() {
        FakeAccess access = new FakeAccess();
        access.current = OTHER_A + ":" + SELF + "Old";
        assertFalse(A11yServiceController.rebind(access, SELF, true));
        assertEquals(0, access.writes);
    }

    @Test
    public void reopenAfterForceStopRestoresOnlyMissingSelf() {
        FakeAccess access = new FakeAccess();
        access.restoreAfterStop = true;
        access.current = OTHER_A + ":" + OTHER_B;
        assertTrue(A11yServiceController.rebind(access, SELF, true));
        assertEquals(OTHER_A + ":" + OTHER_B + ":" + SELF, access.current);
        assertEquals(1, access.writes);
        assertEquals(0, access.waits);
    }

    @Test
    public void reopenWithNoOtherServicesHandlesEmptyList() {
        FakeAccess access = new FakeAccess();
        access.restoreAfterStop = true;
        access.current = "";
        assertTrue(A11yServiceController.rebind(access, SELF, true));
        assertEquals(SELF, access.current);
    }

    @Test
    public void reopeningChecksSwitchesAgainBeforeWriting() {
        FakeAccess access = new FakeAccess();
        access.restoreAfterStop = true;
        access.current = OTHER_A;
        access.needsRepair = false;
        assertFalse(A11yServiceController.rebind(access, SELF, true));
        assertEquals(0, access.writes);
    }

    @Test
    public void concurrentRestoreDuringStartupIsNotOverwritten() {
        FakeAccess access = new FakeAccess() {
            @Override
            boolean canRestoreAfterStop() {
                current = OTHER_B + ":" + SELF;
                return true;
            }
        };
        access.current = OTHER_A;
        assertFalse(A11yServiceController.rebind(access, SELF, true));
        assertEquals(0, access.writes);
    }

    @Test
    public void explicitEnableOnlyWritesOnce() {
        FakeAccess access = new FakeAccess();
        access.current = OTHER_A;
        assertTrue(A11yServiceController.rebind(access, SELF, false));
        assertEquals(OTHER_A + ":" + SELF, access.current);
        assertEquals(1, access.writes);
        assertEquals(0, access.waits);
    }

    @Test
    public void disconnectedServiceStillWaitsForSystemToObserveRemoval() {
        FakeAccess access = new FakeAccess();
        access.current = SELF;
        assertTrue(A11yServiceController.rebind(access, SELF, true));
        assertEquals(1, access.waits);
        assertEquals(2, access.writes);
        assertEquals(SELF, access.current);
    }

    @Test
    public void restoreRetriesWithLatestServicesAfterFailedWrite() {
        FakeAccess access = new FakeAccess() {
            @Override
            boolean write(String value) {
                if (writes == 1) {
                    assertEquals(OTHER_A + ":" + SELF, value);
                    writes++;
                    current = OTHER_B;
                    return false;
                }
                return super.write(value);
            }
        };
        assertTrue(A11yServiceController.rebind(access, SELF, true));
        assertEquals(3, access.writes);
        assertEquals(OTHER_B + ":" + SELF, access.current);
    }

    @Test
    public void externalRestoreDuringUnbindIsNotDuplicated() {
        FakeAccess access = new FakeAccess() {
            @Override
            void awaitRemoval() {
                assertEquals(OTHER_A, current);
                current = SELF + ":" + OTHER_B;
            }
        };
        assertTrue(A11yServiceController.rebind(access, SELF, true));
        assertEquals(1, access.writes);
        assertEquals(SELF + ":" + OTHER_B, access.current);
    }

    @Test
    public void unreadableSettingsAreNeverOverwritten() {
        FakeAccess access = new FakeAccess();
        access.current = null;
        assertFalse(A11yServiceController.rebind(access, SELF, false));
        assertEquals(0, access.writes);
    }
}
