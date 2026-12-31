package io.yunxi.app;

import tools.jackson.databind.ObjectMapper;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.chat.completions.builder.ChatCompletionsResponseBuilder;
import io.agentscope.core.chat.completions.converter.ChatMessageConverter;
import io.agentscope.core.chat.completions.converter.OpenAIToolConverter;
import io.agentscope.core.chat.completions.model.ChatCompletionsChunk;
import io.agentscope.core.chat.completions.model.ChatCompletionsRequest;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.AgentResultEvent;
import io.agentscope.core.message.Msg;
import io.agentscope.spring.boot.chat.service.ChatCompletionsStreamingService;
import io.agentscope.spring.boot.chat.web.ChatCompletionsController;
import io.yunxi.runtime.AgentCommand;
import io.yunxi.runtime.AgentLookup;
import io.yunxi.runtime.ExecutionFacade;
import io.yunxi.runtime.Json;
import io.yunxi.runtime.IngressGate;
import io.yunxi.runtime.ProtocolEnvelope;
import io.yunxi.runtime.ProtocolUserIdResolver;
import io.yunxi.runtime.tenant.InvocationContext;
import io.yunxi.runtime.tenant.TenantConfig;
import io.yunxi.runtime.tenant.TenantLifecycleService;
import io.yunxi.runtime.tenant.TenantResolver;
import io.yunxi.ingress.ShardForwarder;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * 四协议统一入口之一。替代框架默认的 ChatCompletionsController（经 @ConditionalOnMissingBean 拦截）：
 * 不再直接 agent.call，而是把 ChatCompletionsRequest 翻译为 AgentCommand 交给 ExecutionFacade 执行，
 * 复用 web 入口已有的 streamEvents + RuntimeContext(userId) + SessionTurnGate 统一路径，
 * 消除原覆盖版缺失身份 / 并发互斥的缺口。
 *
 * <p>协议语义（消息转换、响应构建、OpenAI chunk 结构）仍复用框架 ChatMessageConverter /
 * ChatCompletionsResponseBuilder 与产品平面 ChatCompletionsEventMapper，入口本身只做
 * 协议翻译与身份 / 会话归一，不携带推理语义。</p>
 *
 * <p>请求级工具（OpenAI tools 参数）由 Agent 预装配的 toolkit 承担，门面模型不含请求级工具注册，
 * 故本入口不再把工具 schema 注册到全局 Agent toolkit（原覆盖写法有跨请求并发写入风险）。</p>
 *
 * <p>保留 extends ChatCompletionsController 仅用于维持 @ConditionalOnMissingBean 拦截框架默认 bean，
 * 避免两个控制器同时映射同一路径；所有执行逻辑均在下方重写，不再调用父类。</p>
 *
 * <p>租户授权：本入口不走 IngressGateway，需自行经 TenantResolver 解析租户并做同步准入；
 * Filter 产出的完整身份随 command.invocation 下沉内核，由执行入口绑定订阅链，
 * 再交由 TenantAccessMiddleware 做纵深兜底；buildCommand 在 agentLookup 解析前也预校验一次。</p>
 */
@RestController
@Tag(name = "OpenAI 兼容对话", description = "OpenAI Chat Completions 协议兼容入口，支持同步与 SSE 流式")
public class YunxiChatCompletionsController extends ChatCompletionsController {

    /** OpenAI 兼容入口路径（可通过 agentscope.chat-completions.base-path 覆盖）。 */
    private static final String BASE_PATH = "${agentscope.chat-completions.base-path:/v1/chat/completions}";

    /** 流式静默期心跳间隔：每 15 秒下发一条 SSE 注释帧（低于常见网关 60s 空闲超时）。 */
    private static final java.time.Duration KEEPALIVE_INTERVAL = java.time.Duration.ofSeconds(15);

