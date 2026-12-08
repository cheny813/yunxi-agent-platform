package io.yunxi.app;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.agentscope.core.agui.registry.AguiAgentRegistry;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

/** {@link FrameworkAgentLookup} 对框架注册表的收口语义：null 入参归一为未注册，不透传给框架。 */
class FrameworkAgentLookupTest {

    @Test
    void nullAgentIdReturnsNullWithoutTouchingRegistry() {
        // 框架注册表底层不接受 null 键（会抛 NPE）；seam 层必须把 null 归一为「未注册」。
        AguiAgentRegistry registry = Mockito.mock(AguiAgentRegistry.class);
        FrameworkAgentLookup lookup = new FrameworkAgentLookup(registry);

        assertNull(lookup.get(null));
        verify(registry, never()).getAgent(anyString());
    }

    @Test
    void unknownAgentIdReturnsNull() {
        AguiAgentRegistry registry = Mockito.mock(AguiAgentRegistry.class);
        when(registry.getAgent("nope")).thenReturn(Optional.empty());
        FrameworkAgentLookup lookup = new FrameworkAgentLookup(registry);

        assertNull(lookup.get("nope"));
    }

    @Test
    void registeredAgentIdDelegatesToRegistry() {
        AguiAgentRegistry registry = Mockito.mock(AguiAgentRegistry.class);
        io.agentscope.harness.agent.HarnessAgent agent = Mockito.mock(io.agentscope.harness.agent.HarnessAgent.class);
        when(registry.getAgent("a1")).thenReturn(Optional.of(agent));
        FrameworkAgentLookup lookup = new FrameworkAgentLookup(registry);

        assertSame(agent, lookup.get("a1"));
    }
}
