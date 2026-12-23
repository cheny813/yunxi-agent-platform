package io.yunxi.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.yunxi.fabric.CrossInstanceEvent;
import io.yunxi.fabric.CrossInstanceEventBus;
import io.yunxi.fabric.CrossInstanceEventType;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

/** 统一能力变更通知器契约：优先跨实例广播，总线不可用时本地降级。 */
class AgentCapabilityChangeNotifierTest {

    @Test
    void publishesCapabilityChangedEventAcrossInstances() {
        CrossInstanceEventBus bus = mock(CrossInstanceEventBus.class);
        AgentProvisioner provisioner = mock(AgentProvisioner.class);

        new AgentCapabilityChangeNotifier(provider(bus), provider(provisioner))
                .notifyChanged("agent-1");

        ArgumentCaptor<CrossInstanceEvent> event = ArgumentCaptor.forClass(CrossInstanceEvent.class);
        verify(bus).publish(event.capture());
        assertThat(event.getValue().getType()).isEqualTo(CrossInstanceEventType.AGENT_CAPABILITY_CHANGED);
        assertThat(event.getValue().getPayload()).containsEntry("agentId", "agent-1");
        verify(provisioner, never()).reprovisionSingleAgent("agent-1");
    }

    @Test
    void fallsBackToLocalRebuildWhenBusUnavailable() {
        AgentProvisioner provisioner = mock(AgentProvisioner.class);

        new AgentCapabilityChangeNotifier(provider(null), provider(provisioner))
                .notifyChanged("agent-1");

        verify(provisioner).reprovisionSingleAgent("agent-1");
    }

    @Test
    void rejectsBlankAgentId() {
        AgentCapabilityChangeNotifier notifier =
                new AgentCapabilityChangeNotifier(provider(null), provider(null));

        assertThatThrownBy(() -> notifier.notifyChanged(" "))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T value) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(value);
        return provider;
    }
}
