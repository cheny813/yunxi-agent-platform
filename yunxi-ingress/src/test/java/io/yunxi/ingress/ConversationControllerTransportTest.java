package io.yunxi.ingress;

import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.yunxi.runtime.ProtocolUserIdResolver;
import io.yunxi.runtime.Settle;
import io.yunxi.runtime.tenant.HeaderTenantResolver;
import io.yunxi.runtime.tenant.TenantConfig;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.beans.factory.ObjectProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

/**
 * 入口层 transport 验证：{@link ConversationController} 是纯 HTTP 传输层，把结算状态映射为 HTTP 语义状态码，
 * 并对缺省协议归一化为 web。用 standalone MockMvc（new controller + mock 网关）验证，不依赖 Spring Boot 主类，
 * 守护传输语义不漂移（不启真实大模型）。
 */
class ConversationControllerTransportTest {

    private IngressGateway ingressGateway = Mockito.mock(IngressGateway.class);
    private ConversationController controller;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        controller = new ConversationController(ingressGateway, new ProtocolUserIdResolver(),
                new HeaderTenantResolver("X-Tenant-Id"), TenantConfig.DISABLED, Mockito.mock(ObjectProvider.class),
                new A2uiStreamProcessor(), new MacroDslStreamProcessor());
        mvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    private ConversationResponse settleResponse(Settle.Status status) {
        return new ConversationResponse("agent-1", "sess-1", "reply", status,
                status == Settle.Status.OK ? null : status.name());
    }

    private static final String BODY =
            "{\"agentId\":\"agent-1\",\"userId\":\"user-1\",\"sessionId\":\"sess-1\",\"text\":\"hi\"}";

