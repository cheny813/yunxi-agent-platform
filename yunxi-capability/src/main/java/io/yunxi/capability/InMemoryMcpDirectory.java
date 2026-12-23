package io.yunxi.capability;

import io.agentscope.core.tool.mcp.McpClientBuilder;
import io.agentscope.core.tool.mcp.McpClientWrapper;
import io.modelcontextprotocol.spec.McpSchema;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import reactor.core.publisher.Mono;

/**
 * 能力平面。默认 {@link McpDirectory}。产品平面中唯一接触 {@code McpClientBuilder} 的地方；使用已核实的 AgentScope-Java API：
 * {@code McpClientBuilder.create(name).stdioTransport(...).buildSync()} / {@code .sseTransport(url).buildSync()}。
 */
public class InMemoryMcpDirectory implements McpDirectory {

    /** 客户端初始化默认超时：与框架 {@code McpClientBuilder} 默认 30s 一致；5s 对本地冷启动 MCP 过紧会偶发初始化失败。 */
    public static final Duration DEFAULT_INITIALIZATION_TIMEOUT = Duration.ofSeconds(30);

    /** MCP 服务器定义表：key=服务器名称，value=声明式定义。 */
    private final Map<String, McpServerSpec> specs = new ConcurrentHashMap<>();

    /**
     * 跨 Agent 共享的真实 MCP 客户端连接。唯一持有连接所有权（负责真实 {@code close()} 与 S2 断线重建）；
     * {@link #buildClient} 返回的是非持有委托包装 {@link SharedMcpClientWrapper}，其 {@code close()} 为 no-op，
     * 规避框架 Toolkit 关闭生命周期级联误杀被多个 Agent 共用的连接（已核实框架关闭链路会级联关闭共享连接）。
     */
    private final Map<String, ReconnectingMcpClientWrapper> clientCache = new ConcurrentHashMap<>();

    /** 是否启用跨 Agent 共享连接：true 按 serverName 复用 clientCache，false 每次新建连接。 */
    private final boolean clientCacheEnabled;
    /** 注销定义时是否驱逐并关闭共享连接：true 表示「定义删除即连接删除」。 */
    private final boolean evictOnUnregister;
    /** 真实客户端构建函数：默认走 buildRaw（McpClientBuilder），测试可注入替身。 */
    private final java.util.function.Function<McpServerSpec, McpClientWrapper> rawClientFactory;

    /** 客户端初始化超时：构建真实 MCP 客户端时传给框架 {@code McpClientBuilder}。 */
    private final Duration initializationTimeout;

    /** 默认构造：启用共享连接缓存，注销时驱逐连接。 */
    public InMemoryMcpDirectory() {
        this(true, true);
    }

    /** 指定共享与驱逐开关的构造（真实客户端仍由 buildRaw 构建）。 */
    public InMemoryMcpDirectory(boolean clientCacheEnabled, boolean evictOnUnregister) {
        this(clientCacheEnabled, evictOnUnregister, DEFAULT_INITIALIZATION_TIMEOUT, null);
    }

    /** 指定共享与驱逐开关及初始化超时的构造。 */
    public InMemoryMcpDirectory(boolean clientCacheEnabled, boolean evictOnUnregister, Duration initializationTimeout) {
        this(clientCacheEnabled, evictOnUnregister, initializationTimeout, null);
    }

    /** 测试用构造：注入真实客户端构建函数，替换 {@code McpClientBuilder} 真连行为。 */
    public InMemoryMcpDirectory(
            boolean clientCacheEnabled,
            boolean evictOnUnregister,
            java.util.function.Function<McpServerSpec, McpClientWrapper> rawClientFactory) {
        this(clientCacheEnabled, evictOnUnregister, DEFAULT_INITIALIZATION_TIMEOUT, rawClientFactory);
    }

    /** 主构造：注入共享/驱逐开关、初始化超时与（可选）真实客户端构建函数。 */
    public InMemoryMcpDirectory(
            boolean clientCacheEnabled,
            boolean evictOnUnregister,
            Duration initializationTimeout,
            java.util.function.Function<McpServerSpec, McpClientWrapper> rawClientFactory) {
        this.clientCacheEnabled = clientCacheEnabled;
        this.evictOnUnregister = evictOnUnregister;
        this.initializationTimeout = initializationTimeout;
        this.rawClientFactory = rawClientFactory != null ? rawClientFactory : this::buildRaw;
    }

    /** 测试探针：当前生效的客户端初始化超时。 */
    Duration initializationTimeout() {
        return initializationTimeout;
    }

    /** 按名称写入（或覆盖）定义。 */
    @Override
    public void register(McpServerSpec spec) {
        specs.put(spec.name(), spec);
    }

    /** 按名称移除定义；共享连接下同步释放底层真实连接（"定义删除即连接删除"，避免泄漏）。 */
    @Override
    public void unregister(String name) {
        specs.remove(name);
        if (evictOnUnregister) {
            ReconnectingMcpClientWrapper removed = clientCache.remove(name);
            if (removed != null) {
                removed.close(); // 释放底层 STDIO 子进程 / SSE 连接
            }
        }
    }

    /** 按名称读取定义；不存在返回空。 */
    @Override
    public Optional<McpServerSpec> get(String name) {
        return Optional.ofNullable(specs.get(name));
    }

