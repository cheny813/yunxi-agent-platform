package io.yunxi.app.shard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.alibaba.nacos.api.naming.NamingService;
import com.alibaba.nacos.api.naming.pojo.Instance;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * {@link NacosBackedShardResolver}：
 * 断言一致性哈希环归属：本实例仅拥有落在自身 instanceKey 的 agent，non-owned 归属其他实例。
 */
class NacosBackedShardResolverTest {

    @Test
    void owns_onlyForLocalInstance() throws Exception {
        NamingService naming = mock(NamingService.class);
        Instance inst1 = mock(Instance.class);
        when(inst1.getInstanceId()).thenReturn("inst-1");
        when(inst1.isHealthy()).thenReturn(true);
        when(inst1.isEnabled()).thenReturn(true);
        when(inst1.getWeight()).thenReturn(1.0);
        Instance inst2 = mock(Instance.class);
        when(inst2.getInstanceId()).thenReturn("inst-2");
        when(inst2.isHealthy()).thenReturn(true);
        when(inst2.isEnabled()).thenReturn(true);
        when(inst2.getWeight()).thenReturn(1.0);
        when(naming.getAllInstances("yunxi-runtime")).thenReturn(List.of(inst1, inst2));

        InstanceIdentity identity = mock(InstanceIdentity.class);
        when(identity.instanceKey()).thenReturn("inst-1");

        NacosBackedShardResolver resolver =
                new NacosBackedShardResolver(naming, identity, "yunxi-runtime", 160);

        String owned = findAgentOwnedBy(resolver, "inst-1");
        assertTrue(resolver.owns(owned));
        assertEquals("inst-1", resolver.resolveOwnerInstanceKey(owned));

        String remote = findAgentOwnedBy(resolver, "inst-2");
        assertFalse(resolver.owns(remote));
        assertEquals("inst-2", resolver.resolveOwnerInstanceKey(remote));
    }

    @Test
    void unhealthyAndDisabledInstances_excludedFromRing() throws Exception {
        // Nacos 心跳已判定 inst-2 不健康、inst-3 被禁用、inst-4 零权重摘流：分片环不应把它们算进去，
        // 否则请求被分配到故障/摘流 owner，白白浪费一次跨实例转发往返才 fail-open 兜底。
        NamingService naming = mock(NamingService.class);
        Instance healthy = mock(Instance.class);
        when(healthy.getInstanceId()).thenReturn("inst-1");
        when(healthy.isHealthy()).thenReturn(true);
        when(healthy.isEnabled()).thenReturn(true);
        when(healthy.getWeight()).thenReturn(1.0);
        Instance unhealthy = mock(Instance.class);
        when(unhealthy.getInstanceId()).thenReturn("inst-2");
        when(unhealthy.isHealthy()).thenReturn(false);
        Instance disabled = mock(Instance.class);
        when(disabled.getInstanceId()).thenReturn("inst-3");
        when(disabled.isHealthy()).thenReturn(true);
        when(disabled.isEnabled()).thenReturn(false);
        Instance zeroWeight = mock(Instance.class);
        when(zeroWeight.getInstanceId()).thenReturn("inst-4");
        when(zeroWeight.isHealthy()).thenReturn(true);
        when(zeroWeight.isEnabled()).thenReturn(true);
        when(zeroWeight.getWeight()).thenReturn(0.0); // Nacos 合法"摘流"配置，必须排除
        when(naming.getAllInstances("yunxi-runtime"))
                .thenReturn(List.of(healthy, unhealthy, disabled, zeroWeight));

        InstanceIdentity identity = mock(InstanceIdentity.class);
        when(identity.instanceKey()).thenReturn("inst-1");
        NacosBackedShardResolver resolver =
                new NacosBackedShardResolver(naming, identity, "yunxi-runtime", 160);

        // 扫描足够多 agent：owner 只会是 inst-1（唯一健康启用实例），绝不出现 inst-2/inst-3
        for (int i = 0; i < 10_000; i++) {
            String owner = resolver.resolveOwnerInstanceKey("agent-" + i);
            assertTrue("inst-1".equals(owner), "不健康/禁用实例不应进入分片环，实际 owner=" + owner);
        }
    }

    @Test
    void allInstancesUnhealthy_fallsBackToSingletonRing() throws Exception {
        NamingService naming = mock(NamingService.class);
        Instance unhealthy = mock(Instance.class);
        when(unhealthy.getInstanceId()).thenReturn("inst-2");
        when(unhealthy.isHealthy()).thenReturn(false);
        when(naming.getAllInstances("yunxi-runtime")).thenReturn(List.of(unhealthy));

        InstanceIdentity identity = mock(InstanceIdentity.class);
        when(identity.instanceKey()).thenReturn("inst-1");
        NacosBackedShardResolver resolver =
                new NacosBackedShardResolver(naming, identity, "yunxi-runtime", 160);

        for (int i = 0; i < 1_000; i++) {
            assertEquals("inst-1", resolver.resolveOwnerInstanceKey("agent-" + i));
        }
    }

    @Test
    void weightAwareRing_heavierInstanceOwnsMoreAgents() throws Exception {
        // Nacos 原生 weight：权重 2.0 的实例应获得约 2 倍虚拟节点 → 承担约 2/3 负载（vs 1.0 的 1/3）。
        // 关键：仍是确定性哈希环，同一 agentId 归属固定，会话亲和不受影响。
        NamingService naming = mock(NamingService.class);
        Instance light = mock(Instance.class);
        when(light.getInstanceId()).thenReturn("inst-light");
        when(light.isHealthy()).thenReturn(true);
        when(light.isEnabled()).thenReturn(true);
        when(light.getWeight()).thenReturn(1.0);
        Instance heavy = mock(Instance.class);
        when(heavy.getInstanceId()).thenReturn("inst-heavy");
        when(heavy.isHealthy()).thenReturn(true);
        when(heavy.isEnabled()).thenReturn(true);
        when(heavy.getWeight()).thenReturn(2.0);
        when(naming.getAllInstances("yunxi-runtime")).thenReturn(List.of(light, heavy));

        InstanceIdentity identity = mock(InstanceIdentity.class);
        when(identity.instanceKey()).thenReturn("inst-heavy");
        NacosBackedShardResolver resolver =
                new NacosBackedShardResolver(naming, identity, "yunxi-runtime", 300);

        int heavyCount = 0;
        int total = 20_000;
        for (int i = 0; i < total; i++) {
            if ("inst-heavy".equals(resolver.resolveOwnerInstanceKey("agent-" + i))) {
                heavyCount++;
            }
        }
        double ratio = (double) heavyCount / total;
        assertTrue(ratio > 0.60 && ratio < 0.73,
                "权重 2:1 时重实例应承担约 2/3 负载，实际=" + ratio);
    }

    private String findAgentOwnedBy(NacosBackedShardResolver resolver, String target) {
        for (int i = 0; i < 100_000; i++) {
            String candidate = "agent-" + i;
            if (target.equals(resolver.resolveOwnerInstanceKey(candidate))) {
                return candidate;
            }
        }
        throw new IllegalStateException("no agent owned by " + target);
    }
}