    @Test
    void complete_ok_mapsToHttp200() throws Exception {
        when(ingressGateway.complete(any())).thenReturn(Mono.just(settleResponse(Settle.Status.OK)));
        mvc.perform(post("/api/conversations").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.text").value("reply"))
                .andExpect(jsonPath("$.status").value("OK"));
    }

    @Test
    void complete_noAgent_mapsToHttp404() throws Exception {
        when(ingressGateway.complete(any())).thenReturn(Mono.just(settleResponse(Settle.Status.NO_AGENT)));
        mvc.perform(post("/api/conversations").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isNotFound());
    }

    @Test
    void complete_busy_mapsToHttp409() throws Exception {
        when(ingressGateway.complete(any())).thenReturn(Mono.just(settleResponse(Settle.Status.BUSY)));
        mvc.perform(post("/api/conversations").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isConflict());
    }

    @Test
    void complete_executionError_mapsToHttp500() throws Exception {
        when(ingressGateway.complete(any())).thenReturn(Mono.just(settleResponse(Settle.Status.EXECUTION_ERROR)));
        mvc.perform(post("/api/conversations").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isInternalServerError());
    }

    @Test
    void complete_withoutProtocol_normalizesToWeb_andStillResolves() throws Exception {
        // 请求未带 protocol 字段时，控制器必须归一化为 web 且不报错（归一化是传输层职责）
        when(ingressGateway.complete(any())).thenReturn(Mono.just(settleResponse(Settle.Status.OK)));
        mvc.perform(post("/api/conversations").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk());
    }

    @Test
    void complete_executionError_propagatesRootCauseDescription() throws Exception {
        // 执行故障的根因描述必须随响应体透传给调用方，避免被吞成通用 EXECUTION_ERROR 而无根因。
        ConversationResponse errorResp = new ConversationResponse(
                "agent-1", "sess-1", null, Settle.Status.EXECUTION_ERROR, "EXECUTION_ERROR",
                "[HTTP 401] InvalidApiKey / API-key is blocked");
        when(ingressGateway.complete(any())).thenReturn(Mono.just(errorResp));
        mvc.perform(post("/api/conversations").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.status").value("EXECUTION_ERROR"))
                .andExpect(jsonPath("$.description").value("[HTTP 401] InvalidApiKey / API-key is blocked"));
    }

    @org.junit.jupiter.api.Test
    void stream_eventsAfterEmitterAlreadyCompleted_areSwallowedNotEscalated() {
        // 客户端断开（socket 超时/主动关闭）后 emitter 已带错完成；后续事件只应被静默丢弃，
        // 不得把「send 到已完成 emitter」的 IllegalStateException 误判为 EXECUTION_ERROR。
        reactor.core.publisher.Sinks.Many<io.agentscope.core.event.AgentEvent> sink =
                reactor.core.publisher.Sinks.many().unicast().onBackpressureBuffer();
        when(ingressGateway.stream(any())).thenReturn(sink.asFlux());

        ConversationRequest request = new ConversationRequest("web", "agent-1", "user-1", "sess-1", "hi");
        org.springframework.web.servlet.mvc.method.annotation.SseEmitter emitter = controller.stream(request);
        emitter.completeWithError(new RuntimeException("simulated client disconnect"));

        org.junit.jupiter.api.Assertions.assertDoesNotThrow(
                () -> sink.tryEmitNext(Mockito.mock(io.agentscope.core.event.AgentEvent.class)));
    }

    @org.junit.jupiter.api.Test
    void stream_gatewayErrorAfterEmitterAlreadyCompleted_isSwallowedNotRethrown() {
        // 错误回调对已完成 emitter 的兜底 send 同样不得向外抛异常（连接已死，结构化错误事件无法下发）。
        reactor.core.publisher.Sinks.Many<io.agentscope.core.event.AgentEvent> sink =
                reactor.core.publisher.Sinks.many().unicast().onBackpressureBuffer();
        when(ingressGateway.stream(any())).thenReturn(sink.asFlux());

        ConversationRequest request = new ConversationRequest("web", "agent-1", "user-1", "sess-1", "hi");
        org.springframework.web.servlet.mvc.method.annotation.SseEmitter emitter = controller.stream(request);
        emitter.completeWithError(new RuntimeException("simulated client disconnect"));

        org.junit.jupiter.api.Assertions.assertDoesNotThrow(
                () -> sink.tryEmitError(new RuntimeException("upstream failure")));
    }

    @org.junit.jupiter.api.Test
    void stream_sendsKeepaliveDuringSilence_andStopsAfterCompletion() throws Exception {
        // 长静默期（LLM 推理/工具执行无事件）必须按间隔下发 SSE 注释帧保活；源终止后停止心跳。
        reactor.core.publisher.Sinks.Many<io.agentscope.core.event.AgentEvent> sink =
                reactor.core.publisher.Sinks.many().unicast().onBackpressureBuffer();
        when(ingressGateway.stream(any())).thenReturn(sink.asFlux());

        org.springframework.web.servlet.mvc.method.annotation.SseEmitter emitter =
                Mockito.mock(org.springframework.web.servlet.mvc.method.annotation.SseEmitter.class);
        int[] sends = {0};
        Mockito.doAnswer(inv -> {
            sends[0]++;
            return null;
        }).when(emitter).send(Mockito.any(org.springframework.web.servlet.mvc.method.annotation.SseEmitter.SseEventBuilder.class));

        ConversationRequest request = new ConversationRequest("web", "agent-1", "user-1", "sess-1", "hi");
        controllerWithKeepalive(java.time.Duration.ofMillis(20)).runStream(request, emitter);

        long deadline = System.currentTimeMillis() + 2000;
        while (sends[0] < 2 && System.currentTimeMillis() < deadline) {
            Thread.sleep(10);
        }
        org.junit.jupiter.api.Assertions.assertTrue(sends[0] >= 2,
                "静默期应持续下发心跳帧（无事件也保活），实际下发 " + sends[0] + " 次");

        sink.tryEmitComplete();
        Mockito.verify(emitter, Mockito.timeout(1000)).complete();
        // 等待终止瞬间的在途心跳排空后再采样，避免把终止前已触发的帧误判为终止后下发。
        Thread.sleep(60);
        int afterCompletion = sends[0];
        Thread.sleep(150);
        org.junit.jupiter.api.Assertions.assertEquals(afterCompletion, sends[0],
                "源终止后心跳必须停止，不再向已完成连接下发任何帧");
    }

    @org.junit.jupiter.api.Test
    void stream_keepaliveSendFailure_isSwallowed() throws Exception {
        // 心跳帧发送失败（连接已死）不得向订阅链外抛异常，也不得影响主流程正常收尾。
        reactor.core.publisher.Sinks.Many<io.agentscope.core.event.AgentEvent> sink =
                reactor.core.publisher.Sinks.many().unicast().onBackpressureBuffer();
        when(ingressGateway.stream(any())).thenReturn(sink.asFlux());

        org.springframework.web.servlet.mvc.method.annotation.SseEmitter emitter =
                Mockito.mock(org.springframework.web.servlet.mvc.method.annotation.SseEmitter.class);
        Mockito.doThrow(new java.io.IOException("connection dead"))
                .when(emitter).send(Mockito.any(org.springframework.web.servlet.mvc.method.annotation.SseEmitter.SseEventBuilder.class));

        ConversationRequest request = new ConversationRequest("web", "agent-1", "user-1", "sess-1", "hi");
        org.junit.jupiter.api.Assertions.assertDoesNotThrow(
                () -> controllerWithKeepalive(java.time.Duration.ofMillis(20)).runStream(request, emitter));
        sink.tryEmitComplete();
        Mockito.verify(emitter, Mockito.timeout(1000)).complete();
    }

    @Test
    void complete_blankSessionId_generatesCanonicalAndEchoesInResponse() throws Exception {
        AtomicReference<String> captured = new AtomicReference<>();
        when(ingressGateway.complete(any())).thenAnswer(inv -> {
            ConversationRequest req = inv.getArgument(0);
            captured.set(req.getSessionId());
            return Mono.just(new ConversationResponse("agent-1", req.getSessionId(), "reply",
                    Settle.Status.OK, null));
        });

        mvc.perform(post("/api/conversations").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"agentId\":\"agent-1\",\"userId\":\"user-1\",\"text\":\"hi\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sessionId", startsWith("sess-")));

        assertNotNull(captured.get());
        assertTrue(captured.get().startsWith("sess-"));
    }

    @Test
    void complete_explicitSessionId_preserved() throws Exception {
        AtomicReference<String> captured = new AtomicReference<>();
        when(ingressGateway.complete(any())).thenAnswer(inv -> {
            ConversationRequest req = inv.getArgument(0);
            captured.set(req.getSessionId());
            return Mono.just(new ConversationResponse("agent-1", req.getSessionId(), "reply",
                    Settle.Status.OK, null));
        });

        mvc.perform(post("/api/conversations").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"agentId\":\"agent-1\",\"userId\":\"user-1\","
                                + "\"sessionId\":\"my-session\",\"text\":\"hi\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sessionId").value("my-session"));

        org.junit.jupiter.api.Assertions.assertEquals("my-session", captured.get());
    }

