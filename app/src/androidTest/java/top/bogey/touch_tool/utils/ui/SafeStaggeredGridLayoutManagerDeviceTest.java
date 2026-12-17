package top.bogey.touch_tool.utils.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;
import androidx.recyclerview.widget.StaggeredGridLayoutManager;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.ui.MainActivity;

/**
 * 瀑布流间隙检查越界的真机契约。
 *
 * <p>库在 detach 时才清 span（子 View 还挂在 RecyclerView 上），重新 attach 后
 * 若先有一次滚动状态回到 IDLE，{@code checkForGaps} 就会对空 span 取 {@code mViews[0]} 越界。
 * 这里用子类暴露 {@code onDetachedFromWindow/onAttachedToWindow} 手工走一遍这个顺序：
 * 先断言原版 {@link StaggeredGridLayoutManager} 仍会崩（库修好后这条失败，提示撤掉兜底），
 * 再断言 {@link SafeStaggeredGridLayoutManager} 等待重排并能继续滚动。
 */
@RunWith(AndroidJUnit4.class)
public class SafeStaggeredGridLayoutManagerDeviceTest {
    private static final int SPAN_COUNT = 2;
    private static final int ITEM_COUNT = 24;
    private static final int WIDTH = 1080;
    private static final int HEIGHT = 1920;

    @Test
    public void scrollStopAfterReattachDoesNotCrash() {
        // 1. 原版必须仍会崩：库行为变了就说明可以撤掉兜底
        Throwable plainError = probe(new StaggeredGridLayoutManager(SPAN_COUNT, StaggeredGridLayoutManager.VERTICAL));
        assertNotNull("没有复现越界：库行为可能变了，兜底可以撤掉", plainError);
        assertTrue("抛出的不是越界：" + plainError, plainError instanceof IndexOutOfBoundsException);
        assertEquals("Index 0 out of bounds for length 0", plainError.getMessage());

        // 2. 防护版等待下次布局，然后恢复滚动
        Throwable safeError = probe(new SafeStaggeredGridLayoutManager(SPAN_COUNT, StaggeredGridLayoutManager.VERTICAL));
        assertNull("兜底没有生效：" + safeError, safeError);
    }

    @Test
    public void flingStepWithMissingSpanWaitsForLayoutAndRecovers() {
        Throwable plainError = probeMissingSpan(new StaggeredGridLayoutManager(SPAN_COUNT, StaggeredGridLayoutManager.VERTICAL));
        assertTrue("没有复现 recycleFromStart 的空列崩溃：" + plainError, plainError instanceof NullPointerException);
        assertTrue(Arrays.stream(plainError.getStackTrace())
                .anyMatch(frame -> frame.getMethodName().equals("recycleFromStart")));
        Throwable safeError = probeMissingSpan(new SafeStaggeredGridLayoutManager(SPAN_COUNT, StaggeredGridLayoutManager.VERTICAL));
        assertNull("布局列未就绪时没有阻止滚动，或重排后无法继续滚动：" + safeError, safeError);
    }

