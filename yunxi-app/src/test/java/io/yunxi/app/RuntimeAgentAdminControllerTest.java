package io.yunxi.app;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.yunxi.app.AgentProvisioner;
import io.yunxi.app.admin.RuntimeAgentAdminController;
import io.yunxi.definition.AgentSpec;
import io.yunxi.definition.CapabilityFragmentRef;
import io.yunxi.definition.RuntimeAgentDefinition;
import io.yunxi.definition.RuntimeAgentVersion;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 在线 Agent 定义 YAML 只读端点契约测试。 */
class RuntimeAgentAdminControllerTest {

    private static final String AGENT_ID = "runtime.tenant-a.helper";

    private RuntimeAgentCatalogStub catalog;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        catalog = new RuntimeAgentCatalogStub();
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new RuntimeAgentAdminController(catalog.catalog, mock(AgentProvisioner.class)))
                .build();
    }

    @Test
    void deriveBindsCapabilityFragmentRefsFromHttpBody() throws Exception {
        when(catalog.catalog.derive(any())).thenReturn(definition("draft", 0));

        mockMvc.perform(post("/v1/admin/runtime-agents/derive")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"templateAgentId":"template-1","tenantId":"tenant-a",
                                 "localName":"helper","createdBy":"admin",
                                 "skills":["s1"],
                                 "fragmentRefs":[{"fragmentId":"read-only","version":2}]}
                                """))
                .andExpect(status().isOk());

        ArgumentCaptor<io.yunxi.runtime.RuntimeAgentCatalog.DeriveRequest> captured =
                ArgumentCaptor.forClass(io.yunxi.runtime.RuntimeAgentCatalog.DeriveRequest.class);
        verify(catalog.catalog).derive(captured.capture());
        assertEquals(List.of(new CapabilityFragmentRef("read-only", 2)),
                captured.getValue().fragmentRefs());
        assertEquals(List.of("s1"), captured.getValue().skills());
    }

    @Test
    void definitionYaml_returnsCurrentSpec() throws Exception {
        catalog.heads = List.of(definition("current description", 2));

        mockMvc.perform(get("/v1/admin/runtime-agents/{agentId}/definition", AGENT_ID))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("application/x-yaml"))
                .andExpect(content().string(containsString("agentId: \"runtime.tenant-a.helper\"")))
                .andExpect(content().string(containsString("description: \"current description\"")));
    }

    @Test
    void definitionYaml_returnsRequestedVersion() throws Exception {
        catalog.heads = List.of(definition("current description", 2));
        catalog.versions = List.of(version(1, "old description"), version(2, "current description"));

        mockMvc.perform(get("/v1/admin/runtime-agents/{agentId}/definition", AGENT_ID)
                        .param("version", "1"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("description: \"old description\"")));
    }

    @Test
    void definitionYaml_unknownAgentReturnsNotFound() throws Exception {
        catalog.heads = List.of();

        mockMvc.perform(get("/v1/admin/runtime-agents/{agentId}/definition", AGENT_ID))
                .andExpect(status().isNotFound());
    }

    @Test
    void definitionYaml_unknownVersionReturnsNotFound() throws Exception {
        catalog.heads = List.of(definition("current description", 2));
        catalog.versions = List.of(version(1, "old description"));

        mockMvc.perform(get("/v1/admin/runtime-agents/{agentId}/definition", AGENT_ID)
                        .param("version", "9"))
                .andExpect(status().isNotFound());
    }

    @Test
    void definitionYaml_invalidVersionReturnsBadRequest() throws Exception {
        catalog.heads = List.of(definition("current description", 2));

        mockMvc.perform(get("/v1/admin/runtime-agents/{agentId}/definition", AGENT_ID)
                        .param("version", "0"))
                .andExpect(status().isBadRequest());
    }

    private static RuntimeAgentDefinition definition(String description, int version) {
        return new RuntimeAgentDefinition(AGENT_ID, spec(description),
                RuntimeAgentDefinition.Status.PUBLISHED, RuntimeAgentDefinition.Source.ONLINE_CREATED,
                "admin", "tenant-a", version, "2026-12-08T00:00:00Z", "2026-12-08T00:00:00Z", null);
    }

    private static RuntimeAgentVersion version(int version, String description) {
        return new RuntimeAgentVersion(AGENT_ID, version, spec(description),
                RuntimeAgentDefinition.Status.PUBLISHED, "admin", "2026-12-08T00:00:00Z", null, null);
    }

    private static AgentSpec spec(String description) {
        return new AgentSpec(
                new AgentSpec.Identity(AGENT_ID, "Helper", description),
                null, null, null, null, null, null, null);
    }

    /** 只桩掉只读查询，写方法保持默认空实现；测试若意外调用写方法会立即失败。 */
    private static final class RuntimeAgentCatalogStub {
        private final io.yunxi.runtime.RuntimeAgentCatalog catalog =
                mock(io.yunxi.runtime.RuntimeAgentCatalog.class);
        private List<RuntimeAgentDefinition> heads = List.of();
        private List<RuntimeAgentVersion> versions = List.of();

        private RuntimeAgentCatalogStub() {
            when(catalog.list()).thenAnswer(invocation -> heads);
            when(catalog.listVersions(AGENT_ID)).thenAnswer(invocation -> versions);
        }
    }
}
