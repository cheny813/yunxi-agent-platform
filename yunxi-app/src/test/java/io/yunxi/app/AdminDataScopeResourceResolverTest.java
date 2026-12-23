package io.yunxi.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import io.yunxi.config.InMemoryConfigCenter;
import io.yunxi.definition.RegisteredApplication;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** 间接资源 ID 到租户的单一解析：appId 查注册表，agentId 按命名约定解析。 */
class AdminDataScopeResourceResolverTest {

    private record CredentialCreateRequest(String appId, String keyId) {
    }

    private record MultiSourceRequest(String appId, String agentId) {
    }

    @SuppressWarnings("unused")
    private static class AgentRequest {
        public String getAgentId() {
            return "custom.t2.recipe-helper";
        }
    }

    private AdminDataScopeResourceResolver resolver;

    @BeforeEach
    void setUp() {
        InMemoryConfigCenter configCenter = new InMemoryConfigCenter();
        configCenter.registerApplication(RegisteredApplication.active(
                "app-1", "t1", "应用一", false));
        resolver = new AdminDataScopeResourceResolver(configCenter);
    }

    @Test
    void resolvesAppIdFromRegistry() {
        assertEquals("t1", resolver.resolve("appId", "app-1"));
        assertNull(resolver.resolve("appId", "missing-app"));
    }

    @Test
    void resolvesAgentIdFromNamingConvention() {
        assertEquals("t2", resolver.resolve("agentId", "custom.t2.recipe-helper"));
        assertNull(resolver.resolve("agentId", "not-a-custom-agent"));
    }

    @Test
    void resolvesResourceIdsFromRequestBody() {
        assertEquals(List.of("t1"),
                resolver.resolveAllFromBean(new CredentialCreateRequest("app-1", "key-1")));
        assertEquals(List.of("t2"), resolver.resolveAllFromBean(new AgentRequest()));
        assertEquals(List.of(), resolver.resolveAllFromBean(new Object()));
        assertEquals(List.of(), resolver.resolveAllFromBean(null));
    }

    @Test
    void resolvesEveryTenantSourceInOneRequestBody() {
        assertEquals(List.of("t1", "t2"),
                resolver.resolveAllFromBean(new MultiSourceRequest("app-1", "custom.t2.recipe-helper")));
    }

    @Test
    void ignoresUnrelatedParameters() {
        assertNull(resolver.resolve("tenantId", "t1"));
        assertNull(resolver.resolve("keyId", "key-1"));
    }
}
