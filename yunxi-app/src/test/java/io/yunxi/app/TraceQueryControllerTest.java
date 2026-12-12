package io.yunxi.app;

import io.yunxi.app.admin.TraceQueryController;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.yunxi.observability.TraceQuery;
import io.yunxi.observability.TraceRecord;
import io.yunxi.observability.TraceStore;
import io.yunxi.observability.TraceSummary;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.StringHttpMessageConverter;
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
                .setMessageConverters(
                        new MappingJackson2HttpMessageConverter(),
                        new StringHttpMessageConverter())
                .build();
    }

    private static TraceRecord record(String traceId, String tenant) {
        return new TraceRecord(traceId, "alice", tenant, "s1",
                Instant.parse("2026-01-01T00:00:00Z"), List.of(Map.of("kind", "test")));
    }

    private static TraceSummary summary(String traceId, String tenant) {
        return new TraceSummary(traceId, "alice", tenant, "s1",
                Instant.parse("2026-01-01T00:00:00Z"), 3);
    }

    @Test
    void queryRequiresTenant() throws Exception {
        mockMvc.perform(get("/v1/admin/traces"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void queryReturnsRecords() throws Exception {
        when(store.query(any(TraceQuery.class))).thenReturn(List.of(summary("t1", "tenant-a")));
        mockMvc.perform(get("/v1/admin/traces")
                        .param("tenantId", "tenant-a")
                        .param("limit", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].traceId").value("t1"))
                .andExpect(jsonPath("$[0].tenantId").value("tenant-a"))
                .andExpect(jsonPath("$[0].spanCount").value(3))
                .andExpect(jsonPath("$[0].spans").doesNotExist());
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

    @Test
    void replayRequiresTenant() throws Exception {
        mockMvc.perform(get("/v1/admin/traces/t1/replay"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void replayRejectsBlankTenant() throws Exception {
        mockMvc.perform(get("/v1/admin/traces/t1/replay").param("tenantId", " "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("tenantId 必填"));
    }

    @Test
    void replayRejectsTenantMismatch() throws Exception {
        when(store.read("t1")).thenReturn(record("t1", "tenant-b"));
        mockMvc.perform(get("/v1/admin/traces/t1/replay").param("tenantId", "tenant-a"))
                .andExpect(status().isNotFound());
    }

    @Test
    void replayRejectsMissingTrace() throws Exception {
        when(store.read("missing")).thenReturn(null);
        mockMvc.perform(get("/v1/admin/traces/missing/replay").param("tenantId", "tenant-a"))
                .andExpect(status().isNotFound());
    }

    @Test
    void replayReturnsOrderedSseEvents() throws Exception {
        TraceRecord replayRecord = new TraceRecord(
                "t1", "alice", "tenant-a", "s1",
                Instant.parse("2026-01-01T00:00:00Z"),
                List.of(
                        Map.of("spanId", "late", "startEpochNanos", 300L,
                                "attributes", Map.of("gen_ai.operation.name", "invoke_agent")),
                        Map.of("spanId", "early", "startEpochNanos", 100L,
                                "attributes", Map.of("gen_ai.operation.name", "chat"))));
        when(store.read("t1")).thenReturn(replayRecord);

        String body = mockMvc.perform(get("/v1/admin/traces/t1/replay")
                        .param("tenantId", "tenant-a"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_EVENT_STREAM))
                .andExpect(header().string("Content-Type", containsString("charset=UTF-8")))
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertThat(body).contains("event: span", "event: done");
        assertThat(body).contains("\"spanId\":\"early\"", "\"spanId\":\"late\"");
        assertThat(body).contains("\"offsetNanos\":0", "\"offsetNanos\":200");
        assertThat(body).contains("\"gen_ai.operation.name\":\"chat\"");
        assertThat(body.indexOf("\"spanId\":\"early\""))
                .isLessThan(body.indexOf("\"spanId\":\"late\""));
        assertThat(body.indexOf("event: done"))
                .isGreaterThan(body.indexOf("\"spanId\":\"late\""));
        verify(store, never()).record(any(TraceRecord.class));
    }
}