    /** 平台统一执行门面：复用 web 入口的执行语义。 */
    private final ExecutionFacade executionFacade;
    /** Agent 查找接口：校验 model 对应 Agent 是否存在。 */
    private final AgentLookup agentLookup;
    /** 框架消息转换器：OpenAI 消息 → 框架 Msg。 */
    private final ChatMessageConverter messageConverter;
    /** 框架响应构建器：构建 OpenAI 响应与错误响应。 */
    private final ChatCompletionsResponseBuilder responseBuilder;
    /** 身份归一解析器：认证主体名 -> X-Yunxi-User。 */
    private final ProtocolUserIdResolver userIdResolver;
    /** 租户解析器：从入站头解析 tenantId。 */
    private final TenantResolver tenantResolver;
    /** 租户配置：提供默认租户回落。 */
    private final TenantConfig tenantConfig;
    /** 租户生命周期服务：租户/应用准入检查。 */
    private final TenantLifecycleService tenantLifecycleService;
    /** 统一准入闸门：Agent 分配白名单校验。 */
    private final IngressGate ingressGate;
    /** JSON 序列化器：请求序列化转发与 chunk 转 SSE。 */
    private final ObjectMapper objectMapper = Json.objectMapper();
    /** 分片转发器提供者：分片关闭时不可用，本地兜底。 */
    private final ObjectProvider<ShardForwarder> shardForwarder;

    /** 注入执行门面 / Agent 查找 / 消息转换 / 响应构建 / 身份解析与租户解析，并透传父类以拦截框架默认 bean。 */
    public YunxiChatCompletionsController(
            ObjectProvider<ReActAgent> agentProvider,
            ChatMessageConverter messageConverter,
            ChatCompletionsResponseBuilder responseBuilder,
            ChatCompletionsStreamingService streamingService,
            OpenAIToolConverter toolConverter,
            ExecutionFacade executionFacade,
            AgentLookup agentLookup,
            ProtocolUserIdResolver userIdResolver,
            TenantResolver tenantResolver,
            TenantConfig tenantConfig,
            TenantLifecycleService tenantLifecycleService,
            IngressGate ingressGate,
            ObjectProvider<ShardForwarder> shardForwarder) {
        super(agentProvider, messageConverter, responseBuilder, streamingService, toolConverter);
        this.messageConverter = messageConverter;
        this.responseBuilder = responseBuilder;
        this.executionFacade = executionFacade;
        this.agentLookup = agentLookup;
        this.userIdResolver = userIdResolver;
        this.tenantResolver = tenantResolver;
        this.tenantConfig = tenantConfig;
        this.tenantLifecycleService = tenantLifecycleService;
        this.ingressGate = ingressGate;
        this.shardForwarder = shardForwarder;
    }

