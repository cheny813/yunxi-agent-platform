package io.yunxi.app.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.yunxi.app.AdminIdentityResolver;
import io.yunxi.config.ConfigCenter;
import io.yunxi.config.identity.IdentitySource;
import io.yunxi.definition.IdentityLink;
import io.yunxi.definition.IdentityLinkStatus;
import io.yunxi.observability.AuditSink;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 批量导入端点契约：按来源名导入全部绑定并返回分类计数；未知来源拒绝（400）；
 * 绑定写入经与单条绑定一致的共用服务（换绑审计 + 最新胜出）。
 */
class IdentityLinkImportEndpointTest {

    private ConfigCenter configCenter;
    private IdentitySource staticSource;
    private io.yunxi.observability.AdminAuditSink adminAuditSink;
    private MockMvc mockMvc;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        configCenter = mock(ConfigCenter.class);
        staticSource = mock(IdentitySource.class);
        when(staticSource.name()).thenReturn("static");
        ObjectProvider<AuditSink> auditSinkProvider = mock(ObjectProvider.class);
        when(auditSinkProvider.getIfAvailable()).thenReturn(null);
        adminAuditSink = mock(io.yunxi.observability.AdminAuditSink.class);
        ObjectProvider<io.yunxi.observability.AdminAuditSink> adminAuditProvider =
                mock(ObjectProvider.class);
        when(adminAuditProvider.getIfAvailable()).thenReturn(adminAuditSink);

