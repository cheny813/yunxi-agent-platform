package io.yunxi.app.diagnosis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.yunxi.app.billing.AiBudgetExceededException;
import io.yunxi.app.billing.GovernedModelInvoker;
import io.yunxi.app.billing.GovernedModelRequest;
import io.yunxi.app.billing.GovernedModelResult;
import io.yunxi.app.billing.LedgerTraceUsageProjection;
import io.yunxi.app.billing.UsageAttribution;
import io.yunxi.app.billing.UsageLedgerStore;
import io.yunxi.definition.ActorType;
import io.yunxi.definition.ChargeMode;
import io.yunxi.definition.CostBearerType;
import io.yunxi.observability.InMemoryTraceStore;
import io.yunxi.observability.TraceRecord;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

/** 规则+大模型协同诊断服务：LLM 成功、降级、幻觉过滤与缓存测试。 */
class DiagnosisServiceTest {

    private InMemoryTraceStore traceStore;
    private DiagnosisStore diagnosisStore;
    private GovernedModelInvoker invoker;
    private UsageLedgerStore usageLedgerStore;
    private String traceId;

    @BeforeEach
    void setUp() throws Exception {
        traceStore = new InMemoryTraceStore();
        JdbcDataSource ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:diag-svc-" + System.nanoTime() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        try (var c = ds.getConnection(); var s = c.createStatement()) {
            s.execute("CREATE TABLE yunxi_diagnosis_record ("
                    + "trace_id VARCHAR(128) NOT NULL, tenant_id VARCHAR(128) NOT NULL, "
                    + "mode VARCHAR(32) NOT NULL, result_json TEXT NOT NULL, "
                    + "model_id VARCHAR(255) NOT NULL DEFAULT '', "
                    + "input_tokens BIGINT NOT NULL DEFAULT 0, output_tokens BIGINT NOT NULL DEFAULT 0, "
                    + "cost_micros BIGINT NOT NULL DEFAULT 0, trace_hash VARCHAR(64) NOT NULL DEFAULT '', "
                    + "operator VARCHAR(128) NOT NULL DEFAULT '', created_at VARCHAR(40) NOT NULL, "
                    + "PRIMARY KEY (trace_id, tenant_id))");
        }
        diagnosisStore = new DiagnosisStore(ds, "yunxi_diagnosis_record");
        invoker = mock(GovernedModelInvoker.class);
        usageLedgerStore = mock(UsageLedgerStore.class);

