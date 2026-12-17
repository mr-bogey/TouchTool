package top.bogey.touch_tool.ui.blueprint;

import android.graphics.Point;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.view.Choreographer;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.parent.SyncAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;

/**
 * 加载状态机：令牌/取消、帧预算、视口优先、whenLoaded。
 * 不直接碰手势与绘制；建卡经 {@link #host} 回调到 CardLayoutView。
 *
 * 「就绪」与「填满」是两个阶段：首批非空卡挂上就置 READY 并放行 whenLoaded，
 * 剩余窗口继续按帧预算在后台填，不再拖住搜索定位/日志跳转。
 */
public final class CardLoader {
    // 建卡预算留出挂载、测量和绘制时间。
    private static final long FRAME_BUDGET_NS = 8_000_000L;
    private static final Comparator<Action> BY_POSITION = Comparator
            .comparingInt((Action action) -> action.getPos() == null ? 0 : action.getPos().y)
            .thenComparingInt(action -> action.getPos() == null ? 0 : action.getPos().x);

    public interface Host {
        Task getTask();                              // 当前任务
        ActionCard createCard(Action action);        // CardFactory 物化
        void attachCards(List<ActionCard> batch);    // 批量挂载（一次布局）+ 定位
        void onAllLoaded();                          // 首批就绪回调（checkCards/窗口收紧）
        RectF viewportInContent();                   // 内容坐标视口；尺寸未就绪返回 null
        float scaleGridSize();                       // getScaleGridSize()：每格像素
        boolean isViewLaidOut();                     // getWidth/getHeight > 0
        boolean isDetached();                        // onDetachedFromWindow 置位
        long frameIntervalNs();
        boolean fillAfterReady();
        boolean isCardWorkPaused();
        default boolean attachLayer(Action action) { return false; }
        boolean canMaterialize(String actionId);     // 动作还在任务里且尚未物化（窗口刷新可能已经建过）
    }

    private final Host host;
    private final Handler main = new Handler(Looper.getMainLooper());
    private int token = 0;
    private SceneState state = SceneState.EMPTY;
    private List<Action> snapshot = new ArrayList<>(); // 任务动作快照（非内部列表）
    private List<Action> order = new ArrayList<>();    // 排序后的建卡顺序
    private int next = 0;
    private final List<Runnable> readyQueue = new ArrayList<>();
    private boolean waitLayout = false;              // 首帧/尺寸未就绪，等 onLayout
    private boolean deferredFirstCard;
    private boolean scheduled = false;
    private boolean ready = false;                    // 首批已出，whenLoaded 已放行
    private boolean filling = false;                  // 后台还在往 limit 填
    private String priorityId;
    // 排序/相交判断复用，避免每个动作 new RectF（1000 卡时是上千次分配）
    private final RectF tmpCardArea = new RectF();

    public CardLoader(Host host) {
        this.host = host;
    }

    public SceneState getState() {
        return state;
    }

    public boolean isReady() {
        return state == SceneState.READY;
    }

    /** 就绪后仍在后台填满窗口（用于进度提示，不影响交互） */
    public boolean isFilling() {
        return filling;
    }

    /** 加载中排队「就绪后执行」，READY 立即执行 */
    public void whenLoaded(Runnable r) {
        if (state == SceneState.READY) r.run();
        else readyQueue.add(r);
    }

    /** 目标卡插到队列头（配合 whenLoaded 用于日志/搜索定位） */
    public void prioritize(String actionId) {
        if (state == SceneState.EMPTY || state == SceneState.READY) return;
        priorityId = actionId;
        if (!host.fillAfterReady()) {
            if (!waitLayout) order = buildFirstCardOrder(snapshot);
            next = 0;
            return;
        }
        for (int i = next; i < order.size(); i++) {
            Action a = order.get(i);
            if (a != null && actionId.equals(a.getId())) {
                order.remove(i);
                order.add(next, a);
                return;
            }
        }
    }

    /** 切换任务 / 退出页面：作废在途批次 */
    public void cancel() {
        token++;
        deferredFirstCard = false;
        scheduled = false;
        waitLayout = false;
        ready = false;
        filling = false;
        state = SceneState.EMPTY;
        priorityId = null;
        snapshot = List.of();
        order = new ArrayList<>();
        next = 0;
        readyQueue.clear();
    }

