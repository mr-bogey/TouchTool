package top.bogey.touch_tool.utils.sensor;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 倒立触发规则集：每张启用中的「倒立开始」卡贡献一组 {@link InvertConfig}，参数相同的卡片共用一条规则，
 * 规则各自维护释放滞回、持续确认、亮屏快判窗口与熔断状态；命中后返回带参数签名的事件，
 * 卡片只响应与自己参数签名一致的事件。
 * 纯 Java 实现，供 JVM 单测；MonitorService 每帧把已过滤的重力采样喂进来。
 */
public final class InvertRuleSet {
    // 亮屏快判连续命中的帧数（与参数化之前的实现一致，不随卡片参数变化）
    public static final int QUICK_HITS = 2;

    // 一次有效命中：angleIndex/参数签名用于路由到对应卡片，u 供姿态输出
    public record Fire(int angleIndex, boolean fromScreenOn, float u, String signature) {
    }

    // 熔断触发（本次不触发任务）：仅用于日志
    public record Pause(int angleIndex, long pauseMs) {
    }

    public record Result(List<Fire> fires, List<Pause> pauses) {
        public static final Result EMPTY = new Result(List.of(), List.of());

        public boolean isEmpty() {
            return fires.isEmpty() && pauses.isEmpty();
        }
    }

    private static final class Rule {
        final InvertConfig config;
        final InvertDetector detector;
        final float triggerCos;
        final List<Long> fireTimes = new ArrayList<>();
        int quickHits;
        // 亮屏快判窗口起点，-1 表示不在快判
        long quickStartAt = -1;
        long pausedUntil;

        Rule(InvertConfig config) {
            this.config = config;
            this.detector = new InvertDetector(config.triggerDeg(), config.releaseDeg(), config.dwellMs());
            this.triggerCos = (float) Math.cos(Math.toRadians(config.triggerDeg()));
        }

        // 熔断是否开启：窗口与次数任一为 0 都表示不熔断
        boolean fuseEnabled() {
            return config.fuseCount() > 0 && config.fuseWindowMs() > 0;
        }

        // 熔断：窗口内触发次数达到阈值就暂停一段时间
        boolean fused(long now) {
            if (!fuseEnabled()) {
                // 不熔断也顺手清掉计数，避免长时间运行后列表一直增长
                fireTimes.clear();
                return false;
            }
            fireTimes.removeIf(time -> now - time > config.fuseWindowMs());
            if (fireTimes.size() < config.fuseCount()) return false;
            pausedUntil = now + config.fusePauseMs();
            fireTimes.clear();
            return true;
        }
    }

    private List<Rule> rules = List.of();

    // 按参数签名去重后整体替换规则；签名不变的规则保留判定状态（改别的卡片不会重置熔断/滞回）
    public synchronized void setConfigs(Collection<InvertConfig> configs) {
        Map<String, Rule> current = new LinkedHashMap<>();
        for (Rule rule : rules) current.put(rule.config.signature(), rule);

        Map<String, Rule> next = new LinkedHashMap<>();
        if (configs != null) {
            for (InvertConfig config : configs) {
                if (config == null) continue;
                String signature = config.signature();
                if (next.containsKey(signature)) continue;
                Rule rule = current.get(signature);
                next.put(signature, rule != null ? rule : new Rule(config));
            }
        }
        rules = new ArrayList<>(next.values());
    }

    public synchronized int size() {
        return rules.size();
    }

    public synchronized boolean isEmpty() {
        return rules.isEmpty();
    }

    // 亮屏：给每条规则打开一次快判窗口
    public synchronized void onScreenOn(long now) {
        for (Rule rule : rules) {
            rule.quickStartAt = now;
            rule.quickHits = 0;
        }
    }

    // 喂一帧有效重力采样（调用方已做模长窗口与陈旧帧过滤），返回本帧命中的规则与熔断
    public synchronized Result update(float x, float y, float z, float u, long now) {
        if (rules.isEmpty()) return Result.EMPTY;
        List<Fire> fires = null;
        List<Pause> pauses = null;

        for (Rule rule : rules) {
            if (now < rule.pausedUntil) continue;

            if (rule.quickStartAt >= 0) {
                if (now - rule.quickStartAt > rule.config.quickWindowMs()) {
                    // 快判窗口关闭后回到持续监听
                    rule.quickStartAt = -1;
                    rule.quickHits = 0;
                } else {
                    if (u < rule.triggerCos) {
                        rule.quickHits = 0;
                        continue;
                    }
                    if (++rule.quickHits < QUICK_HITS) continue;
                    rule.quickHits = 0;
                    // 快判已经触发：持续监听要等离开倒立带再重新允许触发
                    rule.detector.disarm();
                    if (rule.fused(now)) {
                        pauses = add(pauses, new Pause(rule.config.angleIndex(), rule.config.fusePauseMs()));
                        // 一帧只响应一条快判规则（与参数化之前一致）
                        return build(fires, pauses);
                    }
                    rule.fireTimes.add(now);
                    fires = add(fires, new Fire(rule.config.angleIndex(), true, u, rule.config.signature()));
                    return build(fires, pauses);
                }
            }

            if (rule.detector.update(x, y, z, now)) {
                if (rule.fused(now)) {
                    pauses = add(pauses, new Pause(rule.config.angleIndex(), rule.config.fusePauseMs()));
                    continue;
                }
                rule.fireTimes.add(now);
                fires = add(fires, new Fire(rule.config.angleIndex(), false, u, rule.config.signature()));
            }
        }
        return build(fires, pauses);
    }

    private static Result build(List<Fire> fires, List<Pause> pauses) {
        if (fires == null && pauses == null) return Result.EMPTY;
        return new Result(fires == null ? List.of() : List.copyOf(fires),
                pauses == null ? List.of() : List.copyOf(pauses));
    }

    private static <T> List<T> add(List<T> list, T item) {
        if (list == null) list = new ArrayList<>();
        list.add(item);
        return list;
    }
}
