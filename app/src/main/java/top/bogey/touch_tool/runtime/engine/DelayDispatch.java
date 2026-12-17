package top.bogey.touch_tool.runtime.engine;

/**
 * 固定延时链的单实例游标。Native 只批量推进纯控制流，进度、暂停、随机数消费和日志留在 Java。
 * 收到事件后先核对整批边界，再逐步交付。业务一旦抛错就封闭游标，禁止重放。
 */
final class DelayDispatch {
    enum Kind { YIELD, WAIT, END, LIMIT, REQUEST }

    interface Host {
        boolean interrupted();
        void execute(int action, int milliseconds);
        default boolean request(int action, long step) { throw new IllegalStateException("未适配的业务请求"); }
    }

    private final int[] next;
    private final int[] delay;
    private final Host host;
    private final int[] requests;
    private final int[] alternate;
    private int pc;
    private long steps;
    private long ops;
    private boolean closed;

    DelayDispatch(int[] next, int[] delay, int start, Host host) {
        this(next, delay, start, host, null, null);
    }

    DelayDispatch(int[] next, int[] delay, int start, Host host, int[] requests, int[] alternate) {
        this.requests = requests;
        this.alternate = alternate;
        if (next.length != delay.length || start < 0 || start >= next.length)
            throw new IllegalArgumentException("任务入口无效");
        this.next = next;
        this.delay = delay;
        this.host = host;
        pc = next[start];
    }

    // WAIT 已计入本批步数。上限保护也按原执行器进入最后一个动作，监听器由 TaskRunnable 决定是否通知。
    void accept(Kind kind, int action, long value, long totalSteps, long totalOps, int budget) {
        if (closed) throw new IllegalStateException("运行已经结束");
        closed = true;
        long count = totalSteps - steps;
        if (totalSteps < steps || totalSteps > 200001 || count > budget || totalOps < ops ||
                (count == 0 && kind != Kind.END) || (totalSteps == 200001) != (kind == Kind.LIMIT))
            throw invalid(pc);
        int cursor = pc;
        for (int i = 0; i < count; i++) {
            if (cursor < 0 || cursor >= next.length) throw invalid(cursor);
            boolean last = i + 1 == count;
            if (last && kind == Kind.LIMIT) {
                if (cursor != action) throw invalid(cursor);
            } else if (last && kind == Kind.REQUEST) {
                if (cursor != action || requests == null || requests[cursor] == 0 || value != requests[cursor] - 1L)
                    throw invalid(cursor);
            } else if (requests != null && requests[cursor] != 0) {
                throw invalid(cursor);
            } else if (last && kind == Kind.WAIT) {
                if (cursor != action || delay[cursor] <= 0 || value != delay[cursor])
                    throw invalid(cursor);
            } else if (delay[cursor] > 0) throw invalid(cursor);
            cursor = next[cursor];
        }
        if (kind == Kind.END && cursor != -1) throw invalid(cursor);
        ops = totalOps;
        for (int i = 0; i < count; i++) {
            if (host.interrupted()) return;
            boolean other = false;
            if (requests != null && requests[pc] != 0) other = host.request(pc, steps + 1);
            else host.execute(pc, delay[pc]);
            steps++;
            pc = other ? alternate[pc] : next[pc];
        }
        closed = kind == Kind.END || kind == Kind.LIMIT || host.interrupted();
    }

    // 对外只返回已完成业务调用的步数，不把中断后丢弃的预取计入进度。
    long steps() { return steps; }
    long ops() { return ops; }
    int next() { return pc; }
    boolean closed() { return closed; }

    private IllegalStateException invalid(int index) {
        return new IllegalStateException("固定延时链事件不匹配 action=" + index + " steps=" + steps);
    }
}