    @Test
    void stream_blankSessionId_sendsSessionEventFirstWithSameValue() throws Exception {
        Sinks.Many<io.agentscope.core.event.AgentEvent> sink =
                Sinks.many().unicast().onBackpressureBuffer();
        AtomicReference<String> captured = new AtomicReference<>();
        when(ingressGateway.stream(any())).thenAnswer(inv -> {
            captured.set(((ConversationRequest) inv.getArgument(0)).getSessionId());
            return sink.asFlux();
        });

        MvcResult asyncResult = mvc.perform(post("/api/conversations/stream")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"agentId\":\"agent-1\",\"userId\":\"user-1\",\"text\":\"hi\"}"))
                .andExpect(request().asyncStarted())
                .andReturn();

        sink.tryEmitComplete();
        String body = mvc.perform(asyncDispatch(asyncResult))
                .andReturn().getResponse().getContentAsString();

        assertTrue(body.startsWith("event:session\n"), "首帧应为 session 事件: " + body);
        assertNotNull(captured.get());
        assertTrue(captured.get().startsWith("sess-"));
        assertTrue(body.contains("\"sessionId\":\"" + captured.get() + "\""),
                "首帧 sessionId 应为 canonical 值: " + body);
    }

    @Test
    void stream_explicitSessionId_sendsSessionEventWithEchoedValue() throws Exception {
        Sinks.Many<io.agentscope.core.event.AgentEvent> sink =
                Sinks.many().unicast().onBackpressureBuffer();
        when(ingressGateway.stream(any())).thenReturn(sink.asFlux());

        MvcResult asyncResult = mvc.perform(post("/api/conversations/stream")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"agentId\":\"agent-1\",\"userId\":\"user-1\","
                                + "\"sessionId\":\"my-session\",\"text\":\"hi\"}"))
                .andExpect(request().asyncStarted())
                .andReturn();

        sink.tryEmitComplete();
        String body = mvc.perform(asyncDispatch(asyncResult))
                .andReturn().getResponse().getContentAsString();

        assertTrue(body.startsWith("event:session\n"), "首帧应为 session 事件: " + body);
        assertTrue(body.contains("\"sessionId\":\"my-session\""), "首帧应回显显式 sessionId: " + body);
    }

    private ConversationController controllerWithKeepalive(java.time.Duration interval) {
        return new ConversationController(ingressGateway, new ProtocolUserIdResolver(),
                new HeaderTenantResolver("X-Tenant-Id"), TenantConfig.DISABLED, Mockito.mock(ObjectProvider.class),
                new A2uiStreamProcessor(), new MacroDslStreamProcessor(), interval);
    }
}