        IdentityLinkBindingService service = new IdentityLinkBindingService(configCenter, auditSinkProvider);
        AdminIdentityResolver identityResolver = mock(AdminIdentityResolver.class);
        when(identityResolver.current()).thenReturn(
                io.yunxi.definition.AdminCredential.fullAccess("import-admin", ""));
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new IdentityLinkAdminController(configCenter, auditSinkProvider,
                                List.of(staticSource), service, adminAuditProvider, identityResolver))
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

    @Test
    void uploadsCsvFileAndReportsOutcomeCounts() throws Exception {
        when(configCenter.getIdentityLink(any(), any(), any())).thenReturn(Optional.empty());
        MockMultipartFile file = new MockMultipartFile(
                "file", "links.csv", "text/csv",
                """
                        tenantId,channel,externalUserKey,canonicalUserId,status
                        t1,dingtalk,u1,user-001,ACTIVE
                        t1,dingtalk,u2,user-002,ACTIVE
                        t1,wecom,u3,user-003
                        """.getBytes(StandardCharsets.UTF_8));

        mockMvc.perform(multipart("/v1/admin/identity-links/upload").file(file))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(3))
                .andExpect(jsonPath("$.created").value(3))
                .andExpect(jsonPath("$.rebound").value(0))
                .andExpect(jsonPath("$.unchanged").value(0));

        ArgumentCaptor<IdentityLink> captor = ArgumentCaptor.forClass(IdentityLink.class);
        verify(configCenter, times(3)).registerIdentityLink(captor.capture());
        assertEquals("user-003", captor.getAllValues().get(2).canonicalUserId());
    }

    @Test
    void uploadCountsReboundAndUnchangedSeparately() throws Exception {
        when(configCenter.getIdentityLink("t1", "dingtalk", "u1"))
                .thenReturn(Optional.of(link("dingtalk", "u1", "user-old")));
        when(configCenter.getIdentityLink("t1", "dingtalk", "u2"))
                .thenReturn(Optional.of(link("dingtalk", "u2", "user-002")));
        MockMultipartFile file = new MockMultipartFile(
                "file", "links.csv", "text/csv",
                ("t1,dingtalk,u1,user-new\n"
                        + "t1,dingtalk,u2,user-002\n").getBytes(StandardCharsets.UTF_8));

        mockMvc.perform(multipart("/v1/admin/identity-links/upload").file(file))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.created").value(0))
                .andExpect(jsonPath("$.rebound").value(1))
                .andExpect(jsonPath("$.unchanged").value(1));
    }

    @Test
    void uploadRejectsInvalidCsvRow() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file", "links.csv", "text/csv",
                "t1,dingtalk,u1\n".getBytes(StandardCharsets.UTF_8));

        mockMvc.perform(multipart("/v1/admin/identity-links/upload").file(file))
                .andExpect(status().isBadRequest());
    }

    @Test
    void uploadRejectsBlankFile() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file", "links.csv", "text/csv", new byte[0]);

        mockMvc.perform(multipart("/v1/admin/identity-links/upload").file(file))
                .andExpect(status().isBadRequest());
    }

    @Test
    void uploadRejectsMissingFilePart() throws Exception {
        mockMvc.perform(multipart("/v1/admin/identity-links/upload"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void uploadToleratesUtf8Bom() throws Exception {
        when(configCenter.getIdentityLink(any(), any(), any())).thenReturn(Optional.empty());
        MockMultipartFile file = new MockMultipartFile(
                "file", "links.csv", "text/csv",
                ("\uFEFFtenantId,channel,externalUserKey,canonicalUserId,status\r\n"
                        + "t1,wecom,u1,user-001\r\n").getBytes(StandardCharsets.UTF_8));

        mockMvc.perform(multipart("/v1/admin/identity-links/upload").file(file))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.created").value(1));
    }

    @Test
    void uploadEmitsAdminAuditEvent() throws Exception {
        when(configCenter.getIdentityLink(any(), any(), any())).thenReturn(Optional.empty());
        MockMultipartFile file = new MockMultipartFile(
                "file", "links.csv", "text/csv",
                "t1,wecom,u1,user-001\nt1,wecom,u2,user-002\n".getBytes(StandardCharsets.UTF_8));

        mockMvc.perform(multipart("/v1/admin/identity-links/upload").file(file))
                .andExpect(status().isOk());

        ArgumentCaptor<io.yunxi.observability.AdminAuditEvent> captor =
                ArgumentCaptor.forClass(io.yunxi.observability.AdminAuditEvent.class);
        verify(adminAuditSink).emit(captor.capture());
        io.yunxi.observability.AdminAuditEvent event = captor.getValue();
        assertEquals("identity_link.import", event.action());
        assertEquals("import-admin", event.operator());
        assertEquals("", event.tenantId());
        assertEquals("upload", event.target());
        assertEquals("SUCCESS", event.outcome());
        assertEquals(2, event.payload().get("total"));
        assertEquals(2, event.payload().get("created"));
    }

    @Test
    void importEmitsAdminAuditEventWithSourceName() throws Exception {
        when(configCenter.getIdentityLink(any(), any(), any())).thenReturn(Optional.empty());
        when(staticSource.fetch()).thenReturn(List.of(link("dingtalk", "u1", "user-001")));

        mockMvc.perform(post("/v1/admin/identity-links/import").param("source", "static"))
                .andExpect(status().isOk());

        ArgumentCaptor<io.yunxi.observability.AdminAuditEvent> captor =
                ArgumentCaptor.forClass(io.yunxi.observability.AdminAuditEvent.class);
        verify(adminAuditSink).emit(captor.capture());
        io.yunxi.observability.AdminAuditEvent event = captor.getValue();
        assertEquals("identity_link.import", event.action());
        assertEquals("import-admin", event.operator());
        assertEquals("", event.tenantId());
        assertEquals("static", event.target());
        assertEquals(1, event.payload().get("total"));
    }

    @Test
    void importSucceedsWhenAdminAuditSinkAbsent() throws Exception {
        // 无 AdminAuditSink 装配时导入照常工作（审计是可缺失旁路，不阻断主链路）。
        ObjectProvider<io.yunxi.observability.AdminAuditSink> absentProvider =
                mock(ObjectProvider.class);
        when(absentProvider.getIfAvailable()).thenReturn(null);
        ObjectProvider<AuditSink> auditSinkProvider = mock(ObjectProvider.class);
        when(auditSinkProvider.getIfAvailable()).thenReturn(null);
        IdentityLinkBindingService service = new IdentityLinkBindingService(configCenter, auditSinkProvider);
        AdminIdentityResolver identityResolver = mock(AdminIdentityResolver.class);
        when(identityResolver.current()).thenReturn(
                io.yunxi.definition.AdminCredential.fullAccess("import-admin", ""));
        MockMvc bare = MockMvcBuilders.standaloneSetup(
                        new IdentityLinkAdminController(configCenter, auditSinkProvider,
                                List.of(staticSource), service, absentProvider, identityResolver))
                .setMessageConverters(new MappingJackson2HttpMessageConverter())
                .build();
        when(configCenter.getIdentityLink(any(), any(), any())).thenReturn(Optional.empty());
        when(staticSource.fetch()).thenReturn(List.of(link("dingtalk", "u1", "user-001")));

        bare.perform(post("/v1/admin/identity-links/import").param("source", "static"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1));
    }

    @Test
    void importAuditUsesScopedOperatorTenant() throws Exception {
        MockMvc scoped = scopedMockMvc("scoped-admin");
        when(configCenter.getIdentityLink(any(), any(), any())).thenReturn(Optional.empty());
        when(staticSource.fetch()).thenReturn(List.of(link("dingtalk", "u1", "user-001")));

        scoped.perform(post("/v1/admin/identity-links/import").param("source", "static"))
                .andExpect(status().isOk());

        ArgumentCaptor<io.yunxi.observability.AdminAuditEvent> captor =
                ArgumentCaptor.forClass(io.yunxi.observability.AdminAuditEvent.class);
        verify(adminAuditSink).emit(captor.capture());
        assertEquals("scoped-admin", captor.getValue().operator());
        assertEquals("t1", captor.getValue().tenantId());
    }

    @Test
    void importRejectsScopedAdminForForeignTenant() throws Exception {
        MockMvc scoped = scopedMockMvc("scoped-admin");
        IdentityLink foreign = new IdentityLink("t2", "dingtalk", "u9", "user-009",
                IdentityLinkStatus.ACTIVE, "2026-12-01T00:00:00Z", 1);
        when(staticSource.fetch()).thenReturn(List.of(foreign));

        assertThrows(Exception.class,
                () -> scoped.perform(post("/v1/admin/identity-links/import").param("source", "static")));

        org.mockito.Mockito.verifyNoInteractions(adminAuditSink);
        org.mockito.Mockito.verify(configCenter, never()).registerIdentityLink(any());
    }

    private MockMvc scopedMockMvc(String username) {
        ObjectProvider<AuditSink> auditSinkProvider = mock(ObjectProvider.class);
        when(auditSinkProvider.getIfAvailable()).thenReturn(null);
        IdentityLinkBindingService service = new IdentityLinkBindingService(configCenter, auditSinkProvider);
        AdminIdentityResolver scopedResolver = mock(AdminIdentityResolver.class);
        when(scopedResolver.current()).thenReturn(new io.yunxi.definition.AdminCredential(
                username, "", "now", io.yunxi.definition.AdminAccountStatus.ACTIVE,
                List.of("*"), io.yunxi.definition.AdminTenantScope.LIST, List.of("t1")));
        return MockMvcBuilders.standaloneSetup(
                        new IdentityLinkAdminController(configCenter, auditSinkProvider,
                                List.of(staticSource), service, adminAuditProvider(), scopedResolver))
                .setMessageConverters(new MappingJackson2HttpMessageConverter())
                .build();
    }

    @SuppressWarnings("unchecked")
    private ObjectProvider<io.yunxi.observability.AdminAuditSink> adminAuditProvider() {
        ObjectProvider<io.yunxi.observability.AdminAuditSink> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(adminAuditSink);
        return provider;
    }
}
