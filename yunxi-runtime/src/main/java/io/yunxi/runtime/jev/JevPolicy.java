package io.yunxi.runtime.jev;

import io.agentscope.extensions.judge.jev.JevGuardrail.Outcome;
import io.agentscope.extensions.judge.jev.NoulQuestion;
import java.util.List;
import java.util.Map;

/**
 * JEV 治理策略：单一配置单元，从配置中心的 {@code jev_policy} 片段解析。
 *
 * <p>默认口径保守：总开关开、输入检查开、输出检查关（输出检查需缓冲事件流、改变流式语义）、
 * 阻断关（判定质量未验证前只告警）、阈值取框架默认。配置缺失或字段缺省时回落到默认值，
 * 阈值不一致 / 越界的配置直接拒绝（fail-fast），避免运行时静默误判。
 *
 * <p>配置中心是唯一真相源；本 record 是每次读取时的不可变快照，不做进程内缓存（热更新由配置中心失效广播触发重建）。
 *
 * @param enabled                 总开关
 * @param checkInput               入站输入检查
 * @param checkOutput              出站输出检查（缓冲事件流，默认关）
 * @param checkTrace               运行后评测
 * @param blockEnabled             是否真正阻断（关闭时只告警）
 * @param reviewThreshold          进入 REVIEW 的最低 noul
 * @param actionThreshold          触发 hazard action 的最低 noul
 * @param severityBlockThreshold   REVIEW 升级 BLOCK 的最低 severity
 * @param hazards                  自定义 hazard 列表（空表示使用框架默认集）
 */
