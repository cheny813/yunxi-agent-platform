package io.yunxi.app;

import io.agentscope.core.a2a.server.transport.jsonrpc.JsonRpcTransportWrapper;
import io.yunxi.runtime.IngressGate;
import io.yunxi.runtime.tenant.InvocationContext;
import io.yunxi.runtime.tenant.TenantConfig;
import io.yunxi.runtime.tenant.TenantContext;
import io.yunxi.runtime.tenant.TenantLifecycleService;
import io.yunxi.runtime.tenant.TenantResolver;
import io.yunxi.ingress.ShardForwarder;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.a2aproject.sdk.jsonrpc.common.json.JsonProcessingException;
import org.a2aproject.sdk.jsonrpc.common.json.JsonUtil;
import org.a2aproject.sdk.spec.TransportProtocol;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;

/**
 * A2A 协议层 HTTP 入口。复用框架 AgentScopeA2aServer 的 JSON-RPC TransportWrapper 处理请求，
 * 在 yunxi 自身 Web 容器同端口以 /a2a/{agentId} 暴露，避免再起独立 HTTP 服务。
 *
 * <p>租户授权：本入口不走 IngressGateway，需自行经 TenantResolver 解析租户并绑定 TenantContext；
 * 执行路径的越权拦截已收敛到协议无关 TenantAccessMiddleware。AgentCard 发现端点不执行 Agent、
 * 中间件不触发，故该类仍保留一处 assertAllowed；servlet 同步线程以 try/finally 绑/解租户。</p>
 */
@RestController
@Tag(name = "A2A 协议", description = "Agent-to-Agent 协议调用与 Agent Card 发现")
@RequestMapping("${yunxi.a2a.path-prefix:/a2a}")
public class A2aController {

    /** A2A server 索引：按 agentId 路由 JSON-RPC 请求。 */
    private final A2aServerRegistry registry;
    /** 租户解析器：从入站头解析 tenantId。 */
    private final TenantResolver tenantResolver;
    /** 租户配置：提供未解析到租户时的回落租户。 */
    private final TenantConfig tenantConfig;
    /** 租户生命周期服务：对租户与应用做准入检查。 */
    private final TenantLifecycleService tenantLifecycleService;
    /** 统一准入闸门：管理端 Agent 分配白名单校验。 */
    private final IngressGate ingressGate;
    /** 分片转发器提供者：分片关闭时不可用，本地兜底。 */
    private final ObjectProvider<ShardForwarder> shardForwarder;

    /** 注入 A2A server 索引与租户分配/解析。 */
    public A2aController(A2aServerRegistry registry,
            TenantResolver tenantResolver,
            TenantConfig tenantConfig,
            TenantLifecycleService tenantLifecycleService,
            IngressGate ingressGate,
            ObjectProvider<ShardForwarder> shardForwarder) {
        this.registry = registry;
        this.tenantResolver = tenantResolver;
        this.tenantConfig = tenantConfig;
        this.tenantLifecycleService = tenantLifecycleService;
        this.ingressGate = ingressGate;
        this.shardForwarder = shardForwarder;
    }

    /** 按 URL 路径返回 AgentCard（OAuth/服务发现用）。 */
    @Operation(summary = "按路径读取 Agent Card", description = "返回指定 Agent 的 A2A 能力描述卡片")
    @GetMapping("/{agentId}")
    public ResponseEntity<String> cardByUrl(
            @PathVariable String agentId,
            @RequestHeader Map<String, String> headers) {
        return respondCard(agentId, resolveTenant(headers));
    }

    /** 按 .well-known 路径返回 AgentCard（A2A 标准发现端点）。 */
    @Operation(summary = "读取标准 Agent Card", description = "按 A2A 规范路径返回 Agent 能力描述卡片")
    @GetMapping("/{agentId}/.well-known/agent-card.json")
    public ResponseEntity<String> cardWellKnown(
            @PathVariable String agentId,
            @RequestHeader Map<String, String> headers) {
        return respondCard(agentId, resolveTenant(headers));
    }

