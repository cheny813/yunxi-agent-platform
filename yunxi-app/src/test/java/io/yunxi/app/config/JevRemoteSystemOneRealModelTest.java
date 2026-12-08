package io.yunxi.app.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agentscope.extensions.judge.jev.ChoiceAnswer;
import io.agentscope.extensions.judge.jev.ChoiceQuestion;
import io.agentscope.extensions.judge.jev.JevClient;
import io.agentscope.extensions.judge.jev.NoulAnswer;
import io.agentscope.extensions.judge.jev.NoulQuestion;
import io.agentscope.extensions.judge.jev.ScoreAnswer;
import io.agentscope.extensions.judge.jev.ScoreQuestion;
import io.agentscope.extensions.judge.jev.SystemOneRequest;
import io.agentscope.extensions.judge.jev.SystemOneResult;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import reactor.core.publisher.Mono;

/**
 * JEV remote-systemone 模式真实验证：直连 SystemOne 判定服务（商业决策模型 decision-model），
 * 校验框架 {@code JevClient} 与真实判定服务的契约闭环（三类问题 + 校准置信度 + 用量统计）。
 *
 * <p>依赖真实判定服务与 DASHSCOPE_API_KEY 环境变量，门控运行：
 * {@code mvn test -Dtest=JevRemoteSystemOneRealModelTest -Dyunxi.jev.it=true}；
 * 未开门槛或未设密钥时跳过，不进常规测试矩阵。</p>
 */
@EnabledIfSystemProperty(named = "yunxi.jev.it", matches = "true")
class JevRemoteSystemOneRealModelTest {

    private static final String BASE_URL =
            "https://llm-zcmgdecox0yio073.cn-beijing.maas.aliyuncs.com/compatible-mode/v1";

    private JevClient client() {
        String apiKey = System.getenv("DASHSCOPE_API_KEY");
        Assumptions.assumeTrue(apiKey != null && !apiKey.isBlank(), "DASHSCOPE_API_KEY 未设置，跳过");
        return JevClient.builder().baseUrl(BASE_URL).apiKey(apiKey.trim()).model("decision-model").build();
    }

    @Test
    void systemOneJudge_returnsCalibratedAnswers() {
        JevClient client = client();

        SystemOneRequest request = SystemOneRequest.builder()
                .state(Map.of("ticket_id", "case-9007",
                        "content", "订单支付后超过 24 小时仍未到账，用户无法继续使用核心服务，要求立即处理。"))
                .question("department", new ChoiceQuestion("应该由哪个团队处理？",
                        Map.of("billing", "支付、退款和账单问题",
                                "technical", "产品故障和集成问题")))
                .question("escalate", new NoulQuestion("是否需要立即通知值班人员？", null))
                .question("severity", new ScoreQuestion("这个问题有多严重？", List.of(
                        "轻微问题，不影响功能",
                        "部分功能受影响，但存在替代方案",
                        "核心功能不可用，没有替代方案",
                        "造成严重业务或安全影响")))
                .build();

        SystemOneResult result = client.systemOne(request).block(Duration.ofSeconds(60));

        assertNotNull(result, "判定服务必须返回结果");
        assertEquals(3, result.answers().size(), "三个问题须全部有答案");
        assertTrue(result.usage().inputTokens() > 0, "须返回输入 token 用量");

        // 契约锚定断言：三类答案须以强类型返回（choice 标签 / noul 概率 / score 档位），
        // 确认框架 Jackson 反序列化与真实服务响应字段完全对齐。
        assertTrue(result.answers().get("department") instanceof ChoiceAnswer,
                "choice 答案须反序列化为 ChoiceAnswer");
        assertTrue(result.answers().get("escalate") instanceof NoulAnswer,
                "noul 答案须反序列化为 NoulAnswer");
        NoulAnswer escalate = (NoulAnswer) result.answers().get("escalate");
        assertNotNull(escalate.noul(), "noul 答案须携带校准概率");
        assertTrue(escalate.noul() >= 0.0 && escalate.noul() <= 1.0, "校准概率须在 [0,1] 区间");
        assertTrue(result.answers().get("severity") instanceof ScoreAnswer,
                "score 答案须反序列化为 ScoreAnswer");
    }
}
