package io.yunxi.app.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.yunxi.app.DurableCutoverPolicy;
import io.yunxi.app.DurableCutoverPolicyHolder;
import io.yunxi.config.ConfigCenter;
import io.yunxi.config.ConfigFragment;
import io.yunxi.fabric.CrossInstanceEventBus;
import io.yunxi.fabric.CrossInstanceEventType;
import io.yunxi.fabric.InProcessMessageBus;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/** 切流片段装载契约：片段生效即换策略；缺失回落启动默认；广播触发重载；非法片段沿用旧值。 */
class DurableCutoverManagerTest {

    @SuppressWarnings("unchecked")
    private static ObjectProvider<CrossInstanceEventBus> providerOf(CrossInstanceEventBus bus) {
        ObjectProvider<CrossInstanceEventBus> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(bus);
        return provider;
    }

    private static ConfigCenter centerWith(ConfigFragment fragment) {
        ConfigCenter center = mock(ConfigCenter.class);
        when(center.getFragment(DurableCutoverManager.FRAGMENT_ID)).thenReturn(fragment);
        return center;
    }

    @Test
    void storedFragment_appliedToHolder() {
        ConfigCenter center = centerWith(new ConfigFragment(
                DurableCutoverManager.FRAGMENT_ID, DurableCutoverManager.FRAGMENT_KIND,
                DurableCutoverManager.toContent(new DurableCutoverPolicy(false, Set.of("t1", "t2")))));
        DurableCutoverPolicyHolder holder = new DurableCutoverPolicyHolder(new DurableCutoverPolicy(false, Set.of()));
        new DurableCutoverManager(center, holder, new DurableCutoverPolicy(false, Set.of()), providerOf(null));

        assertThat(holder.get().matches("t1")).isTrue();
        assertThat(holder.get().matches("t3")).isFalse();
    }

    @Test
    void missingFragment_fallsBackToStartupDefault() {
        ConfigCenter center = mock(ConfigCenter.class);
        when(center.getFragment(DurableCutoverManager.FRAGMENT_ID))
                .thenThrow(new IllegalArgumentException("absent"));
        DurableCutoverPolicy startup = new DurableCutoverPolicy(false, Set.of("seed"));
        DurableCutoverPolicyHolder holder = new DurableCutoverPolicyHolder(new DurableCutoverPolicy(false, Set.of()));
        new DurableCutoverManager(center, holder, startup, providerOf(null));

        assertThat(holder.get().matches("seed")).isTrue();
    }

    @Test
    void invalidFragment_keepsCurrentPolicy() {
        ConfigCenter center = centerWith(new ConfigFragment(
                DurableCutoverManager.FRAGMENT_ID, DurableCutoverManager.FRAGMENT_KIND,
                Map.of("allTenants", "not-a-boolean", "tenantIds", List.of())));
        DurableCutoverPolicyHolder holder = new DurableCutoverPolicyHolder(new DurableCutoverPolicy(true, Set.of()));
        new DurableCutoverManager(center, holder, new DurableCutoverPolicy(false, Set.of()), providerOf(null));

        assertThat(holder.get().allTenants()).isTrue();
    }

    @Test
    void invalidationBroadcast_triggersReload() {
        ConfigCenter center = mock(ConfigCenter.class);
        when(center.getFragment(DurableCutoverManager.FRAGMENT_ID))
                .thenThrow(new IllegalArgumentException("absent"))
                .thenReturn(new ConfigFragment(
                        DurableCutoverManager.FRAGMENT_ID, DurableCutoverManager.FRAGMENT_KIND,
                        DurableCutoverManager.toContent(new DurableCutoverPolicy(false, Set.of("t9")))));
        DurableCutoverPolicyHolder holder = new DurableCutoverPolicyHolder(new DurableCutoverPolicy(false, Set.of()));
        CrossInstanceEventBus bus = new CrossInstanceEventBus(new InProcessMessageBus());
        new DurableCutoverManager(center, holder, new DurableCutoverPolicy(false, Set.of()), providerOf(bus));

        bus.publish(io.yunxi.fabric.CrossInstanceEvent.of(
                CrossInstanceEventType.AGENT_DEF_CHANGED, Map.of(), "test"));
        long deadline = System.currentTimeMillis() + 2000;
        while (!holder.get().matches("t9") && System.currentTimeMillis() < deadline) {
            Thread.onSpinWait();
        }
        assertThat(holder.get().matches("t9")).isTrue();
    }

    @Test
    void toContentAndValidate_roundTrip() {
        DurableCutoverPolicy policy = new DurableCutoverPolicy(false, Set.of("a", "b"));
        DurableCutoverPolicy parsed = DurableCutoverManager.validate(DurableCutoverManager.toContent(policy));
        assertThat(parsed.tenantIds()).containsExactlyInAnyOrder("a", "b");
        assertThat(parsed.allTenants()).isFalse();
    }
}
