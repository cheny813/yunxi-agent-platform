package io.yunxi.capability;

import io.agentscope.extensions.judge.jev.Answer;
import io.agentscope.extensions.judge.jev.ChoiceAnswer;
import io.agentscope.extensions.judge.jev.ChoiceQuestion;
import io.agentscope.extensions.judge.jev.JevClient;
import io.agentscope.extensions.judge.jev.SystemOneRequest;
import io.agentscope.extensions.judge.jev.SystemOneResult;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * SystemOne 精排器：自动选型精排的商业决策模型通道。复用框架 JEV 扩展的 SystemOne 判定契约
 * （{@link ChoiceQuestion} 闭集单选 + 校准概率分布）——候选模型逻辑名即选项，任务信号作判定指令，
 * 判定服务返回的概率分布按值降序即偏好序列，与 chat 通道（Telev1）的「提首 + 补位」语义对齐：
 * 最优者（choice / 最高概率）提首，其余候选按概率降序排列，未获得概率的候选按规则式原序补位，保证不丢候选。
 *
 * <p>判定失败 / 结果缺失 / 答案类型不符 / 候选超出闭集上限（255）一律回退规则式（返回空列表），
 * 不影响自动选型主体可用。两种通道（本类与 {@link Telev1FineRankingScorer}）实现同一
 * {@link FineRankingScorer} 接口，装配层按配置二选一，对自动选型透明可替换。</p>
 */
public class SystemOneFineRankingScorer implements FineRankingScorer {

    /** 精排回退/失败诊断的日志入口。 */
    private static final Logger log = LoggerFactory.getLogger(SystemOneFineRankingScorer.class);

    /** SystemOne 闭集单选题的 questionId="selection"：判定服务按该 id 返回 ChoiceAnswer。 */
    private static final String QUESTION_ID = "selection";

    /** SystemOne 闭集选项上限 255：超出即回退规则式，不截断候选（截断会误导判定）。 */
    private static final int CLOSED_SET_LIMIT = 255;

    /** 共享的 SystemOne 判定客户端（经框架 JEV 扩展直连远程判定服务）。 */
    private final JevClient client;

    /** 注入 SystemOne 判定客户端；调用超时由 client builder 统一配置（{@code JevClient.DEFAULT_TIMEOUT}）。 */
    public SystemOneFineRankingScorer(JevClient client) {
        this.client = client;
    }

    /**
     * 远程 SystemOne 闭集精排：候选<=1 时原样返回；超上限 / 调用失败 / 结果无效时回退规则式（返回空列表）；
     * 结果有效时按概率偏好重排并返回完整候选序列。
     */
    @Override
    public List<String> rank(String agentId, TaskSignals signals, List<String> ruleBasedCandidates) {
        if (ruleBasedCandidates == null || ruleBasedCandidates.size() <= 1) {
            // 0 或 1 个候选时无需重排。
            return ruleBasedCandidates;
        }
        if (ruleBasedCandidates.size() > CLOSED_SET_LIMIT) {
            log.debug("候选数 {} 超出 SystemOne 闭集上限 {}，精排回退规则式（agent={}）",
                    ruleBasedCandidates.size(), CLOSED_SET_LIMIT, agentId);
            return List.of();
        }
        SystemOneResult result;
        try {
            result = client.systemOneBlocking(request(signals, ruleBasedCandidates));
        } catch (Exception e) {
            log.warn("SystemOne 精排调用失败，回退规则式（agent={}）：{}", agentId, e.toString());
            return List.of();
        }
        if (result == null) {
            log.debug("SystemOne 精排返回空结果，回退规则式（agent={}）", agentId);
            return List.of();
        }
        Answer answer = result.answers().get(QUESTION_ID);
        if (!(answer instanceof ChoiceAnswer choice) || choice.choice() == null || choice.choice().isBlank()) {
            log.debug("SystemOne 精排缺少有效选择答案，回退规则式（agent={}）", agentId);
            return List.of();
        }
        return orderedByPreference(choice, ruleBasedCandidates);
    }

    /** 构造 SystemOne 闭集单选请求：候选逻辑名即选项，任务信号作为判定指令放入 state.content（契约要求非空）。 */
    private SystemOneRequest request(TaskSignals signals, List<String> candidates) {
        Map<String, Object> criteria = new LinkedHashMap<>();
        for (String candidate : candidates) {
            criteria.put(candidate, "模型逻辑名 " + candidate);
        }
        // SystemOne 契约要求 state 非空：任务信号作为判定上下文放入 state.content。
        return SystemOneRequest.builder()
                .state(Map.of("content", instructions(signals)))
                .question(QUESTION_ID, new ChoiceQuestion("从候选闭集中选出最适合承接该任务的模型", criteria))
                .build();
    }

    /** 把任务信号拼成判定指令文本（媒体类型 / 估算 token / 工具密集 / 用户意图）。 */
    private static String instructions(TaskSignals signals) {
        StringBuilder sb = new StringBuilder(
                "从候选模型闭集中选出最适合承接该任务的一个模型。任务信号：");
        sb.append("媒体类型=").append(signals.mediaType());
        sb.append("，估算 token=").append(signals.estimatedTokens());
        sb.append("，工具密集=").append(signals.toolHeavy());
        if (signals.userIntent() != null) {
            sb.append("，用户意图=").append(signals.userIntent());
        }
        return sb.toString();
    }

    /**
     * 按偏好产出完整序列：最优者提首，其余按概率降序，未获得概率的候选按规则式原序补位；
     * 越出候选闭集的偏好名忽略。
     */
    private static List<String> orderedByPreference(ChoiceAnswer choice, List<String> candidates) {
        String top = choice.choice();
        Map<String, Double> probabilities = choice.probabilities() == null ? Map.of() : choice.probabilities();
        List<String> ranked = new ArrayList<>(candidates.size());
        if (candidates.contains(top)) {
            ranked.add(top);
        }
        List<String> rest = new ArrayList<>(candidates);
        rest.removeIf(ranked::contains);
        rest.sort((a, b) -> Double.compare(
                probabilities.getOrDefault(b, Double.NEGATIVE_INFINITY),
                probabilities.getOrDefault(a, Double.NEGATIVE_INFINITY)));
        ranked.addAll(rest);
        return ranked.size() == candidates.size() ? List.copyOf(ranked) : List.of();
    }


}