    /** 非流式入口：把请求翻译为 AgentCommand，经执行门面取终态结果并构建 OpenAI 响应（异常转错误响应）。 */
    @Operation(summary = "发起对话（OpenAI 兼容）", description = "OpenAI Chat Completions 协议兼容入口，model 字段填 agentId")
    @PostMapping(value = BASE_PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    @Override
    public Object createCompletion(@Valid @RequestBody ChatCompletionsRequest request) {
        // 分片转发：non-owned agent（model）直接转发至 owner；fail-open 无 forwarder 时本地处理。
        // 当前仅非流式转发（流式经 stream 端点）。
        ResponseEntity<String> forwarded = tryForward(request);
        if (forwarded != null) {
            return forwarded;
        }
        String tenant = resolveTenant();
        requireAccess(tenant, request.getModel());
        if (Boolean.TRUE.equals(request.getStream())) {
            return ResponseEntity.ok()
                    .header("Content-Type", MediaType.TEXT_EVENT_STREAM_VALUE)
                    .body(createCompletionStream(request));
        }
        String requestId = UUID.randomUUID().toString();
        AgentCommand command = buildCommand(request, resolveUserId(), sessionHeader(), requestId);
        // 身份随 command.invocation 下沉内核：门面执行入口统一绑定订阅链，协议侧不再包裹 TenantContext。
        return executionFacade.execute(command)
                        .filter(e -> e instanceof AgentResultEvent)
                        .next()
                        .map(e -> responseBuilder.buildResponse(
                                request, ((AgentResultEvent) e).getResult(), requestId))
                        .onErrorResume(error -> {
                            // 授权 / 准入拒绝必须穿透为 HTTP 状态（404 NO_AGENT / 423 LOCKED），
                            // 不能被吞成 200 错误体——这是 fail-closed 的对外语义。
                            if (error instanceof io.yunxi.runtime.NoSuchAgentException
                                    || error instanceof io.yunxi.runtime.tenant.TenantNotServiceableException
                                    || error instanceof io.yunxi.runtime.tenant.ApplicationNotServiceableException) {
                                return Mono.error(error);
                            }
                            return Mono.just(
                                    responseBuilder.buildErrorResponse(request, error, requestId));
                        });
    }

    @Operation(summary = "发起流式对话（OpenAI 兼容）", description = "SSE 流式返回 OpenAI chunk，以 [DONE] 收尾")
    @PostMapping(value = BASE_PATH, consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    /** 流式入口：把请求翻译为命令，经执行门面产出事件流经映射器转 chunk，封装为 SSE 并以 [DONE] 收尾。 */
    @Override
    public Flux<ServerSentEvent<String>> createCompletionStream(@Valid @RequestBody ChatCompletionsRequest request) {
        String tenant = resolveTenant();
        requireAccess(tenant, request.getModel());
        String requestId = UUID.randomUUID().toString();
        if (Boolean.FALSE.equals(request.getStream())) {
            return Flux.error(new IllegalArgumentException(
                    "Non-streaming requests (stream=false) should use the non-streaming endpoint"));
        }
        ChatCompletionsEventMapper mapper =
                new ChatCompletionsEventMapper(requestId, request.getModel(), responseBuilder);
        // 静默期心跳保活：推理/工具执行期间可能长时间无 chunk 下发，中间层或客户端会把无字节的
        // SSE 连接当成死连接掐断。按固定间隔下发 SSE 注释帧（OpenAI 兼容客户端按标准忽略注释行）；
        // chunk 流终止（完成/出错/被取消）时经 terminated 信号停止心跳。
        reactor.core.publisher.Sinks.Empty<Object> terminated = reactor.core.publisher.Sinks.empty();
        Flux<ServerSentEvent<String>> chunks =
                mapper.toChunks(executionFacade.execute(
                        buildCommand(request, resolveUserId(), sessionHeader(), requestId)))
                        .map(this::toSse)
                        .doOnComplete(() -> terminated.tryEmitEmpty())
                        .doOnError(terminated::tryEmitError)
                        .doOnCancel(() -> terminated
                                .tryEmitError(new java.util.concurrent.CancellationException("client disconnected")));
        Flux<ServerSentEvent<String>> keepalive = Flux.interval(KEEPALIVE_INTERVAL)
                .takeUntilOther(terminated.asMono())
                .map(tick -> ServerSentEvent.<String>builder().comment("keepalive").build());
        return chunks.mergeWith(keepalive)
                .concatWith(Mono.just(doneSse()))
                .onErrorResume(error -> Flux.just(toSse(
                        ChatCompletionsChunk.textChunk(requestId, request.getModel(),
                                "Error: " + (error.getMessage() != null ? error.getMessage() : "unknown")))));
    }

    /**
     * 在建立响应流之前做同步准入：拒绝抛协议无关异常，由全局 handler 映射 404/423。
     * 流式请求因此不会被吞成 200 错误 chunk，A2A / AG-UI 同款调用同一 IngressGate。
     */
    private void requireAccess(String tenant, String agentId) {
        var identity = io.yunxi.runtime.tenant.InvocationContext.current();
        String appId = identity != null ? identity.appId() : null;
        ingressGate.require(tenant, appId, agentId);
    }

    /** 把 ChatCompletionsRequest 翻译为 AgentCommand：校验 agentId 存在、推导会话 id、转换消息列表。 */
    private AgentCommand buildCommand(ChatCompletionsRequest request, String userId, String sessionHeader,
            String requestId) {
        String agentId = request.getModel();
        // model 即 agentId，缺失属客户端参数错误（400）；放行会穿透到框架注册表并对 null 键抛 NPE 升格 500。
        if (agentId == null || agentId.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "model must not be blank");
        }
        // 租户越权拦截已收敛到协议无关 TenantAccessMiddleware（onAgent 单闸门）。
        if (agentLookup.get(agentId) == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "agent not found for model: " + agentId);
        }
        if (request.getMessages() == null || request.getMessages().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "messages must not be empty");
        }
        String sessionId = (sessionHeader != null && !sessionHeader.isBlank())
                ? sessionHeader : "sess-" + (userId != null ? userId : "anon");
        List<Msg> messages = messageConverter.convertMessages(request.getMessages());
        return new AgentCommand(
                agentId, null, userId, sessionId, messages,
                Map.of(), null, Map.of(), null, null, null, InvocationContext.current(), null,
                new ProtocolEnvelope("chat-completions", null, requestId));
    }

    /** 解析当前 userId：优先取 {@link UserIdCaptureFilter} 暂存的身份 SPI 验签结果，无则回退传统归一。 */
    private String resolveUserId() {
        var attrs = RequestContextHolder.getRequestAttributes();
        if (attrs instanceof org.springframework.web.context.request.ServletRequestAttributes servletAttrs) {
            Object captured = servletAttrs.getRequest().getAttribute(UserIdCaptureFilter.USER_ID_ATTR);
            if (captured instanceof String userId && !userId.isBlank()) {
                return userId;
            }
        }
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return userIdResolver.resolve(auth, headerValue("X-Yunxi-User"));
    }

    /** 取请求头 {@code X-Yunxi-Session} 作为会话标识（缺失时由 {@link #buildCommand} 推导）。 */
    private String sessionHeader() {
        return headerValue("X-Yunxi-Session");
    }

    /** 自入站 HTTP 头经 TenantResolver 解析租户；未解析则回落 defaultTenant（关闭时为 null）。 */
    private String resolveTenant() {
        String tenant = tenantResolver.resolve(requestHeaders());
        if (tenant == null) {
            tenant = tenantConfig.defaultTenant();
        }
        InvocationContext invocation = InvocationContext.current();
        tenantLifecycleService.admit(tenant, invocation == null ? null : invocation.appId()); // fail-closed：SUSPENDED/ARCHIVED 租户与应用抛异常
        return tenant;
    }

    /** 收集当前请求全部头为单值 Map（非 web 上下文返回空 Map）。 */
    private Map<String, String> requestHeaders() {
        Map<String, String> headers = new HashMap<>();
        var attrs = RequestContextHolder.getRequestAttributes();
        if (attrs instanceof ServletRequestAttributes servletAttrs) {
            HttpServletRequest req = servletAttrs.getRequest();
            Enumeration<String> names = req.getHeaderNames();
            while (names != null && names.hasMoreElements()) {
                String name = names.nextElement();
                headers.put(name, req.getHeader(name));
            }
        }
        return headers;
    }

    /** 从当前请求上下文读取指定请求头（非 web 上下文返回 null）。 */
    private String headerValue(String name) {
        var attrs = RequestContextHolder.getRequestAttributes();
        if (attrs instanceof ServletRequestAttributes sa) {
            HttpServletRequest req = sa.getRequest();
            return req.getHeader(name);
        }
        return null;
    }

    /**
     * 分片转发探测：若 {@code request.model} 指向非本实例拥有的 agent，序列化请求并转发至 owner。
     * 返回 owner 原始 HTTP 响应；本地处理（owned / 无 forwarder / 异常）时返回 {@code null}（fail-open 本地兜底）。
     */
    private ResponseEntity<String> tryForward(ChatCompletionsRequest request) {
        String agentId = request.getModel();
        if (agentId == null || agentId.isBlank()) {
            return null;
        }
        ShardForwarder forwarder = shardForwarder.getIfAvailable();
        if (forwarder == null) {
            return null;
        }
        try {
            String body = objectMapper.writeValueAsString(request);
            return forwarder.forwardIfNeeded(agentId, requestUri(), HttpMethod.POST, body, toHttpHeaders(requestHeaders()));
        } catch (Exception e) {
            return null; // fail-open：序列化/转发异常不阻断本地处理
        }
    }

    /** 取当前请求 URI（供转发拼接 owner baseUrl）；非 web 上下文回落默认路径。 */
    private String requestUri() {
        var attrs = RequestContextHolder.getRequestAttributes();
        if (attrs instanceof ServletRequestAttributes sa) {
            return sa.getRequest().getRequestURI();
        }
        return "/v1/chat/completions";
    }

    /** 把入站头 Map 转为 {@link HttpHeaders}，供转发透传。 */
    private HttpHeaders toHttpHeaders(Map<String, String> headers) {
        HttpHeaders result = new HttpHeaders();
        if (headers != null) {
            headers.forEach(result::add);
        }
        return result;
    }

    /** 把 chunk 序列化为 SSE 数据帧；序列化失败回退为 error 帧。 */
    private ServerSentEvent<String> toSse(ChatCompletionsChunk chunk) {
        try {
            return ServerSentEvent.<String>builder()
                    .data(objectMapper.writeValueAsString(chunk))
                    .build();
        } catch (Exception e) {
            return ServerSentEvent.<String>builder()
                    .data("{\"error\":\"serialization_failed\"}")
                    .build();
        }
    }

    /** 构造流结束标记帧 {@code [DONE]}。 */
    private ServerSentEvent<String> doneSse() {
        return ServerSentEvent.<String>builder().data("[DONE]").build();
    }
}
