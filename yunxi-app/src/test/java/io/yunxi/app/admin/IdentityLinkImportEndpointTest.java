package io.yunxi.app.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.yunxi.config.ConfigCenter;
import io.yunxi.config.identity.IdentitySource;
import io.yunxi.definition.IdentityLink;
import io.yunxi.definition.IdentityLinkStatus;
import io.yunxi.observability.AuditSink;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 批量导入端点契约：按来源名导入全部绑定并返回分类计数；未知来源拒绝（400）；
 * 绑定写入经与单条绑定一致的共用服务（换绑审计 + 最新胜出）。
 */
class IdentityLinkImportEndpointTest {

    private ConfigCenter configCenter;
    private IdentitySource staticSource;
    private MockMvc mockMvc;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        configCenter = mock(ConfigCenter.class);
        staticSource = mock(IdentitySource.class);
        when(staticSource.name()).thenReturn("static");
        ObjectProvider<AuditSink> auditSinkProvider = mock(ObjectProvider.class);
        when(auditSinkProvider.getIfAvailable()).thenReturn(null);

        IdentityLinkBindingService service = new IdentityLinkBindingService(configCenter, auditSinkProvider);
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new IdentityLinkAdminController(configCenter, auditSinkProvider, List.of(staticSource), service))
                .setMessageConverters(new MappingJackson2HttpMessageConverter())
                .build();
    }

    private static IdentityLink link(String channel, String externalKey, String canonicalUserId) {
        return new IdentityLink("t1", channel, externalKey, canonicalUserId,
                IdentityLinkStatus.ACTIVE, "2026-12-01T00:00:00Z", 1);
    }

    @Test
    void importsAllLinksAndReportsOutcomeCounts() throws Exception {
        when(configCenter.getIdentityLink(any(), any(), any())).thenReturn(Optional.empty());
        when(staticSource.fetch()).thenReturn(List.of(
                link("dingtalk", "u1", "user-001"),
                link("dingtalk", "u2", "user-002"),
                link("wecom", "u3", "user-003")));

        mockMvc.perform(post("/v1/admin/identity-links/import").param("source", "static"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("static"))
                .andExpect(jsonPath("$.total").value(3))
                .andExpect(jsonPath("$.created").value(3))
                .andExpect(jsonPath("$.rebound").value(0))
                .andExpect(jsonPath("$.unchanged").value(0));

        ArgumentCaptor<IdentityLink> captor = ArgumentCaptor.forClass(IdentityLink.class);
        verify(configCenter, org.mockito.Mockito.times(3)).registerIdentityLink(captor.capture());
        assertEquals("user-003", captor.getAllValues().get(2).canonicalUserId());
    }

    @Test
    void countsReboundAndUnchangedSeparately() throws Exception {
        when(configCenter.getIdentityLink("t1", "dingtalk", "u1"))
                .thenReturn(Optional.of(link("dingtalk", "u1", "user-old")));
        when(configCenter.getIdentityLink("t1", "dingtalk", "u2"))
                .thenReturn(Optional.of(link("dingtalk", "u2", "user-002")));
        when(staticSource.fetch()).thenReturn(List.of(
                link("dingtalk", "u1", "user-new"),
                link("dingtalk", "u2", "user-002")));

        mockMvc.perform(post("/v1/admin/identity-links/import").param("source", "static"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.created").value(0))
                .andExpect(jsonPath("$.rebound").value(1))
                .andExpect(jsonPath("$.unchanged").value(1));
    }

    @Test
    void unknownSourceIsRejected() throws Exception {
        mockMvc.perform(post("/v1/admin/identity-links/import").param("source", "nope"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void missingSourceParamIsRejected() throws Exception {
        mockMvc.perform(post("/v1/admin/identity-links/import"))
                .andExpect(status().isBadRequest());
    }
}
