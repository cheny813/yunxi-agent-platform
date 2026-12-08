package io.yunxi.intelligence;

import io.agentscope.extensions.judge.jev.Answer;
import io.agentscope.extensions.judge.jev.ChoiceAnswer;
import io.agentscope.extensions.judge.jev.ChoiceQuestion;
import io.agentscope.extensions.judge.jev.JevClient;
import io.agentscope.extensions.judge.jev.SystemOneRequest;
import io.agentscope.extensions.judge.jev.SystemOneResult;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 智能平面。JEV 云端判定分类器（可选增强）：复用框架 JEV 契约（{@link ChoiceQuestion}
 * 闭集单选 + 概率分布），以候选 Agent 卡片为选项做类型化语义判定。
 *
 * <p>仅在 {@code classifier.impl=jev} 且云端 API Key（TYPESAFE_API_KEY / JEV_API_KEY）可用时装配；
 * 任何失败（网络 / 超时 / 输出越出候选闭集）都委托本地决策模型分类器，再由引擎按
 * 「关键词 → 默认」继续降级，绝不抛出到入口。</p>
 */
public class JevIntentClassifier implements IntentClassifier {

    /** 日志器：记录 JEV 判定失败与回落。 */
    private static final Logger LOG = LoggerFactory.getLogger(JevIntentClassifier.class);

    /** 判定问题的 id，也是从 SystemOneResult 取答案的 key。 */
    private static final String QUESTION_ID = "intent";
    /** 闭集中的「无合适候选」选项 id，命中时返回 unknown 结果。 */
    private static final String UNKNOWN_OPTION = "unknown";

    /** JEV 判定客户端。 */
    private final JevClient client;
    /** 降级分类器（本地决策模型），JEV 不可用/失败时委托它。 */
    private final IntentClassifier fallback;
    /** JEV 判定失败是否已 WARN 过：持续失败只记一次，避免逐请求刷屏（台账 S-3）。 */
    private final java.util.concurrent.atomic.AtomicBoolean jevFailureWarned =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    /** 构造分类器；云端 Key 缺失时装配层直接返回本地分类器，不构造本类。 */
    public JevIntentClassifier(JevClient client, IntentClassifier fallback) {
        this.client = Objects.requireNonNull(client, "JEV 客户端未装配");
        this.fallback = fallback;
    }

    /** 执行 JEV 闭集判定；客户端/答案/选择越界任一失效即回落本地决策模型分类器。 */
    @Override
    public IntentResolution classify(String normalizedText, Map<String, String> entities,
            List<AgentCandidate> candidates) {
        if (fallback == null || candidates == null || candidates.isEmpty()) {
            return fallback == null ? null : fallback.classify(normalizedText, entities, candidates);
        }
        try {
            Map<String, Object> criteria = new LinkedHashMap<>();
            for (AgentCandidate candidate : candidates) {
                criteria.put(candidate.agentId(), candidate.card());
            }
            criteria.put(UNKNOWN_OPTION, "以上候选都不能承接该请求");
            // SystemOne 契约要求 state 非空：用户请求（与已抽取实体）作为判定上下文放入 state。
            Map<String, Object> state = new LinkedHashMap<>();
            state.put("content", instructions(normalizedText, entities));
            SystemOneRequest request = SystemOneRequest.builder()
                    .state(state)
                    .question(QUESTION_ID, new ChoiceQuestion("从候选闭集中选出最能承接该请求的 Agent", criteria))
                    .build();
            SystemOneResult result = client.systemOneBlocking(request);
            Answer answer = result == null ? null : result.answers().get(QUESTION_ID);
            if (!(answer instanceof ChoiceAnswer choice) || choice.choice() == null || choice.choice().isBlank()) {
                LOG.debug("JEV 返回缺少意图问题的有效选择答案，回落本地决策模型");
                return fallback.classify(normalizedText, entities, candidates);
            }
            String picked = choice.choice();
            double confidence = confidence(choice, picked);
            if (UNKNOWN_OPTION.equals(picked)) {
                return new IntentResolution(IntentResolution.UNKNOWN_LABEL, confidence,
                        IntentResolution.UNKNOWN_AGENT_ID, Map.of(), null, IntentResolution.Source.LLM);
            }
            AgentCandidate pickedCandidate = candidates.stream()
                    .filter(candidate -> candidate.agentId().equals(picked))
                    .findFirst()
                    .orElse(null);
            if (pickedCandidate == null) {
                LOG.debug("JEV 选择越出候选闭集：{}", picked);
                return fallback.classify(normalizedText, entities, candidates);
            }
            String label = pickedCandidate.name() == null || pickedCandidate.name().isBlank()
                    ? IntentResolution.UNKNOWN_LABEL
                    : pickedCandidate.name();
            return new IntentResolution(label, confidence, pickedCandidate.agentId(),
                    Map.of(), null, IntentResolution.Source.LLM);
        } catch (Exception e) {
            // 云端持续不可用时只记一次 WARN（后续降 DEBUG），避免逐请求刷屏淹没其他日志。
            if (jevFailureWarned.compareAndSet(false, true)) {
                LOG.warn("JEV 云端判定失败，回落本地决策模型：{}", e.getMessage());
            } else {
                LOG.debug("JEV 云端判定持续失败，回落本地决策模型：{}", e.getMessage());
            }
            return fallback.classify(normalizedText, entities, candidates);
        }
    }

    /** 包级可见：JEV 失败是否已 WARN 过，供节流行为测试断言。 */
    boolean hasWarnedJevFailure() {
        return jevFailureWarned.get();
    }

    /** 组装判定上下文（用户请求 + 已抽取实体），作为 SystemOne 契约的 state.content。 */
    private static String instructions(String normalizedText, Map<String, String> entities) {
        StringBuilder instructions = new StringBuilder(
                "从候选闭集中选出最能承接用户请求的 Agent；所有候选都不合适时选择 unknown。用户请求：");
        instructions.append(normalizedText == null ? "" : normalizedText);
        if (entities != null && !entities.isEmpty()) {
            instructions.append("。已抽取实体：").append(entities);
        }
        return instructions.toString();
    }

    /** 取所选选项的置信度：优先 choice.confidence，否则取概率分布中该选项的概率；越界/NaN 归 0。 */
    private static double confidence(ChoiceAnswer choice, String picked) {
        double value;
        if (choice.confidence() != null) {
            value = choice.confidence();
        } else {
            Map<String, Double> probabilities = choice.probabilities();
            value = probabilities == null ? 0.0d : probabilities.getOrDefault(picked, 0.0d);
        }
        // SystemOne 校准置信度契约要求 [0,1]；越界 / NaN / ±Inf 一律视为无效答案
        // （返回 0 触发下游 LOW_CONFIDENCE fallback），避免 NaN 绕过阈值比较。
        return Double.isFinite(value) && value >= 0.0d && value <= 1.0d ? value : 0.0d;
    }
}