    @Test
    public void attachedFlingSchedulesSpanRepair() throws Exception {
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        UiAutomation automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
        String pkg = instrumentation.getTargetContext().getPackageName();
        try (InputStream output = new ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(
                "am start -W -n " + pkg + "/" + MainActivity.class.getName()))) {
            output.readAllBytes();
        }
        await(instrumentation, () -> MainApplication.getInstance().getActivity() != null);
        AtomicReference<RecyclerView> listRef = new AtomicReference<>();
        instrumentation.runOnMainSync(() -> {
            MainActivity activity = MainApplication.getInstance().getActivity();
            RecyclerView list = new RecyclerView(activity);
            list.setLayoutManager(new SafeStaggeredGridLayoutManager(SPAN_COUNT, StaggeredGridLayoutManager.VERTICAL));
            list.setAdapter(new ProbeAdapter());
            activity.addContentView(list, new ViewGroup.LayoutParams(WIDTH, HEIGHT));
            listRef.set(list);
        });
        RecyclerView list = listRef.get();
        try {
            await(instrumentation, () -> list.getChildCount() > 0);
            instrumentation.runOnMainSync(() -> {
                removeFirstSpan(list.getChildAt(0));
                assertTrue(list.fling(0, 6000));
            });
            await(instrumentation, () -> list.getScrollState() == RecyclerView.SCROLL_STATE_IDLE
                    && list.getChildCount() > 0
                    && ((StaggeredGridLayoutManager.LayoutParams) list.getChildAt(0).getLayoutParams()).getSpanIndex() >= 0);
            instrumentation.runOnMainSync(() -> assertTrue(list.fling(0, 6000)));
            await(instrumentation, () -> ((StaggeredGridLayoutManager) list.getLayoutManager())
                    .findFirstVisibleItemPositions(null)[0] > 0);
        } finally {
            instrumentation.runOnMainSync(() -> {
                if (list.getParent() instanceof ViewGroup parent) parent.removeView(list);
            });
        }
    }

    // 等待真实窗口的帧回调完成布局或滚动。
    private static void await(Instrumentation instrumentation, BooleanSupplier condition) {
        long deadline = SystemClock.uptimeMillis() + 5000L;
        AtomicReference<Boolean> reached = new AtomicReference<>(false);
        while (SystemClock.uptimeMillis() < deadline) {
            instrumentation.runOnMainSync(() -> reached.set(condition.getAsBoolean()));
            if (reached.get()) return;
            SystemClock.sleep(25);
        }
        throw new AssertionError("等待瀑布流完成布局或滚动超时");
    }

    private static void removeFirstSpan(View child) {
        assertNotNull(child);
        try {
            Field span = StaggeredGridLayoutManager.LayoutParams.class.getDeclaredField("mSpan");
            span.setAccessible(true);
            span.set(child.getLayoutParams(), null);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    // 清掉首屏子项的列引用，执行 ViewFlinger 同样走的竖向布局回收路径。
    private static Throwable probeMissingSpan(StaggeredGridLayoutManager manager) {
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            try {
                SaveProbeRecyclerView list = new SaveProbeRecyclerView(ApplicationProvider.getApplicationContext());
                list.setLayoutManager(manager);
                list.setAdapter(new ProbeAdapter());
                layoutList(list);
                View child = manager.getChildAt(0);
                removeFirstSpan(child);
                int originalTop = child.getTop();
                list.scrollBy(0, HEIGHT);
                assertEquals(originalTop, child.getTop());
                list.requestLayout();
                layoutList(list);
                int before = manager.findFirstVisibleItemPositions(null)[0];
                list.scrollBy(0, HEIGHT);
                assertTrue(manager.findFirstVisibleItemPositions(null)[0] > before);
            } catch (Throwable t) {
                thrown.set(t);
            }
        });
        return thrown.get();
    }

    private static void layoutList(RecyclerView list) {
        list.measure(View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(HEIGHT, View.MeasureSpec.EXACTLY));
        list.layout(0, 0, WIDTH, HEIGHT);
    }

    // 先铺满一屏（子 View 都挂着），再 detach/attach 复现库里的不一致状态；返回主线程里抛出的异常
    private static Throwable probe(StaggeredGridLayoutManager layoutManager) {
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            try {
                Context context = ApplicationProvider.getApplicationContext();
                SaveProbeRecyclerView recyclerView = new SaveProbeRecyclerView(context);
                recyclerView.setLayoutManager(layoutManager);
                recyclerView.setAdapter(new ProbeAdapter());
                layoutList(recyclerView);
                assertTrue("没有铺出子 View，越界条件不成立", recyclerView.getChildCount() > 0);

                recyclerView.simulateDetach();
                recyclerView.simulateAttach();
                layoutManager.onScrollStateChanged(RecyclerView.SCROLL_STATE_IDLE);
                recyclerView.requestLayout();
                layoutList(recyclerView);
                int before = layoutManager.findFirstVisibleItemPositions(null)[0];
                recyclerView.scrollBy(0, HEIGHT);
                assertTrue(layoutManager.findFirstVisibleItemPositions(null)[0] > before);
            } catch (Throwable t) {
                thrown.set(t);
            }
        });
        return thrown.get();
    }

    private static class SaveProbeRecyclerView extends RecyclerView {
        public SaveProbeRecyclerView(@NonNull Context context) {
            super(context);
        }

        // 手工走 View 的挂载回调：库只在 detach 时清 span，子 View 仍留在 RecyclerView 上
        void simulateDetach() {
            super.onDetachedFromWindow();
        }

        void simulateAttach() {
            super.onAttachedToWindow();
        }
    }

    private static class ProbeAdapter extends RecyclerView.Adapter<ProbeAdapter.Holder> {
        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View view = new View(parent.getContext());
            view.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 160 + viewType));
            return new Holder(view);
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
        }

        @Override
        public int getItemCount() {
            return ITEM_COUNT;
        }

        @Override
        public int getItemViewType(int position) {
            // 高度错开，保证两列都有子 View
            return (position % 3) * 40;
        }

        static class Holder extends RecyclerView.ViewHolder {
            Holder(@NonNull View itemView) {
                super(itemView);
            }
        }
    }
}
