package io.yunxi.app;

import io.yunxi.app.admin.AdminAuditQueryController;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.yunxi.observability.AdminAuditEvent;
import io.yunxi.observability.AdminAuditQuery;
import io.yunxi.observability.AdminAuditSink;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 管理审计查询端点契约：tenantId 必填、参数透传、非法参数 400。 */
class AdminAuditQueryControllerTest {

    private AdminAuditSink sink;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        sink = mock(AdminAuditSink.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new AdminAuditQueryController(sink))
                .setMessageConverters(new MappingJackson2HttpMessageConverter())
                .build();
    }

    @Test
    void queryRequiresTenant() throws Exception {
        mockMvc.perform(get("/v1/admin/audit?limit=10"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void queryReturnsEvents() throws Exception {
        when(sink.query(any(AdminAuditQuery.class))).thenReturn(List.of(
                new AdminAuditEvent(Instant.parse("2026-01-01T00:00:00Z"), "alice", "t1",
                        "application.register", "app1", "SUCCESS", Map.of())));
        mockMvc.perform(get("/v1/admin/audit")
                        .param("tenantId", "t1")
                        .param("action", "application.register")
                        .param("offset", "0")
                        .param("limit", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].tenantId").value("t1"))
                .andExpect(jsonPath("$[0].action").value("application.register"));
        verify(sink).query(any(AdminAuditQuery.class));
    }

    @Test
    void queryRejectsInvalidPagination() throws Exception {
        mockMvc.perform(get("/v1/admin/audit")
                        .param("tenantId", "t1")
                        .param("limit", "999"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void queryRejectsInvalidTime() throws Exception {
        mockMvc.perform(get("/v1/admin/audit")
                        .param("tenantId", "t1")
                        .param("from", "not-an-instant"))
                .andExpect(status().isBadRequest());
    }
}