        traceId = "a".repeat(32);
        traceStore.record(new TraceRecord(traceId, "u1", "t1", "s1", Instant.now(), List.of(
                Map.of("spanId", "1111111111111111", "name", "http.server POST", "status", "ERROR",
                        "statusDescription", "Tenant quota exceeded", "source", "http",
                        "instrumentation", "io.yunxi.http", "startEpochNanos", 10L, "endEpochNanos", 20L,
                        "attributes", Map.of("error.code", "quota_exceeded", "http.response.status_code", 200,
                                "gen_ai.prompt", "SECRET_PROMPT_MUST_NOT_LEAK", "apiKey", "sk-realkey123456789"),
                        "events", List.of()),
                Map.of("spanId", "2222222222222222", "name", "chat qwen", "status", "ERROR",
                        "statusDescription", "model failed", "source", "agent",
                        "instrumentation", "io.agentscope", "startEpochNanos", 10L, "endEpochNanos", 15L,
                        "attributes", Map.of("gen_ai.request.model", "qwen"), "events", List.of()))));
    }

    private DiagnosisService service(boolean enabled, String modelId) {
        @SuppressWarnings("unchecked")
        ObjectProvider<GovernedModelInvoker> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(invoker);
        return new DiagnosisService(traceStore, diagnosisStore, provider, usageLedgerStore, enabled, modelId,
                20L, 1200, 4);
    }

    @Test
    @SuppressWarnings("unchecked")
    void ledgerTraceUsagesIncludedInPromptWithTenantScopeAndFailureSkipped() {
        String llmJson = "{\"problemLocation\":\"QUOTA\",\"summary\":\"配额超限\",\"rootCause\":\"配额到限\","
                + "\"confidence\":0.9,\"evidenceSpanIds\":[\"1111111111111111\"],"
                + "\"solutions\":[{\"title\":\"查配额\",\"detail\":\"检查配额\",\"actionType\":\"CHECK\","
                + "\"targetRoute\":\"/quota\",\"riskLevel\":\"LOW\",\"steps\":[\"查看配额\"]}]}";
        org.mockito.Mockito.doReturn(new GovernedModelResult(llmJson, 100, 50, true,
                "openai:qwen", 100L, traceId, "r", 100L, attr())).when(invoker).invoke(any());
        when(usageLedgerStore.findByTraceId("t1", traceId, 30)).thenReturn(List.of(
                new LedgerTraceUsageProjection("openai:qwen3.8-flash", 120L, 45L)));

        DiagnosisResult result = service(true, "m").diagnose("t1", traceId, true);
        assertThat(result.mode()).isEqualTo("LLM_ASSISTED");
        ArgumentCaptor<GovernedModelRequest> captor = ArgumentCaptor.forClass(GovernedModelRequest.class);
        verify(invoker).invoke(captor.capture());
        String userMsg = captor.getValue().messages().get(1).getTextContent();
        assertThat(userMsg).contains("ledgerModelCalls").contains("openai:qwen3.8-flash").contains("\"inputTokens\":120");
        verify(usageLedgerStore).findByTraceId("t1", traceId, 30);

        when(usageLedgerStore.findByTraceId("t1", traceId, 30)).thenThrow(new RuntimeException("ledger db down"));
        DiagnosisResult degradedEvidence = service(true, "m").diagnose("t1", traceId, true);
        assertThat(degradedEvidence.mode()).isEqualTo("LLM_ASSISTED");
    }

    private static UsageAttribution attr() {
        return new UsageAttribution("t1", ActorType.STAFF, "OPS_DIAGNOSIS", CostBearerType.PLATFORM,
                "platform", ChargeMode.PLATFORM_ABSORBED, "");
    }

    @Test
    @SuppressWarnings("unchecked")
    void llmSuccessUsesInvokerCostAndFiltersHallucinationAndRoutes() {
        String llmJson = "{\"problemLocation\":\"QUOTA\",\"summary\":\"配额超限导致失败\","
                + "\"rootCause\":\"租户当日 token 配额达到上限\",\"confidence\":0.9,"
                + "\"evidenceSpanIds\":[\"1111111111111111\",\"ffffffffffffffff\"],"
                + "\"solutions\":[{\"title\":\"提高配额\",\"detail\":\"检查并调整配额\",\"actionType\":\"NAVIGATE\","
                + "\"targetRoute\":\"/quota\",\"riskLevel\":\"LOW\",\"steps\":[\"打开配额页\"]},"
                + "{\"title\":\"危险跳转\",\"detail\":\"跳到参数化路由\",\"actionType\":\"NAVIGATE\","
                + "\"targetRoute\":\"/credentials\",\"riskLevel\":\"LOW\",\"steps\":[]}]}";
        when(invoker.invoke(any())).thenReturn(new GovernedModelResult("raw", 900, 120, true,
                "yunxi-model:diag@openai:qwen", 4321L, traceId, "r", 100L, attr()));
        // 把 LLM JSON 放进 result.text
        when(invoker.invoke(any())).thenReturn(new GovernedModelResult(llmJson, 900, 120, true,
                "yunxi-model:diag@openai:qwen", 4321L, traceId, "r", 100L, attr()));

        DiagnosisResult result = service(true, "diag-llm").diagnose("t1", traceId, false);

        assertThat(result.mode()).isEqualTo("LLM_ASSISTED");
        assertThat(result.costMicros()).isEqualTo(4321L);
        assertThat(result.modelId()).isEqualTo("yunxi-model:diag@openai:qwen");
        assertThat(result.evidenceSpanIds()).containsExactly("1111111111111111");
        assertThat(result.solutions()).hasSize(2);
        assertThat(result.solutions().get(0).targetRoute()).isEqualTo("/quota");
        assertThat(result.solutions().get(1).targetRoute()).isEmpty();
        assertThat(result.solutions().get(1).actionType()).isEqualTo("MANUAL");
        assertThat(result.ruleFindings()).anyMatch(r -> r.code().equals("QUOTA_OR_BUDGET_EXCEEDED"));

        ArgumentCaptor<GovernedModelRequest> reqCaptor = ArgumentCaptor.forClass(GovernedModelRequest.class);
        verify(invoker).invoke(reqCaptor.capture());
        String promptText = reqCaptor.getValue().messages().stream()
                .map(m -> m.getTextContent()).reduce("", String::concat);
        assertThat(promptText).doesNotContain("SECRET_PROMPT_MUST_NOT_LEAK")
                .doesNotContain("sk-realkey123456789");
    }

    @Test
    void badJsonBudgetExceededAndMissingModelAllReturnRuleOnly() {
        when(invoker.invoke(any())).thenReturn(new GovernedModelResult("not json at all", 100, 20, true,
                "m", 10L, traceId, "r", 50L, attr()));
        DiagnosisService svc = service(true, "diag-llm");
        DiagnosisResult badJson = svc.diagnose("t1", traceId, false);
        assertThat(badJson.mode()).isEqualTo("RULE_ONLY");
        assertThat(badJson.fallbackReason()).isNotBlank();
        assertThat(badJson.ruleFindings()).isNotEmpty();

        when(invoker.invoke(any())).thenThrow(new AiBudgetExceededException("k", "COST", 1, "over"));
        DiagnosisResult overBudget = svc.diagnose("t1", traceId, true);
        assertThat(overBudget.mode()).isEqualTo("RULE_ONLY");
        assertThat(overBudget.fallbackReason()).contains("budget");

        DiagnosisResult noModel = service(true, "").diagnose("t1", traceId, true);
        assertThat(noModel.mode()).isEqualTo("RULE_ONLY");
        verify(invoker, times(2)).invoke(any());
    }

    @Test
    void cacheHitAvoidsSecondModelCallAndTenantMismatchReturnsNull() {
        String llmJson = "{\"problemLocation\":\"QUOTA\",\"summary\":\"s\",\"rootCause\":\"r\","
                + "\"confidence\":0.8,\"evidenceSpanIds\":[],\"solutions\":[]}";
        when(invoker.invoke(any())).thenReturn(new GovernedModelResult(llmJson, 50, 20, true,
                "m", 10L, traceId, "r", 50L, attr()));
        DiagnosisService svc = service(true, "diag-llm");

        DiagnosisResult first = svc.diagnose("t1", traceId, false);
        assertThat(first.cached()).isFalse();
        DiagnosisResult second = svc.diagnose("t1", traceId, false);
        assertThat(second.cached()).isTrue();

        verify(invoker, times(1)).invoke(any());
        assertThat(svc.diagnose("other-tenant", traceId, false)).isNull();
    }

    @Test
    void transientFailureOnRefreshNeverOverwritesGoodLlmSnapshotOrPoisonsCache() {
        String llmJson = "{\"problemLocation\":\"QUOTA\",\"summary\":\"good\",\"rootCause\":\"r\","
                + "\"confidence\":0.9,\"evidenceSpanIds\":[],\"solutions\":[]}";
        when(invoker.invoke(any())).thenReturn(new GovernedModelResult(llmJson, 50, 20, true,
                "m", 10L, traceId, "r", 50L, attr()));
        DiagnosisService svc = service(true, "diag-llm");

        DiagnosisResult first = svc.diagnose("t1", traceId, false);
        assertThat(first.mode()).isEqualTo("LLM_ASSISTED");

        // 强制重刷时模型超时/预算异常：返回降级 RULE_ONLY，但不覆盖已存好快照
        when(invoker.invoke(any())).thenThrow(new AiBudgetExceededException("k", "COST", 1, "over"));
        DiagnosisResult degraded = svc.diagnose("t1", traceId, true);
        assertThat(degraded.mode()).isEqualTo("RULE_ONLY");
        assertThat(diagnosisStore.find(traceId, "t1").mode()).isEqualTo("LLM_ASSISTED");

        // 后续默认读取仍命中好的 LLM 快照
        DiagnosisResult cached = svc.diagnose("t1", traceId, false);
        assertThat(cached.cached()).isTrue();
        assertThat(cached.mode()).isEqualTo("LLM_ASSISTED");

        // 未缓存轨迹的瞬时超时也不落快照，下一次调用会真实重试模型
        traceId = "b".repeat(32);
        traceStore.record(new TraceRecord(traceId, "u1", "t1", "s1", Instant.now(), List.of(
                Map.of("spanId", "3333333333333333", "name", "chat m", "status", "ERROR",
                        "statusDescription", "down", "source", "agent", "instrumentation", "io.agentscope",
                        "startEpochNanos", 1L, "endEpochNanos", 2L, "attributes", Map.of(), "events", List.of()))));
        DiagnosisResult busy = svc.diagnose("t1", traceId, false);
        assertThat(busy.mode()).isEqualTo("RULE_ONLY");
        assertThat(diagnosisStore.find(traceId, "t1")).isNull();

        org.mockito.Mockito.doReturn(new GovernedModelResult(llmJson, 50, 20, true,
                "m", 10L, traceId, "r", 50L, attr())).when(invoker).invoke(any());
        DiagnosisResult retried = svc.diagnose("t1", traceId, false);
        assertThat(retried.mode()).isEqualTo("LLM_ASSISTED");
    }
}
