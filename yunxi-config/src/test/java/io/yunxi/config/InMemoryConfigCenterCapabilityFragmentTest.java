package io.yunxi.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.yunxi.definition.AgentSpec;
import io.yunxi.definition.CapabilityFragment;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 能力片段在配置中心的租户隔离与不可变版本契约。 */
class InMemoryConfigCenterCapabilityFragmentTest {

    @Test
    void sameTenantSameVersionSameContentIsIdempotent() {
        ConfigCenter center = new InMemoryConfigCenter();
        CapabilityFragment fragment = CapabilityFragment.permission("t1", "read-only", 1,
                new AgentSpec.PermissionConfig(null, null, List.of("read_file"), List.of()));

        center.registerCapabilityFragment(fragment);
        center.registerCapabilityFragment(fragment);

        assertEquals(1, center.listCapabilityFragments("t1").size());
        assertEquals(fragment, center.findCapabilityFragment("t1", "read-only", 1).orElseThrow());
    }

    @Test
    void sameTenantSameVersionDifferentContentIsRejected() {
        ConfigCenter center = new InMemoryConfigCenter();
        center.registerCapabilityFragment(CapabilityFragment.permission("t1", "read-only", 1,
                new AgentSpec.PermissionConfig(null, null, List.of("read_file"), List.of())));

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> center.registerCapabilityFragment(CapabilityFragment.permission("t1", "read-only", 1,
                        new AgentSpec.PermissionConfig(null, null, List.of("execute"), List.of()))));

        assertTrue(error.getMessage().contains("capability_fragment"), error.getMessage());
        assertEquals(List.of("read_file"),
                center.findCapabilityFragment("t1", "read-only", 1).orElseThrow()
                        .permission().allowedTools());
    }

    @Test
    void fragmentsAreScopedByTenant() {
        ConfigCenter center = new InMemoryConfigCenter();
        center.registerCapabilityFragment(CapabilityFragment.permission("t1", "read-only", 1,
                new AgentSpec.PermissionConfig(null, null, List.of("read_file"), List.of())));
        center.registerCapabilityFragment(CapabilityFragment.permission("t2", "read-only", 1,
                new AgentSpec.PermissionConfig(null, null, List.of("write_file"), List.of())));

        assertEquals(1, center.listCapabilityFragments("t1").size());
        assertEquals(List.of("read_file"), center.findCapabilityFragment("t1", "read-only", 1)
                .orElseThrow().permission().allowedTools());
        assertTrue(center.findCapabilityFragment("t1", "read-only", 2).isEmpty());
    }
}
