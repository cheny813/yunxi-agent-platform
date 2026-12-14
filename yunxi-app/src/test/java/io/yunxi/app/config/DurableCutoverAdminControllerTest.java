package io.yunxi.app.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.yunxi.app.DurableCutoverPolicy;
import io.yunxi.app.DurableCutoverPolicyHolder;
import io.yunxi.config.ConfigCenter;
import io.yunxi.config.ConfigFragment;
import io.yunxi.observability.AdminAuditEvent;
import io.yunxi.observability.AdminAuditSink;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 切流管理端契约：GET 返回配置/生效/来源；PUT 校验后落片段 + 本实例即时换引用 + 审计；非法 400 不落库。 */
class DurableCutoverAdminControllerTest {

    private DurableCutoverManager manager;
    private ConfigCenter configCenter;
    private AdminAuditSink auditSink;
    private DurableCutoverPolicyHolder holder;
    private MockMvc mockMvc;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        manager = mock(DurableCutoverManager.class);
        configCenter = mock(ConfigCenter.class);
        auditSink = mock(AdminAuditSink.class);
        ObjectProvider<AdminAuditSink> auditProvider = mock(ObjectProvider.class);
        when(auditProvider.getIfAvailable()).thenReturn(auditSink);
        holder = new DurableCutoverPolicyHolder(new DurableCutoverPolicy(false, Set.of()));
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new DurableCutoverAdminController(manager, configCenter, holder, auditProvider))
                .setMessageConverters(new MappingJackson2HttpMessageConverter())
                .build();
    }

    @Test
    void get_returnsEffectiveSourceAndConfigured() throws Exception {
        when(manager.configured()).thenReturn(Optional.of(new DurableCutoverPolicy(false, Set.of("t1"))));
        holder.set(new DurableCutoverPolicy(false, Set.of("t1")));

        mockMvc.perform(get("/v1/admin/durable/cutover"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("fragment"))
                .andExpect(jsonPath("$.effective.tenantIds[0]").value("t1"));
    }

    @Test
    void get_withoutFragment_reportsFallback() throws Exception {
        when(manager.configured()).thenReturn(Optional.empty());

        mockMvc.perform(get("/v1/admin/durable/cutover"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("fallback"));
    }

    @Test
    void put_writesFragmentSwapsHolderAndAudits() throws Exception {
        mockMvc.perform(put("/v1/admin/durable/cutover")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"allTenants\":false,\"tenantIds\":[\"t2\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenantIds[0]").value("t2"));

        ArgumentCaptor<ConfigFragment> cap = ArgumentCaptor.forClass(ConfigFragment.class);
        verify(configCenter).registerFragment(cap.capture());
        assertThat(cap.getValue().id()).isEqualTo(DurableCutoverManager.FRAGMENT_ID);
        assertThat(holder.get().matches("t2")).isTrue();

        ArgumentCaptor<AdminAuditEvent> audit = ArgumentCaptor.forClass(AdminAuditEvent.class);
        verify(auditSink).emit(audit.capture());
        assertThat(audit.getValue().action()).isEqualTo(DurableCutoverAdminController.AUDIT_CUTOVER_CHANGE);
    }

    @Test
    void put_invalidTenantId_rejected400NoWrite() throws Exception {
        mockMvc.perform(put("/v1/admin/durable/cutover")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"allTenants\":false,\"tenantIds\":[\"  \"]}"))
                .andExpect(status().isBadRequest());

        verify(configCenter, never()).registerFragment(any());
        verify(auditSink, never()).emit(any());
    }
}