    /** 返回当前全部定义（不可变快照）。 */
    @Override
    public List<McpServerSpec> all() {
        return List.copyOf(specs.values());
    }

    /**
     * 返回该定义的客户端包装：默认每 serverName 复用一个真实连接并返回非持有委托包装；
     * clientCacheEnabled=false 时每次新建独立真实连接。
     */
    @Override
    public McpClientWrapper buildClient(McpServerSpec spec) {
        if (!clientCacheEnabled) {
            // clientCacheEnabled=false：每次新建真实连接（不共享）
            return new ReconnectingMcpClientWrapper(spec.name(), () -> rawClientFactory.apply(spec));
        }
        // 每 serverName 只建一个真实连接（computeIfAbsent 保证），返回非持有委托包装。
        // N 个 Agent 注册同一 MCP server 时共享同一底层连接，灭掉 N×S 连接爆炸。
        ReconnectingMcpClientWrapper real = clientCache.computeIfAbsent(
                spec.name(),
                k -> new ReconnectingMcpClientWrapper(spec.name(), () -> rawClientFactory.apply(spec)));
        return new SharedMcpClientWrapper(real);
    }

    /** 测试探针：当前缓存的真实连接数（验证跨 Agent 共享）。 */
    int clientCacheSize() {
        return clientCache.size();
    }

    /**
     * 探活：复用（或惰性创建）该 server 的共享连接包装做一次可达性判定，不新建第二条连接。
     * 定义不存在时返回 false。
     */
    @Override
    public boolean probe(String serverName) {
        McpServerSpec spec = specs.get(serverName);
        if (spec == null) {
            return false;
        }
        ReconnectingMcpClientWrapper real = clientCache.computeIfAbsent(
                serverName,
                k -> new ReconnectingMcpClientWrapper(serverName, () -> rawClientFactory.apply(spec)));
        return real.probeRecovery();
    }

    /** 用 AgentScope-Java 的 McpClientBuilder 按传输类型构建并初始化真实客户端（STDIO / SSE）。 */
    private McpClientWrapper buildRaw(McpServerSpec spec) {
        McpClientBuilder builder = McpClientBuilder.create(spec.name())
                .initializationTimeout(initializationTimeout);
        if (spec.transport() == McpServerSpec.Transport.STDIO) {
            List<String> args = spec.args() != null ? spec.args() : List.of();
            if (spec.env() != null && !spec.env().isEmpty()) {
                builder = builder.stdioTransport(spec.command(), args, spec.env());
            } else {
                builder = builder.stdioTransport(spec.command(), args.toArray(new String[0]));
            }
        } else {
            builder = builder.sseTransport(spec.url());
        }
        return builder.buildSync();
    }

    /**
     * 非持有委托包装：连接生命周期唯一归 {@link #clientCache}，本包装的 {@code close()} 为 no-op，
     * 规避框架 {@code Toolkit} 关闭生命周期级联误杀被多个 Agent 共享的连接
     * （已核实框架关闭链路：{@code Toolkit.closeMcpClients()} → {@code McpClientManager.removeMcpClient} → {@code wrapper.close()}）。
     * 其余初始化 / 工具调用 / 缓存查询全部委托给真实包装，对调用方透明（含 S2 重连重建）。
     */
    private static final class SharedMcpClientWrapper extends McpClientWrapper {

        /** 被委托的真实共享连接包装（连接所有权归外层 clientCache）。 */
        private final McpClientWrapper delegate;

        /** 以真实包装构造，客户端名取 delegate 的名称。 */
        SharedMcpClientWrapper(McpClientWrapper delegate) {
            super(delegate.getName());
            this.delegate = delegate;
        }

        /** 委托真实连接的初始化。 */
        @Override
        public Mono<Void> initialize() {
            return delegate.initialize();
        }

        /** 委托真实连接的工具列举。 */
        @Override
        public Mono<List<McpSchema.Tool>> listTools() {
            return delegate.listTools();
        }

        /** 委托真实连接的工具调用（无 meta）。 */
        @Override
        public Mono<McpSchema.CallToolResult> callTool(String toolName, Map<String, Object> arguments) {
            return delegate.callTool(toolName, arguments);
        }

        /** 委托真实连接的工具调用（带 meta）。 */
        @Override
        public Mono<McpSchema.CallToolResult> callTool(
                String toolName, Map<String, Object> arguments, Map<String, Object> meta) {
            return delegate.callTool(toolName, arguments, meta);
        }

        /** 委托真实连接的缓存工具查询。 */
        @Override
        public McpSchema.Tool getCachedTool(String toolName) {
            return delegate.getCachedTool(toolName);
        }

        /** 委托真实连接的初始化状态查询。 */
        @Override
        public boolean isInitialized() {
            return delegate.isInitialized();
        }

        /** 委托真实连接的 meta 透传开关查询。 */
        @Override
        public boolean isPropagateMeta() {
            return delegate.isPropagateMeta();
        }

        /** 委托真实连接的 meta 透传开关设置。 */
        @Override
        public void setPropagateMeta(boolean propagateMeta) {
            delegate.setPropagateMeta(propagateMeta);
        }

        @Override
        public void close() {
            // no-op：连接所有权归 clientCache，绝不由 toolkit 生命周期 / 注册失败误关
        }
    }
}
