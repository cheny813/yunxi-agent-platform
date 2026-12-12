package io.yunxi.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.agentscope.core.a2a.server.executor.runner.AgentRequestOptions;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.UserMessage;
import io.yunxi.runtime.AgentCommand;
import io.yunxi.runtime.AgentExecutor;
import io.yunxi.runtime.ProtocolEnvelope;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * A2A 协议薄适配器契约：Runner 只做协议消息 → AgentCommand + ProtocolEnvelope 翻译并委托统一执行内核，
 * 自己不驱动推理、不实现会话闸门。会话串行由内核（HarnessGateway）统一提供。
 */
class KernelBackedA2aAgentRunnerTest {

    @Test
    void streamEventsDelegatesToKernelWithA2aEnvelope() {
        AgentExecutor kernel = mock(AgentExecutor.class);
        when(kernel.execute(any(AgentCommand.class), any(ProtocolEnvelope.class)))
                .thenReturn(Flux.empty());
        KernelBackedA2aAgentRunner runner = new KernelBackedA2aAgentRunner(
                "a1", "测试 Agent", "测试职责", kernel);

        AgentRequestOptions options = new AgentRequestOptions();
        options.setTaskId("task-1");
        options.setSessionId("session-1");
        options.setUserId("user-1");
        List<Msg> messages = List.of(new UserMessage("hello"));

        List<AgentEvent> events = runner.streamEvents(messages, options).collectList().block();

        assertThat(events).isEmpty();
        ArgumentCaptor<AgentCommand> commandCaptor = ArgumentCaptor.forClass(AgentCommand.class);
        ArgumentCaptor<ProtocolEnvelope> envelopeCaptor = ArgumentCaptor.forClass(ProtocolEnvelope.class);
        verify(kernel).execute(commandCaptor.capture(), envelopeCaptor.capture());
        AgentCommand command = commandCaptor.getValue();
        assertThat(command.agentId()).isEqualTo("a1");
        assertThat(command.sessionId()).isEqualTo("session-1");
        // conversationId 承载会话语义，取 A2A sessionId；taskId 是任务生命周期标识，不得塞入会话字段。
        assertThat(command.conversationId()).isEqualTo("session-1");
        assertThat(command.conversationId()).isNotEqualTo("task-1");
        assertThat(command.userId()).isEqualTo("user-1");
        assertThat(command.messages()).isEqualTo(messages);
        ProtocolEnvelope envelope = envelopeCaptor.getValue();
        assertThat(envelope.protocol()).isEqualTo("a2a");
        assertThat(envelope.taskId()).isEqualTo("task-1");
    }

    @Test
    void sameTaskIdUsesDifferentRequestIdForEachStreamInvocation() {
        AgentExecutor kernel = mock(AgentExecutor.class);
        when(kernel.execute(any(AgentCommand.class), any(ProtocolEnvelope.class)))
                .thenReturn(Flux.empty());
        KernelBackedA2aAgentRunner runner = new KernelBackedA2aAgentRunner(
                "a1", "测试 Agent", "测试职责", kernel);
        AgentRequestOptions options = new AgentRequestOptions();
        options.setTaskId("task-1");
        options.setSessionId("session-1");
        options.setUserId("user-1");
        List<Msg> messages = List.of(new UserMessage("hello"));

        runner.streamEvents(messages, options).collectList().block();
        runner.streamEvents(messages, options).collectList().block();

        ArgumentCaptor<ProtocolEnvelope> envelopeCaptor = ArgumentCaptor.forClass(ProtocolEnvelope.class);
        verify(kernel, times(2)).execute(any(AgentCommand.class), envelopeCaptor.capture());
        List<ProtocolEnvelope> envelopes = envelopeCaptor.getAllValues();
        assertThat(envelopes).allSatisfy(envelope -> assertThat(envelope.taskId()).isEqualTo("task-1"));
        assertThat(envelopes.get(0).requestId()).isNotBlank();
        assertThat(envelopes.get(1).requestId()).isNotBlank();
        assertThat(envelopes.get(0).requestId()).isNotEqualTo(envelopes.get(1).requestId());
    }

    @Test
    void stopDelegatesToKernelCancel() {
        AgentExecutor kernel = mock(AgentExecutor.class);
        when(kernel.cancel("task-1")).thenReturn(Mono.just(true));
        KernelBackedA2aAgentRunner runner = new KernelBackedA2aAgentRunner("a1", "测试 Agent", "测试职责", kernel);

        runner.stop("task-1");

        verify(kernel).cancel("task-1");
    }

    @Test
    void stopSwallowsCancelErrorsWithoutPropagating() {
        AgentExecutor kernel = mock(AgentExecutor.class);
        when(kernel.cancel("task-1")).thenReturn(Mono.error(new IllegalStateException("cancel failed")));
        KernelBackedA2aAgentRunner runner = new KernelBackedA2aAgentRunner("a1", "测试 Agent", "测试职责", kernel);

        assertThatCode(() -> runner.stop("task-1")).doesNotThrowAnyException();
    }
}
