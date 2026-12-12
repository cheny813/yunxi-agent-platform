package io.yunxi.runtime;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.yunxi.config.InMemoryConfigCenter;
import io.yunxi.config.TenantAgentAllocation;
import io.yunxi.definition.AgentSpec;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class TenantAgentAllocationServiceTest {

    private static AgentSpec spec(String id) {
        return new AgentSpec(new AgentSpec.Identity(id, id, id), null, null, null, null, null, null, null);
    }

    private static InMemoryConfigCenter centerWith(List<AgentSpec> specs) {
        InMemoryConfigCenter c = new InMemoryConfigCenter();
        specs.forEach(c::registerAgentSpec);
        return c;
    }

    @Test
    void resolveAllowed_returnsExplicitEntry_andAssertEnforces() {
        InMemoryConfigCenter c = centerWith(List.of(spec("a1"), spec("a2"), spec("a3")));
        c.registerTenantAllocation(new TenantAgentAllocation(Map.of("t1", Set.of("a1")), Set.of()));
        TenantAgentAllocationService svc = new TenantAgentAllocationService(c);

        assertEquals(Set.of("a1"), svc.resolveAllowed("t1"));
        assertDoesNotThrow(() -> svc.assertAllowed("t1", "a1"));
        assertThrows(NoSuchAgentException.class, () -> svc.assertAllowed("t1", "a2"));
    }

    @Test
    void resolveAllowed_explicitEmptySet_allowsNone() {
        InMemoryConfigCenter c = centerWith(List.of(spec("a1")));
        c.registerTenantAllocation(new TenantAgentAllocation(Map.of("t1", Set.of()), Set.of()));
        TenantAgentAllocationService svc = new TenantAgentAllocationService(c);

        assertTrue(svc.resolveAllowed("t1").isEmpty());
        assertThrows(NoSuchAgentException.class, () -> svc.assertAllowed("t1", "a1"));
    }

    @Test
    void resolveAllowed_failOpenAll_whenNoAllocation() {
        InMemoryConfigCenter c = centerWith(List.of(spec("a1"), spec("a2")));
        c.registerTenantAllocation(new TenantAgentAllocation(Map.of(), Set.of()));
        TenantAgentAllocationService svc = new TenantAgentAllocationService(c);

        assertEquals(Set.of("a1", "a2"), svc.resolveAllowed("t1"));
        assertDoesNotThrow(() -> svc.assertAllowed("t1", "a2"));
    }

    @Test
    void resolveAllowed_fallsBackToDefault() {
        InMemoryConfigCenter c = centerWith(List.of(spec("a1"), spec("a9")));
        c.registerTenantAllocation(new TenantAgentAllocation(Map.of(), Set.of("a9")));
        TenantAgentAllocationService svc = new TenantAgentAllocationService(c);

        assertEquals(Set.of("a9"), svc.resolveAllowed("t1"));
        assertDoesNotThrow(() -> svc.assertAllowed("t1", "a9"));
        assertThrows(NoSuchAgentException.class, () -> svc.assertAllowed("t1", "a1"));
    }

    @Test
    void resolveAllowed_nullTenant_fallsToDefaultOrFailOpen() {
        // null 租户：无显式条目 → 回落全局默认 a9
        InMemoryConfigCenter c = centerWith(List.of(spec("a1"), spec("a9")));
        c.registerTenantAllocation(new TenantAgentAllocation(Map.of("t1", Set.of("a1")), Set.of("a9")));
        TenantAgentAllocationService svc = new TenantAgentAllocationService(c);
        assertEquals(Set.of("a9"), svc.resolveAllowed(null));

        // null 租户 + 无默认 → fail-open 全量
        InMemoryConfigCenter c2 = centerWith(List.of(spec("a1")));
        c2.registerTenantAllocation(new TenantAgentAllocation(Map.of(), Set.of()));
        TenantAgentAllocationService svc2 = new TenantAgentAllocationService(c2);
        assertEquals(Set.of("a1"), svc2.resolveAllowed(null));
    }

    @Test
    void resolveAllowed_failOpenAll_includesPublishedRuntimeDefinitions() {
        InMemoryConfigCenter c = centerWith(List.of(spec("a1")));
        String runtimeId = io.yunxi.definition.RuntimeAgentDefinition.runtimeAgentId("default", "online");
        AgentSpec runtimeSpec = spec(runtimeId);
        // DRAFT 不进分配解析
        c.registerRuntimeAgent(new io.yunxi.definition.RuntimeAgentDefinition(
                runtimeId, runtimeSpec, io.yunxi.definition.RuntimeAgentDefinition.Status.DRAFT,
                io.yunxi.definition.RuntimeAgentDefinition.Source.ONLINE_CREATED,
                "admin-1", "default", 0, "2026-12-03T00:00:00Z", "2026-12-03T00:00:00Z", null));
        TenantAgentAllocationService svc = new TenantAgentAllocationService(c);
        assertEquals(Set.of("a1"), svc.resolveAllowed("t1"), "草稿不得进入分配解析");

        // PUBLISHED 进入 fail-open 全量：未定义分配的租户可取用在线 Agent
        c.registerRuntimeAgent(new io.yunxi.definition.RuntimeAgentDefinition(
                runtimeId, runtimeSpec, io.yunxi.definition.RuntimeAgentDefinition.Status.PUBLISHED,
                io.yunxi.definition.RuntimeAgentDefinition.Source.ONLINE_CREATED,
                "admin-1", "default", 1, "2026-12-03T00:00:00Z", "2026-12-03T00:00:00Z", null));
        Set<String> allowed = svc.resolveAllowed("t1");
        assertTrue(allowed.contains("a1"));
        assertTrue(allowed.contains(runtimeId), "已发布的在线定义须进入 fail-open 全量分配");
        assertDoesNotThrow(() -> svc.assertAllowed("t1", runtimeId));
    }
}