    /** setTask 只做快照 + 状态切换，不建卡 */
    public void load(Task task) {
        cancel();                                   // 先作废旧批次（内部 token++）
        state = SceneState.LOADING;
        snapshot = new ArrayList<>(task.getActions()); // 快照，绝不排序任务内部列表
        if (!host.isViewLaidOut()) {
            waitLayout = true;                      // 首帧前：等 onLayout 再启动
        } else {
            start();
        }
    }

    /** CardLayoutView.onLayout(changed) 里调用；拿到真实尺寸后才做视口排序 */
    public void onLayoutReady() {
        if (!waitLayout) return;
        waitLayout = false;
        start();
    }

    private void start() {
        order = host.fillAfterReady() ? buildOrderFrom(snapshot) : buildFirstCardOrder(snapshot);
        next = 0;
        scheduleNext();
    }

    /** 平移/缩放结束重排尚未物化的队列 */
    public void reorderRemaining() {
        if (state != SceneState.LOADING && state != SceneState.PARTIAL && state != SceneState.READY) return;
        if (next >= order.size()) return;
        if (!host.fillAfterReady()) {
            if (!ready) order = buildFirstCardOrder(snapshot);
            return;
        }
        List<Action> remaining = new ArrayList<>(order.subList(next, order.size()));
        remaining = buildOrderFrom(remaining);
        order.subList(next, order.size()).clear();
        order.addAll(remaining);
    }

    // 相机稳定后继续尚未完成的加载。
    public void resume() {
        if (!ready || filling) scheduleNext();
    }

    private void scheduleNext() {
        if (scheduled || state == SceneState.EMPTY || host.isCardWorkPaused()) return;
        final int t = token;
        scheduled = true;
        // 大图先提交预览帧，帧尾再创建首卡。小任务没有预览，优先显示第一张卡。
        Choreographer.getInstance().postFrameCallback(frameTimeNanos -> {
            if (t != token) return;
            if (ready || host.fillAfterReady() || isCanvasFirst()) runScheduledBatch(t, frameTimeNanos);
            else main.post(() -> runScheduledBatch(t, frameTimeNanos));
        });
    }

    // 自绘首卡只增加一个绘制节点，赶在当前遍历前挂载，避免先绘制一次同内容的简化预览。
    private boolean isCanvasFirst() {
        return next < order.size() && BlueprintRenderer.handles(order.get(next));
    }

    // 本帧已经用掉一半时让出一次，连续繁忙也不会一直阻塞首卡和定位回调。
    private void runScheduledBatch(int t, long frameTimeNanos) {
        if (t != token) return;
        scheduled = false;
        if (host.isDetached() || host.isCardWorkPaused()) return;
        if (!ready && !host.fillAfterReady() && !deferredFirstCard
                && System.nanoTime() - frameTimeNanos > host.frameIntervalNs() / 2) {
            deferredFirstCard = true;
            scheduleNext();
            return;
        }
        buildBatch();
    }

    private void buildBatch() {
        if (state == SceneState.EMPTY) return;
        final int t = token;
        List<ActionCard> batch = new ArrayList<>();
        long start = System.nanoTime();
        boolean fillAfterReady = host.fillAfterReady();
        boolean layerAttached = false;
        while (next < order.size() && ((ready && fillAfterReady) || batch.isEmpty())
                && (System.nanoTime() - start) < FRAME_BUDGET_NS) {
            Action action = order.get(next++);
            if (action == null) continue;
            // 就绪后仍在后台填充，视口窗口刷新可能已经把这批里的某张卡建好了：
            // 再建一次会出现两张同动作的卡（旧的那张不会从树上摘掉）
            if (!host.canMaterialize(action.getId())) continue;
            if (action instanceof SyncAction syncAction) syncAction.sync(host.getTask());
            if (!fillAfterReady && host.attachLayer(action)) {
                layerAttached = true;
                break;
            }
            batch.add(host.createCard(action));
        }
        if (!batch.isEmpty()) host.attachCards(batch);

        boolean more = (!layerAttached && batch.isEmpty() || fillAfterReady)
                && next < order.size();
        if (!more) {
            snapshot = List.of();
            order = List.of();
            next = 0;
        }

        // 首批非空卡挂上就是「可交互」了：立刻 READY 并放行 whenLoaded，
        // 剩下的填充继续按帧预算在后台做（不再回调 onAllLoaded）
        if (!ready && (layerAttached || !batch.isEmpty())) {
            ready = true;
            filling = more;
            if (t == token) {
                state = SceneState.READY;
                host.onAllLoaded();
                drainReadyQueue();
            }
            if (more) scheduleNext();
            return;
        }

        if (more) {
            if (!ready && state == SceneState.LOADING) state = SceneState.PARTIAL;   // 首批已出
            filling = true;
            scheduleNext();
            return;
        }

        filling = false;
        if (!ready) {
            // 空任务或首卡被删除也要进 READY，
            // 否则 whenLoaded 里的搜索定位、日志跳转永远不执行
            ready = true;
            if (t == token) {
                state = SceneState.READY;
                host.onAllLoaded();
                drainReadyQueue();
            }
        }
    }