    /** 取注册表中的 AgentCard；越权或未知 agentId 返回 404。准入闸门在 resolveTenant 内已拒绝非 ACTIVE 租户。 */
    private ResponseEntity<String> respondCard(String agentId, String tenant) {
        try {
            ingressGate.require(tenant, appOfCurrent(), agentId);
            YunxiA2aServer server = registry.get(agentId);
            if (server == null) {
                return ResponseEntity.notFound().build();
            }
            return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON)
                    .body(server.getAgentCardJson());
        } finally {
            TenantContext.clear();
        }
    }

    /** 处理 A2A JSON-RPC 请求：非流式直接回 JSON，流式以 SSE 回包；registry.get 之前做越权拦截。 */
    @Operation(summary = "发送 A2A 消息", description = "按 A2A 协议处理 JSON-RPC 请求并返回协议响应")
    @PostMapping("/{agentId}")
    public ResponseEntity<?> handle(
            @PathVariable String agentId,
            @RequestHeader Map<String, String> headers,
            @RequestBody String body,
            HttpServletRequest request) {
        // 分片转发：non-owned agent 直接转发至 owner 实例，本实例不处理（owner==本实例时 forwardIfNeeded 返回 null 本地处理）。
        // fail-open：无 ShardForwarder bean（分片关闭）/ 转发异常 → 本地兜底。
        ShardForwarder forwarder = shardForwarder.getIfAvailable();
        if (forwarder != null) {
            ResponseEntity<String> forwarded = forwarder.forwardIfNeeded(
                    agentId, request.getRequestURI(), HttpMethod.valueOf(request.getMethod()),
                    body, toHttpHeaders(headers));
            if (forwarded != null) {
                return forwarded;
            }
        }
        String tenant = resolveTenant(headers);
        // resolveTenant 内 admit 已把租户与状态写入 ThreadLocal；先快照 status 供流式分支随订阅链传播。
        // 前置准入在框架 transport 之前同步拒绝：避免框架 JSON-RPC catch(Throwable) 把越权吞成 200 InternalError。
        ingressGate.require(tenant, appOfCurrent(), agentId);
        io.yunxi.definition.TenantStatus admittedStatus = TenantContext.status();
        YunxiA2aServer server = registry.get(agentId);
        if (server == null) {
            TenantContext.clear();
            return ResponseEntity.notFound().build();
        }
        JsonRpcTransportWrapper transport =
                server.getTransportWrapper(TransportProtocol.JSONRPC.asString(), JsonRpcTransportWrapper.class);
        // 服务端身份快照强制覆盖客户端同名头：框架 DefaultRequestHandler 在不可注入的 executor 线程
        // 执行 AgentRunner，HTTP 线程 ThreadLocal 不跨线程；快照是唯一可信身份事实，随协议 headers 传递。
        Map<String, String> transportHeaders = new java.util.HashMap<>(headers);
        InvocationContext identity = InvocationContext.current();
        if (identity != null) {
            transportHeaders.put(A2aIdentityResolver.IDENTITY_HEADER,
                    A2aIdentityResolver.serialize(identity));
        } else {
            transportHeaders.remove(A2aIdentityResolver.IDENTITY_HEADER);
        }
        Object result = transport.handleRequest(body, transportHeaders, Map.of());
        if (result instanceof Flux<?> stream) {
            @SuppressWarnings("unchecked")
            Flux<String> flux = (Flux<String>) stream;
            Flux<ServerSentEvent<String>> sse =
                    flux.map(response -> ServerSentEvent.<String>builder().data(response).build());
            // SSE 是 cold Flux，返回后才订阅；此处不能 finally clear，须把租户随订阅链传播，
            // 否则异步执行时租户已被清空 → 存储键空间退化为共享（跨租户串写）。
            TenantContext.clear();
            return ResponseEntity.ok().contentType(MediaType.TEXT_EVENT_STREAM)
                    .body(TenantContext.withTenant(sse, tenant, admittedStatus));
        }
        try {
            return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(toJson(result));
        } finally {
            TenantContext.clear();
        }
    }

    /** 解析入站租户并做 ACTIVE 准入；无租户头时回落 defaultTenant，并写 TenantContext。 */
    private String resolveTenant(Map<String, String> headers) {
        String tenant = tenantResolver.resolve(headers);
        if (tenant == null) {
            tenant = tenantConfig.defaultTenant();
        }
        InvocationContext invocation = InvocationContext.current();
        tenantLifecycleService.admit(tenant, invocation == null ? null : invocation.appId()); // fail-closed：SUSPENDED/ARCHIVED 租户与应用抛异常
        return tenant;
    }

    /** 从统一身份上下文取 appId，供前置准入的应用状态检查；无身份时返回 null（fail-open）。 */
    private String appOfCurrent() {
        var identity = io.yunxi.runtime.tenant.InvocationContext.current();
        return identity != null ? identity.appId() : null;
    }

    /** 把非流式 A2A 响应交给协议 SDK 序列化；已是 JSON 字符串的响应直接透传。 */
    private String toJson(Object value) {
        if (value instanceof String json) {
            return json;
        }
        try {
            return JsonUtil.toJson(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("failed to serialize a2a response", e);
        }
    }

    /** 把入站头 Map 转为 {@link HttpHeaders}，供转发透传。 */
    private HttpHeaders toHttpHeaders(Map<String, String> headers) {
        HttpHeaders result = new HttpHeaders();
        if (headers != null) {
            headers.forEach(result::add);
        }
        return result;
    }
}