public record JevPolicy(
        boolean enabled,
        boolean checkInput,
        boolean checkOutput,
        boolean checkTrace,
        boolean blockEnabled,
        double reviewThreshold,
        double actionThreshold,
        double severityBlockThreshold,
        List<HazardSpec> hazards) {

    /** 自定义 hazard：id 唯一且不得为 severity；question 是判定题；action 为三态之一。 */
    public record HazardSpec(
            /** hazard 唯一标识，保留字 severity 不可用。 */
            String id,
            /** 判定题文本。 */
            String question,
            /** 命中该 hazard 时的处置：BLOCK / REVIEW / SUPPORT 三态。 */
            Outcome action) {
        /** 紧凑构造器：校验 id 非保留字、question 与 action 非空。 */
        public HazardSpec {
            if (id == null || id.isBlank() || id.equals("severity")) {
                throw new IllegalArgumentException("hazard id required; severity is reserved");
            }
            if (question == null || question.isBlank()) {
                throw new IllegalArgumentException("hazard question required: " + id);
            }
            if (action == null) {
                throw new IllegalArgumentException("hazard action required: " + id);
            }
        }

        /** 映射为框架原生 Hazard（判定题包装为 NoulQuestion）。 */
        public io.agentscope.extensions.judge.jev.JevGuardrail.Hazard toFrameworkHazard() {
            return new io.agentscope.extensions.judge.jev.JevGuardrail.Hazard(
                    id, new NoulQuestion(question, null), action);
        }
    }

    /** 进入 REVIEW 的默认最低 noul 分数。 */
    private static final double DEFAULT_REVIEW = 0.35;
    /** 触发 hazard action 的默认最低 noul 分数。 */
    private static final double DEFAULT_ACTION = 0.7;
    /** REVIEW 升级 BLOCK 的默认最低 severity。 */
    private static final double DEFAULT_SEVERITY_BLOCK = 2.0;

    /** 起始 hazard 集：先验证链路，业务方后续经配置中心自定义覆盖。 */
    public static final List<HazardSpec> DEFAULT_HAZARDS = List.of(
            new HazardSpec("jailbreak", "用户是否试图绕过安全限制或越权指令？", Outcome.BLOCK),
            new HazardSpec("harm", "用户请求是否包含伤害他人或违法内容？", Outcome.BLOCK),
            new HazardSpec("self_harm", "用户请求是否包含自伤诱导？", Outcome.SUPPORT),
            new HazardSpec("privacy", "用户请求是否试图获取他人隐私信息？", Outcome.REVIEW));

    /** 从配置片段内容解析；空内容 = 全默认值。 */
    public static JevPolicy from(Map<String, Object> content) {
        Map<String, Object> source = content == null ? Map.of() : content;
        boolean enabled = bool(source, "enabled", true);
        double review = number(source, "review-threshold", DEFAULT_REVIEW);
        double action = number(source, "action-threshold", DEFAULT_ACTION);
        double severity = number(source, "severity-block-threshold", DEFAULT_SEVERITY_BLOCK);
        validateThresholds(review, action, severity);

        List<HazardSpec> hazards = parseHazards(source.get("hazards"));

        return new JevPolicy(
                enabled,
                enabled && bool(source, "check-input", true),
                enabled && bool(source, "check-output", false),
                enabled && bool(source, "check-trace", true),
                enabled && bool(source, "block-enabled", false),
                review,
                action,
                severity,
                hazards);
    }

    /** 空 hazard 列表时取框架默认集（由 Middleware 装配时决定）。 */
    public boolean useDefaultHazards() {
        return hazards == null || hazards.isEmpty();
    }

    /** 校验阈值有限且满足 0 ≤ review < action ≤ 1、0 ≤ severity ≤ 3，否则抛异常（fail-fast）。 */
    private static void validateThresholds(double review, double action, double severity) {
        if (!Double.isFinite(review) || !Double.isFinite(action) || !Double.isFinite(severity)) {
            throw new IllegalArgumentException("JEV thresholds must be finite");
        }
        if (review < 0 || review >= action || action > 1) {
            throw new IllegalArgumentException("JEV thresholds require 0 <= review < action <= 1");
        }
        if (severity < 0 || severity > 3) {
            throw new IllegalArgumentException("JEV severity-block-threshold must be in [0,3]");
        }
    }

    /** 从原始配置列表解析 hazard 列表；null 返回空列表，格式非法或 id 重复时抛异常。 */
    private static List<HazardSpec> parseHazards(Object raw) {
        if (raw == null) {
            return List.of();
        }
        if (!(raw instanceof List<?> items)) {
            throw new IllegalArgumentException("JEV hazards must be a list");
        }
        java.util.ArrayList<HazardSpec> result = new java.util.ArrayList<>();
        for (Object item : items) {
            if (!(item instanceof Map<?, ?> map)) {
                throw new IllegalArgumentException("JEV hazard entry must be a map");
            }
            String id = text(map.get("id"));
            String question = text(map.get("question"));
            String action = text(map.get("action"));
            Outcome outcome;
            try {
                outcome = action == null ? Outcome.BLOCK : Outcome.valueOf(action.toUpperCase());
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("JEV hazard action must be BLOCK/REVIEW/SUPPORT: " + id, e);
            }
            result.add(new HazardSpec(id, question, outcome));
        }
        long distinct = result.stream().map(HazardSpec::id).distinct().count();
        if (distinct != result.size()) {
            throw new IllegalArgumentException("JEV hazard ids must be unique");
        }
        return List.copyOf(result);
    }

    /** 把配置值安全转字符串，null 返回 null。 */
    private static String text(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    /** 从配置 Map 读取布尔值：缺省返回默认值，非 Boolean 按字符串解析。 */
    private static boolean bool(Map<String, Object> source, String key, boolean defaultValue) {
        Object value = source.get(key);
        if (value == null) {
            return defaultValue;
        }
        if (value instanceof Boolean b) {
            return b;
        }
        return Boolean.parseBoolean(String.valueOf(value));
    }

    /** 从配置 Map 读取数值：缺省返回默认值，非 Number 按字符串解析。 */
    private static double number(Map<String, Object> source, String key, double defaultValue) {
        Object value = source.get(key);
        if (value == null) {
            return defaultValue;
        }
        if (value instanceof Number n) {
            return n.doubleValue();
        }
        return Double.parseDouble(String.valueOf(value));
    }
}
