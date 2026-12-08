package io.yunxi.runtime;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.yunxi.config.InMemoryConfigCenter;
import io.yunxi.config.TenantAgentAllocation;
import io.yunxi.definition.AgentSpec;
import io.yunxi.definition.ApplicationStatus;
import io.yunxi.definition.RegisteredApplication;
import io.yunxi.definition.Tenant;
import io.yunxi.definition.TenantStatus;
import io.yunxi.runtime.tenant.ApplicationNotServiceableException;
import io.yunxi.runtime.tenant.TenantLifecycleService;
import io.yunxi.runtime.tenant.TenantNotServiceableException;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** 入站闸门契约：协议入口在建立响应流之前调用 require，失败抛异常由全局 handler 映射 HTTP 状态。 */
class IngressGateTest {

    private InMemoryConfigCenter config() {
        InMemoryConfigCenter config = new InMemoryConfigCenter();
        config.registerTenant(Tenant.active("t1", "t1"));
        config.registerAgentSpec(spec("a1"));
        return config;
    }

    private IngressGate gate(InMemoryConfigCenter config) {
        return new IngressGate(new TenantAccessGuard(
                new TenantLifecycleService(config), new TenantAgentAllocationService(config), config));
    }

    @Test
    void allowedAgentPasses() {
        assertDoesNotThrow(() -> gate(config()).require("t1", null, "a1"));
    }

    @Test
    void suspendedTenantThrowsTenantNotServiceable() {
        InMemoryConfigCenter config = config();
        config.registerTenant(Tenant.active("t1", "t1").withStatus(TenantStatus.SUSPENDED));
        assertThrows(TenantNotServiceableException.class, () -> gate(config).require("t1", null, "a1"));
    }

    @Test
    void stoppedApplicationThrowsApplicationNotServiceable() {
        InMemoryConfigCenter config = config();
        config.registerApplication(RegisteredApplication.active("app1", "t1", "App")
                .withStatus(ApplicationStatus.SUSPENDED));
        assertThrows(ApplicationNotServiceableException.class,
                () -> gate(config).require("t1", "app1", "a1"));
    }

    @Test
    void unallocatedAgentThrowsNoSuchAgent() {
        InMemoryConfigCenter config = config();
        config.registerTenantAllocation(new TenantAgentAllocation(Map.of("t1", Set.of("a9")), Set.of()));
        assertThrows(NoSuchAgentException.class, () -> gate(config).require("t1", null, "a1"));
    }

    private static AgentSpec spec(String agentId) {
        return new AgentSpec(
                new AgentSpec.Identity(agentId, "test", "T"),
                null, null, null,
                new AgentSpec.PermissionConfig(null, null, null, null),
                null, null, null, null, null);
    }
}
