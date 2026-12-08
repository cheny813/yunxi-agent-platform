package io.yunxi.app.admin;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.yunxi.observability.InMemoryScheduledRunStore;
import io.yunxi.observability.ScheduledRunRecord;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 调度执行记录查询端点契约：tenantId 必填（红线：不提供跨租户全量）、可选 agentId/status 过滤、
 * 非法参数 400。
 */
class ScheduledRunQueryControllerTest {

    private InMemoryScheduledRunStore store;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        store = new InMemoryScheduledRunStore();
        Instant now = Instant.now();
        store.record(new ScheduledRunRecord("agent-1", "t1", "scheduled:agent-1", "t1",
                "OK", null, "ok", "daily report", now, now));
        store.record(new ScheduledRunRecord("agent-2", "t1", "scheduled:agent-2", "t1",
                "EXECUTION_ERROR", "EXECUTION_ERROR", "boom", null, now, now));
        mockMvc = MockMvcBuilders.standaloneSetup(new ScheduledRunQueryController(store))
                .setMessageConverters(new MappingJackson2HttpMessageConverter())
                .build();
    }

    @Test
    void queriesByTenantWithOutcomeCounts() throws Exception {
        mockMvc.perform(get("/v1/admin/scheduled-runs").param("tenantId", "t1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.runs.length()").value(2));
    }

    @Test
    void filtersByStatusAndAgent() throws Exception {
        mockMvc.perform(get("/v1/admin/scheduled-runs")
                        .param("tenantId", "t1")
                        .param("status", "EXECUTION_ERROR")
                        .param("agentId", "agent-2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.runs[0].status").value("EXECUTION_ERROR"))
                .andExpect(jsonPath("$.runs[0].description").value("boom"));
    }

    @Test
    void missingTenantIdIsRejected() throws Exception {
        mockMvc.perform(get("/v1/admin/scheduled-runs"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void oversizedLimitIsRejected() throws Exception {
        mockMvc.perform(get("/v1/admin/scheduled-runs")
                        .param("tenantId", "t1")
                        .param("limit", "500"))
                .andExpect(status().isBadRequest());
    }
}
