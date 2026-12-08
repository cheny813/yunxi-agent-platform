package io.yunxi.app;

import io.yunxi.app.admin.TraceQueryController;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.yunxi.observability.TraceQuery;
import io.yunxi.observability.TraceRecord;
import io.yunxi.observability.TraceStore;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 轨迹查询端点契约：tenantId 必填、单条读取校验归属防越权、非法参数 400。 */
class TraceQueryControllerTest {

    private TraceStore store;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        store = mock(TraceStore.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new TraceQueryController(store))
                .setMessageConverters(new MappingJackson2HttpMessageConverter())
                .build();
    }

    private static TraceRecord record(String traceId, String tenant) {
        return new TraceRecord(traceId, "alice", tenant, "s1",
                Instant.parse("2026-01-01T00:00:00Z"), List.of(Map.of("kind", "test")));
    }

    @Test
    void queryRequiresTenant() throws Exception {
        mockMvc.perform(get("/v1/admin/traces"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void queryReturnsRecords() throws Exception {
        when(store.query(any(TraceQuery.class))).thenReturn(List.of(record("t1", "tenant-a")));
        mockMvc.perform(get("/v1/admin/traces")
                        .param("tenantId", "tenant-a")
                        .param("limit", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].traceId").value("t1"))
                .andExpect(jsonPath("$[0].tenantId").value("tenant-a"));
    }

    @Test
    void queryRejectsInvalidPagination() throws Exception {
        mockMvc.perform(get("/v1/admin/traces")
                        .param("tenantId", "tenant-a")
                        .param("limit", "999"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void getRejectsTenantMismatch() throws Exception {
        when(store.read("t1")).thenReturn(record("t1", "tenant-b"));
        mockMvc.perform(get("/v1/admin/traces/t1").param("tenantId", "tenant-a"))
                .andExpect(status().isNotFound());
    }

    @Test
    void getReturnsOwnRecord() throws Exception {
        when(store.read("t1")).thenReturn(record("t1", "tenant-a"));
        mockMvc.perform(get("/v1/admin/traces/t1").param("tenantId", "tenant-a"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.traceId").value("t1"));
    }

    @Test
    void getWithoutTenantIsBadRequest() throws Exception {
        mockMvc.perform(get("/v1/admin/traces/t1"))
                .andExpect(status().isBadRequest());
    }
}
