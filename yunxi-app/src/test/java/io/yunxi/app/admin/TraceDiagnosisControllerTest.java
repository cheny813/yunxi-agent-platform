package io.yunxi.app.admin;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.yunxi.app.AdminIdentityResolver;
import io.yunxi.app.diagnosis.DiagnosisResult;
import io.yunxi.app.diagnosis.DiagnosisService;
import io.yunxi.app.diagnosis.DiagnosisStore;
import io.yunxi.app.diagnosis.DiagnosisStoreRow;
import io.yunxi.definition.AdminCredential;
import io.yunxi.observability.AdminAuditSink;
import io.yunxi.observability.TraceQuery;
import io.yunxi.observability.TraceRecord;
import io.yunxi.observability.TraceStore;
import io.yunxi.observability.TraceSummary;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 诊断与问题中心控制器：tenantId 必填、归属 404/403、默认筛选与审计测试。 */
class TraceDiagnosisControllerTest {

    private DiagnosisService diagnosisService;
    private TraceStore traceStore;
    private DiagnosisStore diagnosisStore;
    private AdminAuditSink auditSink;
    private MockMvc mockMvc;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        diagnosisService = mock(DiagnosisService.class);
        traceStore = mock(TraceStore.class);
        diagnosisStore = mock(DiagnosisStore.class);
        auditSink = mock(AdminAuditSink.class);
        ObjectProvider<AdminAuditSink> auditProvider = mock(ObjectProvider.class);
        when(auditProvider.getIfAvailable()).thenReturn(auditSink);
        AdminIdentityResolver identityResolver = mock(AdminIdentityResolver.class);
        when(identityResolver.current()).thenReturn(AdminCredential.fullAccess("admin-ops", ""));

        mockMvc = MockMvcBuilders.standaloneSetup(new TraceDiagnosisController(
                        diagnosisService, traceStore, diagnosisStore, identityResolver, auditProvider))
                .setMessageConverters(new JacksonJsonHttpMessageConverter())
                .build();
    }

    @Test
    void diagnosisRequiresTenantAndEnforcesOwnership() throws Exception {
        mockMvc.perform(post("/v1/admin/traces/t1/diagnosis")).andExpect(status().isBadRequest());

        when(traceStore.read("t1")).thenReturn(new TraceRecord("t1", "u", "tenant-b", "s",
                Instant.now(), List.of()));
        mockMvc.perform(post("/v1/admin/traces/t1/diagnosis").param("tenantId", "tenant-a"))
                .andExpect(status().isNotFound());
    }

    @Test
    void successfulDiagnosisReturnsResultAndWritesAudit() throws Exception {
        when(traceStore.read("t1")).thenReturn(new TraceRecord("t1", "u", "tenant-a", "s",
                Instant.now(), List.of()));
        DiagnosisResult result = new DiagnosisResult("t1", "tenant-a", "RULE_ONLY", false,
                "diagnosis_model_not_configured", "QUOTA", "配额超限", "已达每日上限", 0.8,
                List.of(), List.of(), List.of(), "", 0, 0, 0, "2026-12-31T00:00:00Z");
        when(diagnosisService.diagnose(eq("tenant-a"), eq("t1"), anyBoolean())).thenReturn(result);

        mockMvc.perform(post("/v1/admin/traces/t1/diagnosis")
                        .param("tenantId", "tenant-a"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mode").value("RULE_ONLY"))
                .andExpect(jsonPath("$.problemLocation").value("QUOTA"));

        verify(auditSink).emit(any());
    }

    @Test
    void problemsEndpointDefaultsToOverallFailureAndMergesDiagnosisFlag() throws Exception {
        Instant now = Instant.now();
        when(traceStore.query(any(TraceQuery.class))).thenReturn(List.of(
                new TraceSummary("tr-1", "u1", "tenant-a", "s1", now, 3, "ERROR", 2, 120,
                        "model failed", "http.server POST", "mixed")));
        when(diagnosisStore.findSummaries(eq("tenant-a"), any())).thenReturn(List.of(
                new DiagnosisStoreRow("tr-1", "tenant-a", "LLM_ASSISTED",
                        "{\"problemLocation\":\"MODEL\"}", "m", 10, 5, 1L, "h", "op",
                        "2026-12-31T00:00:00Z")));

        mockMvc.perform(get("/v1/admin/diagnostics/problems").param("tenantId", "tenant-a"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].traceId").value("tr-1"))
                .andExpect(jsonPath("$.items[0].diagnosed").value(true))
                .andExpect(jsonPath("$.items[0].problemLocation").value("MODEL"))
                .andExpect(jsonPath("$.items[0].diagnosisMode").value("LLM_ASSISTED"));

        ArgumentCaptor<TraceQuery> queryCaptor = ArgumentCaptor.forClass(TraceQuery.class);
        verify(traceStore).query(queryCaptor.capture());
        org.assertj.core.api.Assertions.assertThat(queryCaptor.getValue().status()).isEqualTo("ERROR");
        org.assertj.core.api.Assertions.assertThat(queryCaptor.getValue().hasErrorOnly()).isFalse();

        mockMvc.perform(get("/v1/admin/diagnostics/problems")
                        .param("tenantId", "tenant-a")
                        .param("hasErrorOnly", "true"))
                .andExpect(status().isOk());
        ArgumentCaptor<TraceQuery> secondCaptor = ArgumentCaptor.forClass(TraceQuery.class);
        org.mockito.Mockito.verify(traceStore, org.mockito.Mockito.times(2)).query(secondCaptor.capture());
        org.assertj.core.api.Assertions.assertThat(secondCaptor.getValue().hasErrorOnly()).isTrue();
        org.assertj.core.api.Assertions.assertThat(secondCaptor.getValue().status()).isEmpty();

        mockMvc.perform(get("/v1/admin/diagnostics/problems"))
                .andExpect(status().isBadRequest());
    }
}
