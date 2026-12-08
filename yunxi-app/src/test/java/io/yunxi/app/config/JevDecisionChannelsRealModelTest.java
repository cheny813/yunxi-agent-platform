package io.yunxi.app.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agentscope.extensions.judge.jev.JevClient;
import io.yunxi.capability.SystemOneFineRankingScorer;
import io.yunxi.capability.TaskSignals;
import io.yunxi.intelligence.AgentCandidate;
import io.yunxi.intelligence.IntentClassifier;
import io.yunxi.intelligence.IntentResolution;
import io.yunxi.intelligence.JevIntentClassifier;
import io.yunxi.intelligence.LocalDecisionIntentClassifier;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/**
 * 商业决策模型（SystemOne 判定服务，decision-model）双决策通道真实验证：
 * 意图 LLM 分类（JEV 闭集契约 + unknown 兜底）与自动选型精排（概率分布降序偏好序列）。
 *
 * <p>依赖真实判定服务与 DASHSCOPE_API_KEY 环境变量，门控运行：
 * {@code mvn test -Dtest=JevDecisionChannelsRealModelTest -Dyunxi.jev.it=true}；
 * 未开门槛或未设密钥时跳过，不进常规测试矩阵。</p>
 */
@EnabledIfSystemProperty(named = "yunxi.jev.it", matches = "true")
class JevDecisionChannelsRealModelTest {

    private static final String BASE_URL =
            "https://llm-zcmgdecox0yio073.cn-beijing.maas.aliyuncs.com/compatible-mode/v1";

    private JevClient client() {
        String apiKey = System.getenv("DASHSCOPE_API_KEY");
        Assumptions.assumeTrue(apiKey != null && !apiKey.isBlank(), "DASHSCOPE_API_KEY 未设置，跳过");
        return JevClient.builder().baseUrl(BASE_URL).apiKey(apiKey.trim()).model("decision-model")
                .timeout(Duration.ofSeconds(60)).build();
    }

    private static List<AgentCandidate> candidates() {
        return List.of(
                new AgentCandidate("nutrition-advisor", "营养顾问", "饮食营养分析、膳食搭配建议"),
                new AgentCandidate("sql-analyst", "数据分析", "数据库查询、指标统计与报表"),
                new AgentCandidate("order-helper", "订单助手", "订单查询、退款与物流问题"));
    }

    @Test
    void intentClassifier_routesToClosedSetWinner() {
        // fallback：仅当判定越界 / 缺答案时触发，返回 UNKNOWN（真实链路断言只锚定主路径）。
        IntentClassifier fallback = (text, entities, cands) -> new IntentResolution(
                IntentResolution.UNKNOWN_LABEL, 0.0d, IntentResolution.UNKNOWN_AGENT_ID,
                Map.of(), null, IntentResolution.Source.KEYWORD);
        JevIntentClassifier classifier = new JevIntentClassifier(client(), fallback);

        IntentResolution resolution = classifier.classify("帮我查一下订单为什么还没退款", Map.of(), candidates());

        assertNotNull(resolution, "判定服务必须返回意图结果");
        assertEquals("order-helper", resolution.targetAgentId(), "订单问题应路由到订单助手");
        assertTrue(resolution.confidence() >= 0.0d && resolution.confidence() <= 1.0d, "置信度须在 [0,1] 区间");
    }

    @Test
    void fineRanking_ordersByProbabilityAndKeepsAllCandidates() {
        SystemOneFineRankingScorer scorer = new SystemOneFineRankingScorer(client());

        List<String> candidates = List.of("sql-analyst", "nutrition-advisor", "order-helper");
        TaskSignals signals = new TaskSignals(TaskSignals.MediaType.TEXT, 4_000, true, "数据库统计查询");

        List<String> ranked = scorer.rank("agent-1", signals, new java.util.ArrayList<>(candidates));

        assertEquals(candidates.size(), ranked.size(), "偏好序列不得丢失候选");
        assertEquals("sql-analyst", ranked.get(0), "数据库任务信号应把数据分析模型提到最前");
    }
}
