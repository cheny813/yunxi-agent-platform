package io.yunxi.app.admin;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.yunxi.app.identity.IdentityCatalogStore;
import io.yunxi.definition.CallIdentityObservation;
import io.yunxi.definition.OrgDirectory;
import io.yunxi.observability.AdminAuditSink;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 身份候选与机构目录管理端契约：候选按租户过滤并叠加权威/自报展示名，目录 CRUD 带管理审计。
 */
class IdentityCatalogAdminControllerTest {

    private IdentityCatalogStore store;
    private AdminAuditSink auditSink;
    private MockMvc mockMvc;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        store = mock(IdentityCatalogStore.class);
        auditSink = mock(AdminAuditSink.class);
        ObjectProvider<AdminAuditSink> auditProvider = mock(ObjectProvider.class);
        when(auditProvider.getIfAvailable()).thenReturn(auditSink);
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new IdentityCatalogAdminController(store, auditProvider))
                .setMessageConverters(new MappingJackson2HttpMessageConverter())
                .build();
    }

    @Test
    void candidatesOverlayDirectoryAndReportedNames() throws Exception {
        when(store.listOrgCandidates("t1", null, null)).thenReturn(List.of("orgA", "orgB", "orgC"));
        when(store.listUserCandidates("t1", null, null, null)).thenReturn(List.of("u1", "u2"));
        when(store.listOrgs("t1")).thenReturn(List.of(
                new OrgDirectory("t1", "orgA", "", "养老机构", "康养总院（权威）", "t")));
        when(store.listObservations("t1")).thenReturn(List.of(
                new CallIdentityObservation("t1", "app1", "orgB", "", "u1",
                        "自报机构名", "张三", "t", "t")));

        mockMvc.perform(get("/v1/admin/identities/t1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orgs.length()").value(3))
                .andExpect(jsonPath("$.orgs[0].id").value("orgA"))
                .andExpect(jsonPath("$.orgs[0].displayName").value("康养总院（权威）"))
                .andExpect(jsonPath("$.orgs[0].source").value("DIRECTORY"))
                .andExpect(jsonPath("$.orgs[1].displayName").value("自报机构名"))
                .andExpect(jsonPath("$.orgs[1].source").value("REPORTED"))
                .andExpect(jsonPath("$.orgs[2].displayName").value("orgC"))
                .andExpect(jsonPath("$.orgs[2].source").value("RAW"))
                .andExpect(jsonPath("$.users[0].displayName").value("张三"))
                .andExpect(jsonPath("$.users[0].source").value("REPORTED"))
                .andExpect(jsonPath("$.users[1].displayName").value("u2"));
    }

    @Test
    void candidatesForwardFilters() throws Exception {
        when(store.listOrgCandidates("t1", "app1", "康养")).thenReturn(List.of("orgA"));
        when(store.listUserCandidates("t1", "app1", "orgA", "康养")).thenReturn(List.of("u1"));

        mockMvc.perform(get("/v1/admin/identities/t1")
                        .param("appId", "app1").param("orgId", "orgA").param("q", "康养"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orgs[0].id").value("orgA"))
                .andExpect(jsonPath("$.users[0].id").value("u1"));
        verify(store).listOrgCandidates("t1", "app1", "康养");
        verify(store).listUserCandidates("t1", "app1", "orgA", "康养");
    }

    @Test
    void directoryListAndGet() throws Exception {
        OrgDirectory org = new OrgDirectory("t1", "orgA", "", "养老机构", "康养总院", "t");
        when(store.listOrgs("t1")).thenReturn(List.of(org));
        when(store.getOrg("t1", "orgA")).thenReturn(java.util.Optional.of(org));

        mockMvc.perform(get("/v1/admin/orgs/t1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].orgId").value("orgA"));
        mockMvc.perform(get("/v1/admin/orgs/t1/orgA"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.displayName").value("康养总院"));
        mockMvc.perform(get("/v1/admin/orgs/t1/missing"))
                .andExpect(status().isNotFound());
    }

    @Test
    void putOrgWritesAndEmitsAudit() throws Exception {
        mockMvc.perform(put("/v1/admin/orgs/t1")
                        .contentType("application/json")
                        .content("{\"orgId\":\"orgA\",\"parentOrgId\":\"\",\"nature\":\"养老机构\",\"displayName\":\"康养总院\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orgId").value("orgA"));

        verify(store).writeOrg(any(OrgDirectory.class));
        verify(auditSink).emit(any());
    }

    @Test
    void putOrgRejectsCycle() throws Exception {
        doThrow(new IllegalArgumentException("机构父链成环"))
                .when(store).writeOrg(any(OrgDirectory.class));
        mockMvc.perform(put("/v1/admin/orgs/t1")
                        .contentType("application/json")
                        .content("{\"orgId\":\"orgA\",\"parentOrgId\":\"orgC\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void deleteOrgEmitsAudit() throws Exception {
        mockMvc.perform(delete("/v1/admin/orgs/t1/orgA"))
                .andExpect(status().isOk());
        verify(store).deleteOrg("t1", "orgA");
        verify(auditSink).emit(any());
    }
}
