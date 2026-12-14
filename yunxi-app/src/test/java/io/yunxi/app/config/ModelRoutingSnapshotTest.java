package io.yunxi.app.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.yunxi.config.ConfigCenter;
import io.yunxi.config.ConfigFragment;
import io.yunxi.fabric.CrossInstanceEventBus;
import io.yunxi.fabric.CrossInstanceEventType;
import io.yunxi.fabric.InProcessMessageBus;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/** 模型路由快照契约：片段缺失回落 yml；片段生效即换 defaults；广播触发重载；非法片段沿用当前值。 */
class ModelRoutingSnapshotTest {

    @SuppressWarnings("unchecked")
    private static ObjectProvider<CrossInstanceEventBus> providerOf(CrossInstanceEventBus bus) {
        ObjectProvider<CrossInstanceEventBus> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(bus);
        return provider;
    }

    private static ConfigCenter configCenterWith(ConfigFragment fragment) {
        ConfigCenter configCenter = mock(ConfigCenter.class);
        when(configCenter.getFragment(ModelRoutingSnapshot.FRAGMENT_ID)).thenReturn(fragment);
        return configCenter;
    }

    @Test
    void missingFragment_fallsBackToYmlDefaults() {
        ConfigCenter configCenter = mock(ConfigCenter.class);
        when(configCenter.getFragment(ModelRoutingSnapshot.FRAGMENT_ID))
                .thenThrow(new IllegalArgumentException("unknown fragment"));
        ModelRoutingSnapshot snapshot = new ModelRoutingSnapshot(configCenter, null,
                () -> Map.of("llm", "yml-llm", "decision", "yml-decision", "embedding", "yml-embedding"));

        assertThat(snapshot.defaults()).isEqualTo(Map.of(
                "llm", "yml-llm", "decision", "yml-decision", "embedding", "yml-embedding"));
    }

    @Test
    void storedFragment_appliedAndMissingKeysFallBackToYml() {
        ConfigCenter configCenter = configCenterWith(new ConfigFragment(
                ModelRoutingSnapshot.FRAGMENT_ID, ModelRoutingSnapshot.FRAGMENT_KIND,
                Map.of("defaults", Map.of("llm", "db-llm"))));
        ModelRoutingSnapshot snapshot = new ModelRoutingSnapshot(configCenter, null,
                () -> Map.of("llm", "yml-llm", "decision", "yml-decision", "embedding", "yml-embedding"));

        assertThat(snapshot.defaults()).isEqualTo(Map.of(
                "llm", "db-llm", "decision", "yml-decision", "embedding", "yml-embedding"));
    }

    @Test
    void invalidFragment_keepsCurrentDefaults() {
        ConfigCenter configCenter = configCenterWith(new ConfigFragment(
                ModelRoutingSnapshot.FRAGMENT_ID, ModelRoutingSnapshot.FRAGMENT_KIND,
                Map.of("defaults", "not-a-map")));
        ModelRoutingSnapshot snapshot = new ModelRoutingSnapshot(configCenter, null,
                () -> Map.of("llm", "yml-llm"));

        assertThat(snapshot.defaults()).isEqualTo(Map.of("llm", "yml-llm"));
    }

    @Test
    void invalidationBroadcast_triggersReload() {
        ConfigCenter configCenter = mock(ConfigCenter.class);
        when(configCenter.getFragment(ModelRoutingSnapshot.FRAGMENT_ID))
                .thenThrow(new IllegalArgumentException("absent"))
                .thenReturn(new ConfigFragment(
                        ModelRoutingSnapshot.FRAGMENT_ID, ModelRoutingSnapshot.FRAGMENT_KIND,
                        Map.of("defaults", Map.of("llm", "db-llm"))));
        CrossInstanceEventBus bus = new CrossInstanceEventBus(new InProcessMessageBus());
        ModelRoutingSnapshot snapshot = new ModelRoutingSnapshot(configCenter, bus,
                () -> Map.of("llm", "yml-llm"));

        assertThat(snapshot.defaults()).isEqualTo(Map.of("llm", "yml-llm"));

        bus.publish(io.yunxi.fabric.CrossInstanceEvent.of(
                CrossInstanceEventType.AGENT_DEF_CHANGED, Map.of(), "test"));

        long deadline = System.currentTimeMillis() + 2000;
        while (!"db-llm".equals(snapshot.defaults().get("llm"))
                && System.currentTimeMillis() < deadline) {
            Thread.onSpinWait();
        }
        assertThat(snapshot.defaults()).containsEntry("llm", "db-llm");
    }
}