    private void drainReadyQueue() {
        List<Runnable> q = new ArrayList<>(readyQueue);
        readyQueue.clear();
        for (Runnable r : q) r.run();
    }

    // 大蓝图首帧只需要一张卡，扫一遍取屏内最靠前的卡，无需给全图排序或遍历连线。
    private List<Action> buildFirstCardOrder(List<Action> list) {
        Action priority = priorityId == null ? null : host.getTask().getAction(priorityId);
        if (priority != null) return List.of(priority);
        RectF viewport = host.viewportInContent();
        Action firstVisible = null;
        Action fallback = null;
        for (Action action : list) {
            if (action == null || action.getPos() == null) continue;
            if (fallback == null || BY_POSITION.compare(action, fallback) < 0) fallback = action;
            if (viewport != null && intersects(action, viewport)
                    && (firstVisible == null || BY_POSITION.compare(action, firstVisible) < 0)) {
                firstVisible = action;
            }
        }
        if (firstVisible != null) return List.of(firstVisible);
        return fallback == null ? List.of() : List.of(fallback);
    }

    /** 视口优先 + 一跳邻接 + 其余按 y,x */
    private List<Action> buildOrderFrom(List<Action> list) {
        RectF vp = host.viewportInContent();
        boolean hasVp = vp != null && !vp.isEmpty();

        List<Action> visible = new ArrayList<>();
        List<Action> neighbors = new ArrayList<>();
        List<Action> rest = new ArrayList<>();
        // 先收集可见卡的 id，一次遍历完成；后面每个动作只查这个集合，不再逐动作重建 HashSet
        Set<String> visibleIds = hasVp ? new HashSet<>() : null;
        for (int i = 0; i < list.size(); i++) {
            Action a = list.get(i);
            if (a == null) continue;
            if (hasVp && intersects(a, vp)) {
                visible.add(a);
                visibleIds.add(a.getId());
            } else {
                rest.add(a);
            }
        }

        if (hasVp && !visibleIds.isEmpty()) {
            List<Action> others = new ArrayList<>();
            for (int i = 0; i < rest.size(); i++) {
                Action a = rest.get(i);
                if (linksToAny(a, visibleIds)) neighbors.add(a);
                else others.add(a);
            }
            rest = others;
        }

        if (visible.size() > 1) visible.sort(BY_POSITION);
        if (neighbors.size() > 1) neighbors.sort(BY_POSITION);
        if (rest.size() > 1) rest.sort(BY_POSITION);

        List<Action> all = new ArrayList<>(visible.size() + neighbors.size() + rest.size());
        all.addAll(visible);
        all.addAll(neighbors);
        all.addAll(rest);
        if (all.isEmpty() && !list.isEmpty()) all.add(list.get(0));   // 首批至少 1 张
        return all;
    }

    /** 卡片是否在视口内：未物化时用 3×2 格估算矩形 + 一格外边距 */
    private boolean intersects(Action a, RectF vp) {
        Point pos = a.getPos();
        if (pos == null) return false;
        float g = host.scaleGridSize();
        float m = g;   // 外边距
        float left = pos.x * g - m;
        float top = pos.y * g - m;
        tmpCardArea.set(left, top, pos.x * g + 3 * g + m, pos.y * g + 2 * g + m);
        return RectF.intersects(vp, tmpCardArea);
    }

    /** 与已判为可见的卡是否有连线（一跳邻接），依赖 ActionManager 的 O(1) 索引 */
    private boolean linksToAny(Action a, Set<String> visibleIds) {
        List<Pin> pins = a.getPins();
        for (int i = 0; i < pins.size(); i++) {
            Map<String, String> links = pins.get(i).getLinks();
            if (links.isEmpty()) continue;
            for (String ownerId : links.values()) {
                if (visibleIds.contains(ownerId)) return true;
            }
        }
        return false;
    }
}
