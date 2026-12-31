package io.yunxi.app.admin;

import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.yunxi.app.AdminIdentityResolver;
import io.yunxi.app.observability.TraceAggregator;
import io.yunxi.definition.AdminCredential;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 浏览器 span 上报接口：权限边界、批量上限、开关静默丢弃与字段清洗测试。 */
class TraceBrowserIngestControllerTest {

    private TraceAggregator aggregator;
    private AdminIdentityResolver identityResolver;
    private AdminCredential credential;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        aggregator = mock(TraceAggregator.class);
        identityResolver = mock(AdminIdentityResolver.class);
        credential = AdminCredential.fullAccess("root", "");
        when(identityResolver.current()).thenAnswer(inv -> credential);
        when(aggregator.ingestExternalSpans(anyString(), anyString(), anyList())).thenAnswer(inv -> {
            java.util.List<?> list = inv.getArgument(2);
            return list.size();
        });
        mount(true);
    }

    private void mount(boolean enabled) {
        TraceBrowserIngestController controller = new TraceBrowserIngestController(
                aggregator, identityResolver, enabled, "yunxi-platform");
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setMessageConverters(new JacksonJsonHttpMessageConverter())
                .build();
    }

    private static String batchJson(String tenantId, int count) {
        StringBuilder sb = new StringBuilder("{\"tenantId\":\"" + tenantId + "\",\"spans\":[");
        for (int i = 0; i < count; i++) {
            if (i > 0) sb.append(',');
            sb.append("{\"traceId\":\"").append(String.format("%032x", i + 1))
                    .append("\",\"spanId\":\"").append(String.format("%016x", i + 1))
                    .append("\",\"name\":\"window.error\",\"status\":\"ERROR\",\"attributes\":{}}");
        }
        return sb.append("]}").toString();
    }

    @Test
    void explicitForeignTenantHintRejectedWith403() throws Exception {
        credential = new AdminCredential("limited", "", "", io.yunxi.definition.AdminAccountStatus.ACTIVE,
                java.util.List.of("*"), io.yunxi.definition.AdminTenantScope.LIST, java.util.List.of("t1"));
        mockMvc.perform(post("/v1/admin/observability/browser-spans")
                        .contentType("application/json").content(batchJson("t2", 1)))
                .andExpect(status().isForbidden());
        verify(aggregator, never()).ingestExternalSpans(anyString(), anyString(), anyList());
    }

    @Test
    void blankTenantRequiresAccessToPlatformTenant() throws Exception {
        credential = new AdminCredential("limited", "", "", io.yunxi.definition.AdminAccountStatus.ACTIVE,
                java.util.List.of("*"), io.yunxi.definition.AdminTenantScope.LIST, java.util.List.of("t1"));
        mockMvc.perform(post("/v1/admin/observability/browser-spans")
                        .contentType("application/json").content(batchJson("", 1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accepted").value(0))
                .andExpect(jsonPath("$.dropped").value(1));
        verify(aggregator, never()).ingestExternalSpans(anyString(), anyString(), anyList());
    }

    @Test
    void batchOver100Rejected400AndDisabledSwitchReturns200WithZeroAccepted() throws Exception {
        mockMvc.perform(post("/v1/admin/observability/browser-spans")
                        .contentType("application/json").content(batchJson("t1", 101)))
                .andExpect(status().isBadRequest());

        mount(false);
        mockMvc.perform(post("/v1/admin/observability/browser-spans")
                        .contentType("application/json").content(batchJson("t1", 3)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accepted").value(0))
                .andExpect(jsonPath("$.dropped").value(3));
        verify(aggregator, never()).ingestExternalSpans(anyString(), anyString(), anyList());
    }

    @Test
    @SuppressWarnings("unchecked")
    void validBatchPassesCleanedMapsWithOnlyKnownFields() throws Exception {
        mockMvc.perform(post("/v1/admin/observability/browser-spans")
                        .contentType("application/json").content(batchJson("t1", 2)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accepted").value(2))
                .andExpect(jsonPath("$.dropped").value(0));

        ArgumentCaptor<java.util.List<java.util.Map<String, Object>>> captor =
                ArgumentCaptor.forClass(java.util.List.class);
        verify(aggregator).ingestExternalSpans(org.mockito.ArgumentMatchers.eq("t1"),
                anyString(), captor.capture());
        org.assertj.core.api.Assertions.assertThat(captor.getValue()).hasSize(2)
                .allSatisfy(m -> org.assertj.core.api.Assertions.assertThat(m.get("source")).isEqualTo("browser"));
    }
}
