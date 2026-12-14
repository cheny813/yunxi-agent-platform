package io.yunxi.app;

import io.agentscope.core.chat.completions.builder.ChatCompletionsResponseBuilder;
import io.agentscope.core.chat.completions.converter.ChatMessageConverter;
import io.agentscope.core.chat.completions.converter.OpenAIToolConverter;
import io.agentscope.core.chat.completions.model.ChatCompletionsRequest;
import io.agentscope.harness.agent.gateway.HarnessGateway;
import io.agentscope.spring.boot.chat.service.ChatCompletionsStreamingService;
import io.yunxi.config.InMemoryConfigCenter;
import io.yunxi.definition.AgentSpec;
import io.yunxi.definition.CustomAgentDefinition;
import io.yunxi.runtime.AgentCommand;
import io.yunxi.runtime.AgentLookup;
import io.yunxi.runtime.DefaultExecutionFacade;
import io.yunxi.runtime.IngressGate;
import io.yunxi.runtime.ExecutionFacade;
import io.yunxi.runtime.TenantAccessGuard;
import io.yunxi.runtime.TenantAgentAllocationService;
import io.yunxi.runtime.ProtocolUserIdResolver;
import io.yunxi.runtime.tenant.HeaderTenantResolver;
import io.yunxi.runtime.tenant.TenantConfig;
import io.yunxi.runtime.tenant.TenantLifecycleService;
import org.junit.jupiter.api.AfterEach;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Chat Completions 入口契约：租户越权拦截已收敛到协议无关 TenantAccessMiddleware，本控制器只做
 * 协议翻译与 agent 存在性检查；租户头经 HeaderTenantResolver 解析并参与订阅链身份绑定。
 */
class YunxiChatCompletionsControllerTest {

    @AfterEach
    void clearRequestContext() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void unknownModelRejectedByLookupWithoutOwnAuthorization() {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.addHeader("X-Tenant-Id", "t1");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(req));

        ChatCompletionsRequest request = new ChatCompletionsRequest();
        request.setModel("a2");
        // 前置准入在建立响应流之前同步拒绝（HTTP 404 可回退），不是流内错误 chunk。
        assertThrows(io.yunxi.runtime.NoSuchAgentException.class,
                () -> controller().createCompletion(request));
    }

    @Test
    void missingModelRejectedAs400InsteadOfEscapingAs500() {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.addHeader("X-Tenant-Id", "t1");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(req));

        // model 缺失（null）时必须在入口被拒为 400，而不是穿透到框架注册表炸 NPE 升格为 500。
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> controller().createCompletion(new ChatCompletionsRequest()));
        org.junit.jupiter.api.Assertions.assertEquals(org.springframework.http.HttpStatus.BAD_REQUEST,
                ex.getStatusCode());
    }

    @Test
    void streamEmitsKeepaliveCommentFramesDuringSilence() {
        // 长静默期（推理/工具执行无事件）流式端点必须按间隔下发 SSE 注释帧保活，防中间层掐断连接。
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.addHeader("X-Tenant-Id", "t1");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(req));

        InMemoryConfigCenter config = new InMemoryConfigCenter();
        AgentLookup agentLookup = Mockito.mock(AgentLookup.class);
        Mockito.when(agentLookup.get("a1"))
                .thenReturn(Mockito.mock(io.agentscope.harness.agent.HarnessAgent.class));
        ExecutionFacade executionFacade = Mockito.mock(ExecutionFacade.class);
        Mockito.when(executionFacade.execute(Mockito.any())).thenReturn(reactor.core.publisher.Flux.never());

        YunxiChatCompletionsController controller = new YunxiChatCompletionsController(
                Mockito.mock(ObjectProvider.class),
                Mockito.mock(ChatMessageConverter.class),
                Mockito.mock(ChatCompletionsResponseBuilder.class),
                Mockito.mock(ChatCompletionsStreamingService.class),
                Mockito.mock(OpenAIToolConverter.class),
                executionFacade,
                agentLookup,
                new ProtocolUserIdResolver(),
                new HeaderTenantResolver("X-Tenant-Id"),
                TenantConfig.DISABLED,
                new TenantLifecycleService(config),
                Mockito.mock(IngressGate.class),
                Mockito.mock(ObjectProvider.class));

        ChatCompletionsRequest request = new ChatCompletionsRequest();
        request.setModel("a1");
        request.setMessages(java.util.List.of(
                Mockito.mock(io.agentscope.core.chat.completions.model.ChatMessage.class)));

        reactor.test.StepVerifier.withVirtualTime(() -> controller.createCompletionStream(request))
                .thenAwait(java.time.Duration.ofSeconds(15))
                .assertNext(sse -> {
                    org.junit.jupiter.api.Assertions.assertNull(sse.data());
                    org.junit.jupiter.api.Assertions.assertEquals("keepalive", sse.comment());
                })
                .thenCancel()
                // 真实时钟上限：无心跳时断言不会等到事件，5 秒即失败，不悬挂整个测试 JVM。
                .verify(java.time.Duration.ofSeconds(5));
    }

    @Test
    void executionFacadeAcceptsPublishedCustomAgent() {
        InMemoryConfigCenter config = new InMemoryConfigCenter();
        String agentId = "custom.t1.mine";
        AgentSpec spec = new AgentSpec(new AgentSpec.Identity(agentId, "mine", "desc"),
                null, null, null, null, null, null, null);
        config.registerCustomAgent(new CustomAgentDefinition(
                agentId, spec, CustomAgentDefinition.Status.PUBLISHED, "t1",
                1, "admin", "2026-12-13T00:00:00Z", "2026-12-13T00:00:00Z", null));

        HarnessGateway gateway = Mockito.mock(HarnessGateway.class);
        Mockito.when(gateway.findAgent(agentId))
                .thenReturn(Mockito.mock(io.agentscope.harness.agent.HarnessAgent.class));
        Mockito.when(gateway.runStream(Mockito.any(), Mockito.any(), Mockito.any(), Mockito.any()))
                .thenReturn(Flux.empty());
        DefaultExecutionFacade facade = new RuntimeConfiguration().executionFacade(gateway, config);
        AgentCommand command = new AgentCommand(agentId, null, "u", "s", List.of(),
                Map.of(), Map.of(), Map.of(), null, null, null, null, null, null);

        StepVerifier.create(facade.execute(command)).verifyComplete();
    }

    private YunxiChatCompletionsController controller() {
        ExecutionFacade executionFacade = Mockito.mock(ExecutionFacade.class);
        AgentLookup agentLookup = Mockito.mock(AgentLookup.class);
        InMemoryConfigCenter config = new InMemoryConfigCenter();

        return new YunxiChatCompletionsController(
                Mockito.mock(ObjectProvider.class),
                Mockito.mock(ChatMessageConverter.class),
                Mockito.mock(ChatCompletionsResponseBuilder.class),
                Mockito.mock(ChatCompletionsStreamingService.class),
                Mockito.mock(OpenAIToolConverter.class),
                executionFacade,
                agentLookup,
                new ProtocolUserIdResolver(),
                new HeaderTenantResolver("X-Tenant-Id"),
                TenantConfig.DISABLED,
                new TenantLifecycleService(config),
                gate(config),
                Mockito.mock(ObjectProvider.class));
    }

    private static IngressGate gate(InMemoryConfigCenter config) {
        return new IngressGate(new TenantAccessGuard(
                new TenantLifecycleService(config), new TenantAgentAllocationService(config), config));
    }
}
