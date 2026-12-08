package io.yunxi.app.admin;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.yunxi.observability.MetricRegistry;
import io.yunxi.observability.MetricSnapshot;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 指标快照端点契约：返回计数器/仪表/采集时刻，不要求 tenantId（平台级聚合值）。 */
class MetricsQueryControllerTest {

    private MetricRegistry registry;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        registry = mock(MetricRegistry.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new MetricsQueryController(registry))
                .setMessageConverters(new MappingJackson2HttpMessageConverter())
                .build();
    }

    @Test
    void returnsSnapshot() throws Exception {
        when(registry.snapshot()).thenReturn(new MetricSnapshot(
                Map.of("agent.invocations", 42L), Map.of("queue.depth", 3.0),
                Instant.parse("2026-01-01T00:00:00Z")));
        mockMvc.perform(get("/v1/admin/metrics"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.counters['agent.invocations']").value(42))
                .andExpect(jsonPath("$.gauges['queue.depth']").value(3.0))
                .andExpect(jsonPath("$.capturedAt").value("2026-01-01T00:00:00Z"));
        verify(registry).snapshot();
    }
}
