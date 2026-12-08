package io.yunxi.runtime;

import io.yunxi.config.InMemoryConfigCenter;
import io.yunxi.config.TenantAgentAllocation;
import io.yunxi.definition.AgentSpec;
import io.yunxi.definition.AgentSpec.Identity;
import io.yunxi.definition.AgentSpec.PermissionConfig;
import io.yunxi.definition.RuntimeAgentDefinition;
import io.yunxi.definition.Tenant;
import io.yunxi.definition.TenantStatus;
import io.yunxi.runtime.tenant.TenantLifecycleService;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 租户准入 Guard 契约：授权是单一纯函数，前置入口与执行期中间件共用同一判定；
 * 不抛异常（由调用点按协议语义决定 HTTP 状态），tenant 为 null 时 fail-open。
 */
class TenantAccessGuardTest {

    @Test
    void nullTenantFailOpen() {
        InMemoryConfigCenter config = new InMemoryConfigCenter();
        TenantAccessGuard guard = new TenantAccessGuard(
                new TenantLifecycleService(config), new TenantAgentAllocationService(config), config);
        assertEquals(TenantAccessGuard.Decision.ALLOW, guard.authorize(null, null, "a1").decision());
    }

    @Test
    void suspendedTenantDeniedBeforeAgentCheck() {
        InMemoryConfigCenter config = new InMemoryConfigCenter();
        config.registerTenant(Tenant.active("t1", "t1").withStatus(TenantStatus.SUSPENDED));
        TenantAccessGuard guard = new TenantAccessGuard(
                new TenantLifecycleService(config), new TenantAgentAllocationService(config), config);

        assertEquals(TenantAccessGuard.Decision.DENY_TENANT, guard.authorize("t1", null, "a1").decision());
    }

    @Test
    void stoppedApplicationDenied() {
        InMemoryConfigCenter config = new InMemoryConfigCenter();
        config.registerApplication(io.yunxi.definition.RegisteredApplication.active("app1", "t1", "App")
                .withStatus(io.yunxi.definition.ApplicationStatus.SUSPENDED));
        TenantAccessGuard guard = new TenantAccessGuard(
                new TenantLifecycleService(config), new TenantAgentAllocationService(config), config);

        assertEquals(TenantAccessGuard.Decision.DENY_APP, guard.authorize("t1", "app1", "a1").decision());
    }

    @Test
    void agentNotAllocatedDenied() {
        InMemoryConfigCenter config = new InMemoryConfigCenter();
        config.registerAgentSpec(spec("a1"));
        config.registerTenantAllocation(new TenantAgentAllocation(Map.of(), Set.of("t1")));
        TenantAccessGuard guard = new TenantAccessGuard(
                new TenantLifecycleService(config), new TenantAgentAllocationService(config), config);

        TenantAccessGuard.Result result = guard.authorize("t1", null, "a2");
        assertEquals(TenantAccessGuard.Decision.DENY_NO_AGENT, result.decision());
        assertTrue(result.reason().contains("a2"));
    }

    @Test
    void allowedAgentPasses() {
        InMemoryConfigCenter config = new InMemoryConfigCenter();
        config.registerAgentSpec(spec("a1"));
        TenantAccessGuard guard = new TenantAccessGuard(
                new TenantLifecycleService(config), new TenantAgentAllocationService(config), config);

        assertEquals(TenantAccessGuard.Decision.ALLOW, guard.authorize("t1", null, "a1").decision());
    }

    private static AgentSpec spec(String agentId) {
        return new AgentSpec(
                new Identity(agentId, "test", "T"),
                null, null, null,
                new PermissionConfig(null, null, null, null),
                null, null, null, null, null);
    }
}
