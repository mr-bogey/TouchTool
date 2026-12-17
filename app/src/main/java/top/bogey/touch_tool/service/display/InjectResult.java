package top.bogey.touch_tool.service.display;

// 注入结果（B1）：记录实际走的通道、是否成功与耗时，按任务聚合写一行日志。
// 三条通道：无障碍手势 / 特权注入（Shizuku InputManager）/ shell input -d（Root 助手）。
public final class InjectResult {
    public enum Channel {
        NONE(0, "无通道"),
        ACCESSIBILITY(1, "无障碍手势"),
        PRIVILEGED(2, "特权注入"),
        SHELL(3, "input -d");

        private final int code;
        private final String label;

        Channel(int code, String label) {
            this.code = code;
            this.label = label;
        }

        public int code() {
            return code;
        }

        public String label() {
            return label;
        }

        public static Channel ofCode(int code) {
            for (Channel channel : values()) {
                if (channel.code == code) return channel;
            }
            return NONE;
        }
    }

    public final Channel channel;
    public final boolean ok;
    public final long elapsedMs;
    public final String detail;

    private InjectResult(Channel channel, boolean ok, long elapsedMs, String detail) {
        this.channel = channel;
        this.ok = ok;
        this.elapsedMs = Math.max(0, elapsedMs);
        this.detail = detail;
    }

    public static InjectResult ok(Channel channel, long elapsedMs) {
        return new InjectResult(channel, true, elapsedMs, null);
    }

    public static InjectResult failed(Channel channel, long elapsedMs, String detail) {
        return new InjectResult(channel, false, elapsedMs, detail);
    }

    public static InjectResult none(String detail) {
        return new InjectResult(Channel.NONE, false, 0, detail);
    }

    // 日志/自检里的单次描述
    public String describe() {
        StringBuilder builder = new StringBuilder(channel.label());
        builder.append(ok ? "成功" : "失败");
        if (elapsedMs > 0) builder.append(" ").append(elapsedMs).append("ms");
        if (detail != null && !detail.isEmpty()) builder.append("（").append(detail).append("）");
        return builder.toString();
    }

    // 聚合统计：每个通道的成功/失败次数与最大耗时，任务结束写一行
    public static final class Stats {
        private final int[] success = new int[Channel.values().length];
        private final int[] failure = new int[Channel.values().length];
        private final long[] maxElapsed = new long[Channel.values().length];

        public synchronized void record(InjectResult result) {
            if (result == null) return;
            int index = result.channel.ordinal();
            if (result.ok) success[index]++;
            else failure[index]++;
            if (result.elapsedMs > maxElapsed[index]) maxElapsed[index] = result.elapsedMs;
        }

        public synchronized boolean hasData() {
            for (int i = 0; i < success.length; i++) {
                if (success[i] > 0 || failure[i] > 0) return true;
            }
            return false;
        }

        public synchronized int success(Channel channel) {
            return success[channel.ordinal()];
        }

        public synchronized int failure(Channel channel) {
            return failure[channel.ordinal()];
        }

        // 聚合行：无障碍手势 成功 3/失败 1·32ms；特权注入 成功 2…
        public synchronized String summary() {
            StringBuilder builder = new StringBuilder();
            for (Channel channel : Channel.values()) {
                if (channel == Channel.NONE) continue;
                int ok = success[channel.ordinal()];
                int failed = failure[channel.ordinal()];
                if (ok == 0 && failed == 0) continue;
                if (builder.length() > 0) builder.append("；");
                builder.append(channel.label()).append(" 成功 ").append(ok).append("/失败 ").append(failed);
                long max = maxElapsed[channel.ordinal()];
                if (max > 0) builder.append("，最大耗时 ").append(max).append("ms");
            }
            if (builder.length() == 0) return "无注入记录";
            return "注入通道：" + builder;
        }
    }
}
