package io.yunxi.app;

import io.agentscope.core.agui.registry.AguiAgentRegistry;
import io.agentscope.core.a2a.server.card.ConfigurableAgentCard;
import io.agentscope.core.a2a.server.transport.TransportProperties;
import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.core.model.ToolSchema;
import io.agentscope.harness.agent.HarnessAgent;
import io.agentscope.harness.agent.gateway.HarnessGateway;
import io.agentscope.spring.boot.admin.registry.AgentRegistry;
import io.yunxi.capability.McpDirectory;
import io.yunxi.definition.AgentSpec;
import org.a2aproject.sdk.spec.TransportProtocol;
import org.springframework.beans.factory.ObjectProvider;
import io.yunxi.app.mcp.MemoryCapabilityInvalidation;
import io.yunxi.app.shard.AgentShardResolver;
import io.yunxi.app.startup.StartupGate;
import io.yunxi.runtime.AgentConfigurer;
import io.yunxi.runtime.AgentDefinitionLoader;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.DependsOn;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

/**
 * 应用平面。Agent 布建器。把 AgentConfigurer 从配置中心构建出的 HarnessAgent 注册进框架协议层 registry，
 * 由框架 web starter 直接服务，yunxi 不重建任何协议语义：
 *
 * <ul>
 *   <li>AG-UI / 单 Agent 真相源：{@link AguiAgentRegistry}</li>
 *   <li>A2A：AgentScopeA2aServer 发布 AgentCard，由 A2aController 同端口路由</li>
 *   <li>admin 运维平面：框架 AgentRegistry（全局 Agent inventory 列示，经 {@code agentscope.admin.enabled} 开启）</li>
 * </ul>
 *
 * <p>Chat Completions 不在此注册（无独立 registry），运行时由 YunxiChatCompletionsController 经 AgentLookup 按 model 选取。</p>
 *
 * <p>admin 运维平面（agentscope-admin-spring-boot-starter）：框架 admin 已随远程发布可用。
 * yunxi 在此把构建出的 HarnessAgent 一并注册进框架 admin 的
 * {@code AgentRegistry}（沿用本布建器的单一真相源，不另建注册表），供 {@code /actuator/agentscope-agents}
 * 等只读盘点端点列示全局 agent inventory。admin 关闭（{@code agentscope.admin.enabled=false}）时该 Bean
 * 不存在，经 {@code ObjectProvider#ifAvailable} 安全跳过，不破坏启动。</p>
 */
@Component
@DependsOn("agentDefinitionLoader")
public class AgentProvisioner {

    /** 定义加载器：从共享配置中心读取全部 AgentSpec。 */
    private final AgentDefinitionLoader agentDefinitionLoader;
    /** Agent 构建器：把 AgentSpec 装配为 HarnessAgent。 */
    private final AgentConfigurer agentConfigurer;
    /** 框架 AG-UI / 单 Agent 真相源注册表。 */
    private final AguiAgentRegistry aguiAgentRegistry;
    /** yunxi 自管 A2A server 索引。 */
    private final A2aServerRegistry a2aServerRegistry;
    /** 框架 Harness 网关：runStream 执行入口。 */
    private final HarnessGateway harnessGateway;
    /** 统一执行内核：A2A Runner 委托它驱动 Agent，不再取裸 delegate。 */
    private final io.yunxi.runtime.AgentExecutor agentExecutor;
    /** A2A 执行期身份解析器：在框架 executor 线程从入站 headers 重建完整身份。 */
    private final A2aIdentityResolver a2aIdentityResolver;
    /** A2A 共享执行池：应用级生命周期，避免每个 Agent server 自建无界池泄漏。 */
    private final A2aExecutorProvider a2aExecutorProvider;
    /** 协议无关中间件列表：由 AgentConfigurer 装配进 Agent。 */
    private final List<MiddlewareBase> middlewares;
    /** 框架 admin AgentRegistry 提供者：可选，缺失时跳过。 */
    private final ObjectProvider<AgentRegistry> agentRegistryProvider;

    /** A2A AgentCard 对外主机。 */
    private final String a2aHost;
    /** A2A AgentCard 对外端口。 */
    private final int a2aPort;
    /** A2A 路径前缀。 */
    private final String a2aPathPrefix;
    /** 跨实例启动闸门：leader 标记。 */
    private final StartupGate startupGate;
    /** 分片归属解析器：每实例仅构建自身归属 Agent。 */
    private final AgentShardResolver shardResolver;
    /** MCP 目录：探活待恢复的 MCP 服务器。 */
    private final McpDirectory mcpDirectory;
    /** 跨实例事件总线（可选）：用于 MCP 恢复/定义变更时广播，让所有实例同时重新布建。 */
    private final ObjectProvider<io.yunxi.fabric.CrossInstanceEventBus> eventBusProvider;
    /** 能力真值刷新时对既有长期记忆执行确定性失效。 */
    private final MemoryCapabilityInvalidation memoryCapabilityInvalidation;
    /** MCP 恢复事件订阅句柄，应用关闭时释放，避免总线持有已销毁 bean。 */
    private volatile reactor.core.Disposable rebuildEventSubscription;
    /** Agent 删除事件订阅句柄，应用关闭时释放。 */
    private volatile reactor.core.Disposable agentRemovedSubscription;
    /** MCP 目录变更事件订阅句柄，应用关闭时释放。 */
    private volatile reactor.core.Disposable catalogChangedSubscription;

    /** 构建期 MCP 注册失败的待换装登记（agentId → 定义快照与失败服务器集合）。 */
    private final Map<String, PendingRebuild> pendingRebuilds = new ConcurrentHashMap<>();

    /** 本实例绑定的主 Agent（首个注册的分片 Agent），换装后需重新绑定网关 main agent。 */
    private volatile String mainAgentId;

    /** 布建与重建日志入口。 */
    private static final Logger log = LoggerFactory.getLogger(AgentProvisioner.class);

    /** 完整构造器：含跨实例事件总线与全部依赖，生产与测试装配使用同一入口。 */
    @org.springframework.beans.factory.annotation.Autowired
    public AgentProvisioner(
            AgentDefinitionLoader agentDefinitionLoader,
            AgentConfigurer agentConfigurer,
            AguiAgentRegistry aguiAgentRegistry,
            A2aServerRegistry a2aServerRegistry,
            HarnessGateway harnessGateway,
            io.yunxi.runtime.AgentExecutor agentExecutor,
            A2aIdentityResolver a2aIdentityResolver,
            A2aExecutorProvider a2aExecutorProvider,
            List<MiddlewareBase> middlewares,
            ObjectProvider<AgentRegistry> agentRegistryProvider,
            StartupGate startupGate,
            AgentShardResolver shardResolver,
            McpDirectory mcpDirectory,
            @Value("${yunxi.a2a.host:localhost}") String a2aHost,
            @Value("${yunxi.a2a.port:8080}") int a2aPort,
            @Value("${yunxi.a2a.path-prefix:/a2a}") String a2aPathPrefix,
            ObjectProvider<io.yunxi.fabric.CrossInstanceEventBus> eventBusProvider,
            MemoryCapabilityInvalidation memoryCapabilityInvalidation) {
        this.agentExecutor = agentExecutor;
        this.a2aIdentityResolver = a2aIdentityResolver;
        this.a2aExecutorProvider = a2aExecutorProvider;
        this.eventBusProvider = eventBusProvider;
        this.memoryCapabilityInvalidation = memoryCapabilityInvalidation;
        this.agentDefinitionLoader = agentDefinitionLoader;
        this.agentConfigurer = agentConfigurer;
        this.aguiAgentRegistry = aguiAgentRegistry;
        this.a2aServerRegistry = a2aServerRegistry;
        this.harnessGateway = harnessGateway;
        this.middlewares = middlewares;
        this.agentRegistryProvider = agentRegistryProvider;
        this.startupGate = startupGate;
        this.shardResolver = shardResolver;
        this.mcpDirectory = mcpDirectory;
        this.a2aHost = a2aHost;
        this.a2aPort = a2aPort;
        this.a2aPathPrefix = a2aPathPrefix;
    }

    /**
     * 上下文刷新后遍历全部 AgentSpec：并行构建 HarnessAgent（configure 无共享可变状态——每 spec 独立
     * Toolkit / McpClientBuilder 实例，McpDirectory#buildClient 经线程安全 ConcurrentHashMap 共享连接），
     * 再串行注册进 AG-UI、A2A 与网关 runStream 三处真相源（避免多实例并发注册竞态、保持 main-agent 绑定顺序幂等）。
     * 任一构建失败即 fail-fast：不注册任何 Agent，抛异常终止启动（并行构建 HarnessAgent、串行注册三处真相源，降低启动期资源竞争与构建风暴）。
     *
     * <p>与删除/重建路径共用实例 monitor，避免布建期间到达的删除事件先注销后被注册写回。</p>
     */
    @EventListener(ContextRefreshedEvent.class)
    public synchronized void provision() {
        boolean leader = startupGate.tryAcquire();
        if (!leader) {
            // 未取得 leader 资格：不再整体跳过，每实例按 owns 过滤构建自身分片，不依赖 leader 预热。
            // StartupGate 保留作 leader 标记，可扩展全局设施初始化（控制面 instrument / registry 注册只需一次）。
            log.warn("AgentProvisioner：未取得启动 leader 资格，仍按分片构建自身归属 Agent（不依赖 leader 预热）");
        }
        try {
            if (leader) {
                // 预留：leader 初始化全局设施（控制面 instrument 由框架在 AguiAgentRegistry 注册时处理；当前无显式全局步骤）
            }
            doProvision();
        } finally {
            if (leader) {
                startupGate.release();
            }
        }
    }

    /** 并行构建全部 AgentSpec，再串行注册本实例归属的 Agent 并绑定主 Agent；构建失败即 fail-fast。 */
    private void doProvision() {
        List<AgentSpec> specs = List.copyOf(agentDefinitionLoader.loadAllSpecs());
        if (specs.isEmpty()) {
            log.warn("AgentProvisioner：未发现任何 AgentSpec，跳过布建");
            return;
        }
        int parallelism = Math.min(specs.size(), 8);
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(parallelism);
        executor.setMaxPoolSize(parallelism);
        executor.setThreadNamePrefix("agent-provision-");
        executor.initialize();
        record ProvisionedBuild(String agentId, AgentSpec spec, AgentConfigurer.ProvisionedAgent provisioned) {}
        List<ProvisionedBuild> built = new ArrayList<>(specs.size());
        List<Throwable> errors = new ArrayList<>();
        try {
            List<Future<ProvisionedBuild>> futures = specs.stream()
                    .map(spec -> executor.submit(() -> {
                        AgentConfigurer.ProvisionedAgent provisioned = agentConfigurer.configureDetailed(spec);
                        return new ProvisionedBuild(spec.identity().agentId(), spec, provisioned);
                    }))
                    .collect(Collectors.toList());
            for (Future<ProvisionedBuild> future : futures) {
                try {
                    built.add(future.get());
                } catch (ExecutionException e) {
                    errors.add(e.getCause() != null ? e.getCause() : e);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    errors.add(e);
                }
            }
        } finally {
            executor.shutdown();
        }
        if (!errors.isEmpty()) {
            throw new IllegalStateException(
                    "AgentProvisioner：并行构建失败 " + errors.size() + " 个 Agent，终止布建", errors.get(0));
        }
        boolean first = true;
        for (ProvisionedBuild entry : built) {
            if (!shardResolver.owns(entry.agentId())) {
                // 非本实例分片：跳过本地注册，由转发层承接（每实例仅构建自身分片）。
                continue;
            }
            registerAll(entry.agentId(), entry.provisioned().agent());
            refreshCapabilityTruth(entry.agentId(), entry.provisioned().agent());
            if (!entry.provisioned().failedMcpServers().isEmpty()) {
                // 构建期 MCP 不可达：登记待换装，目标恢复可达后整体重建实例（probeAndRebuild 调度）。
                pendingRebuilds.put(entry.agentId(), new PendingRebuild(
                        entry.spec(), Set.copyOf(entry.provisioned().failedMcpServers())));
            }
            if (first) {
                mainAgentId = entry.agentId();
                harnessGateway.bindMainAgent(entry.provisioned().agent());
                first = false;
            }
        }
    }

    /** 构建期 MCP 注册失败的待换装登记（agentId → 定义快照与失败服务器集合）。 */
    private record PendingRebuild(AgentSpec spec, Set<String> failedServers) {}

    /**
     * 恢复探测调度入口（由 McpRecoveryScheduler 定时调用）：对每个待换装登记中的构建期失败服务器探活，
     * 任一恢复可达即触发该 Agent 实例换装——经 AgentConfigurer 整体重建（工具装载与权限上下文派生
     * 同源同刻换装，不引入增量补规则的第二个真相时刻），并替换四处注册真相源。换装后按重建结果刷新登记：
     * 仍失败的服务器保留待下轮，全部恢复则移除。换装失败保留登记下轮重试。
     */
    public synchronized void probeAndRebuild() {
        if (pendingRebuilds.isEmpty()) {
            return;
        }
        for (Map.Entry<String, PendingRebuild> entry : pendingRebuilds.entrySet()) {
            boolean recovered = entry.getValue().failedServers().stream().anyMatch(mcpDirectory::probe);
            if (recovered) {
                // 事件驱动广播：不再只重建发现恢复的本实例，而是通知所有实例一起重新布建，
                // 避免各实例 pending 表不一致导致同一 agent 在不同实例行为分叉。
                boolean broadcast = publishRebuildEvent(entry.getKey());
                if (!broadcast) {
                    // fail-open 降级：总线不可用时本实例精确重建，同样以 ConfigCenter 最新 spec 为真相，
                    // 不回退到 pending 表里的过期快照——彻底统一两条路径的真相源。
                    reprovisionSingleAgent(entry.getKey());
                }
            }
        }
    }

    /**
     * 发布 MCP 恢复广播。
     *
     * @return true 表示广播已发出（本实例也会收到，无需再本地重建）；false 表示总线不可用，调用方须本地兜底。
     */
    private boolean publishRebuildEvent(String agentId) {
        if (eventBusProvider == null) {
            return false;
        }
        io.yunxi.fabric.CrossInstanceEventBus bus = eventBusProvider.getIfAvailable();
        if (bus == null) {
            return false;
        }
        bus.publish(io.yunxi.fabric.CrossInstanceEvent.of(
                io.yunxi.fabric.CrossInstanceEventType.MCP_RECOVERED,
                Map.of("agentId", agentId),
                null));
        log.info("MCP 恢复广播已发布：agent={}", agentId);
        return true;
    }

    /** 启动时订阅总线：MCP 恢复事件到达后所有实例一起重新布建（不经 Spring 应用事件，避免双通道重复）。 */
    @jakarta.annotation.PostConstruct
    public void subscribeRebuildEvents() {
        if (eventBusProvider == null) {
            return;
        }
        io.yunxi.fabric.CrossInstanceEventBus bus = eventBusProvider.getIfAvailable();
        if (bus == null) {
            return;
        }
        rebuildEventSubscription = bus.subscribe(
                io.yunxi.fabric.CrossInstanceEventType.MCP_RECOVERED, this::onMcpRecovered);
        agentRemovedSubscription = bus.subscribe(
                io.yunxi.fabric.CrossInstanceEventType.AGENT_REMOVED, this::onAgentRemoved);
        catalogChangedSubscription = bus.subscribe(
                io.yunxi.fabric.CrossInstanceEventType.AGENT_CAPABILITY_CHANGED, this::onAgentCapabilityChanged);
        log.info("已订阅 MCP 恢复 / Agent 能力变更 / Agent 删除跨实例广播");
    }

    /** 应用关闭时释放事件订阅，避免总线继续持有本实例回调。 */
    @jakarta.annotation.PreDestroy
    public void unsubscribeRebuildEvents() {
        reactor.core.Disposable subscription = rebuildEventSubscription;
        if (subscription != null) {
            subscription.dispose();
        }
        reactor.core.Disposable removedSubscription = agentRemovedSubscription;
        if (removedSubscription != null) {
            removedSubscription.dispose();
        }
        reactor.core.Disposable catalogSubscription = catalogChangedSubscription;
        if (catalogSubscription != null) {
            catalogSubscription.dispose();
        }
    }

    /**
     * 按 agentId 精确重建单个 Agent（跨实例事件驱动的快路径）。
     *
     * <p>真相源是 ConfigCenter 的最新 AgentSpec（非各实例的 pending 表），因此不依赖 pending 对齐；
     * 只构建并重注册目标 Agent，框架 {@code registerAgent} 按 ID 覆盖（HarnessGateway 原生能力）。
     * 非本实例分片或定义不存在时 no-op（由 owner 实例处理）。
     *
     * @param agentId 事件载荷携带的目标 Agent ID
     */
    public synchronized void reprovisionSingleAgent(String agentId) {
        java.util.Optional<AgentSpec> specOpt = agentDefinitionLoader.loadSpec(agentId);
        if (specOpt.isEmpty()) {
            log.warn("精确重建跳过：配置中心无 AgentSpec agent={}", agentId);
            return;
        }
        if (!shardResolver.owns(agentId)) {
            log.debug("精确重建跳过：非本实例分片 agent={}", agentId);
            return;
        }
        try {
            AgentConfigurer.ProvisionedAgent provisioned = agentConfigurer.configureDetailed(specOpt.get());
            registerAll(agentId, provisioned.agent());
            refreshCapabilityTruth(agentId, provisioned.agent());
            // 主 Agent 重建时同步更新主绑定，避免 mainAgentId 指向已替换的旧实例。
            if (agentId.equals(mainAgentId)) {
                harnessGateway.bindMainAgent(provisioned.agent());
            }
            // 已缓存的 A2A server 持有旧 Agent 引用，驱逐后经工厂基于新实例惰性重建。
            a2aServerRegistry.evict(agentId);
            if (!provisioned.failedMcpServers().isEmpty()) {
                pendingRebuilds.put(agentId, new PendingRebuild(
                        specOpt.get(), Set.copyOf(provisioned.failedMcpServers())));
            } else {
                pendingRebuilds.remove(agentId);
            }
            log.info("Agent 精确重建完成：agent={}", agentId);
        } catch (RuntimeException e) {
            log.warn("Agent 精确重建失败：agent={}，保留现有实例", agentId, e);
        }
    }

    /** 以构建终态工具箱为能力真值，失效既有长期记忆中与当前工具集冲突的过期结论。 */
    private void refreshCapabilityTruth(String agentId, HarnessAgent agent) {
        if (agent == null || agent.getToolkit() == null) {
            return;
        }
        Set<String> equippedToolNames = agent.getToolkit().getToolSchemas().stream()
                .map(ToolSchema::getName)
                .collect(Collectors.toSet());
        try {
            memoryCapabilityInvalidation.invalidate(agentId, equippedToolNames);
        } catch (RuntimeException e) {
            log.warn("能力真值刷新记忆失效失败：agent={} err={}", agentId, e.getMessage());
        }
    }

    /**
     * 处理 Agent 删除广播：只对这一个 agentId 做定点注销，不重建其它 Agent、不打断在途会话。
     *
     * <p>注销范围：AG-UI / A2A / admin 三处（框架均提供 unregister/evict）；
     * {@code HarnessGateway} 仅有按 ID 覆盖的 {@code registerAgent}、无 unregister/clear（框架硬边界），
     * 已删 Agent 在该网关的残留由执行期 {@code DefaultExecutionFacade} 的定义存在性校验兜底。</p>
     *
     * <p>与重建路径共用实例 monitor，避免删除与重建交错导致已删 Agent 复活。</p>
     */
    public synchronized void onAgentRemoved(io.yunxi.fabric.CrossInstanceEvent event) {
        if (event.getType() != io.yunxi.fabric.CrossInstanceEventType.AGENT_REMOVED) {
            return;
        }
        Object payload = event.getPayload() == null ? null : event.getPayload().get("agentId");
        if (!(payload instanceof String agentId) || agentId.isBlank()) {
            log.warn("Agent 删除事件缺少 agentId，跳过定点注销");
            return;
        }
        if (!shardResolver.owns(agentId)) {
            return; // 非本实例分片：由 owner 实例注销
        }
        try {
            aguiAgentRegistry.unregister(agentId);
        } catch (RuntimeException e) {
            log.warn("AG-UI 注销失败：agent={} err={}", agentId, e.getMessage());
        }
        a2aServerRegistry.evict(agentId);
        agentRegistryProvider.ifAvailable(reg -> {
            try {
                reg.unregister(agentId);
            } catch (RuntimeException e) {
                log.warn("admin 注销失败：agent={} err={}", agentId, e.getMessage());
            }
        });
        pendingRebuilds.remove(agentId);
        if (agentId.equals(mainAgentId)) {
            mainAgentId = null;
        }
        log.info("Agent 定点注销完成：agent={}", agentId);
    }

    /** 处理 MCP 恢复广播：所有实例收到后重新布建受影响 Agent（以 ConfigCenter 最新定义为真相）。 */
    public void onMcpRecovered(io.yunxi.fabric.CrossInstanceEvent event) {
        if (event.getType() != io.yunxi.fabric.CrossInstanceEventType.MCP_RECOVERED) {
            return;
        }
        Object agentIdObj = event.getPayload() == null ? null : event.getPayload().get("agentId");
        if (!(agentIdObj instanceof String agentId) || agentId.isBlank()) {
            return;
        }
        try {
            // 精确重建：只处理事件携带的 agentId，真相源是 ConfigCenter 最新定义（非各实例 pending 表）。
            reprovisionSingleAgent(agentId);
        } catch (Exception e) {
            log.warn("MCP 恢复广播处理失败：agent={}，本轮跳过", agentId, e);
        }
    }

    /**
     * 处理 Agent 能力或权限变更广播：重新布建目标 Agent，使其能力真值与长期记忆治理提示词同步刷新。
     *
     * <p>与 {@link #onMcpRecovered} 共用精确重建路径；事件只携带 agentId，真相源仍是 ConfigCenter 最新定义。</p>
     */
    public void onAgentCapabilityChanged(io.yunxi.fabric.CrossInstanceEvent event) {
        if (event.getType() != io.yunxi.fabric.CrossInstanceEventType.AGENT_CAPABILITY_CHANGED) {
            return;
        }
        Object agentIdObj = event.getPayload() == null ? null : event.getPayload().get("agentId");
        if (!(agentIdObj instanceof String agentId) || agentId.isBlank()) {
            log.warn("Agent 能力变更事件缺少 agentId，跳过能力真值刷新");
            return;
        }
        try {
            reprovisionSingleAgent(agentId);
        } catch (Exception e) {
            log.warn("Agent 能力变更广播处理失败：agent={}，本轮跳过", agentId, e);
        }
    }

    /**
     * 串行注册：四处共享真相源（AG-UI / A2A / 网关 runStream / admin AgentRegistry），保持注册顺序幂等。
     * AG-UI 经框架原生 registerFactory 捕获已为网关 eager 构建的同一实例（不每请求重建，不分裂单实例真相源）；
     * A2A 经 yunxi 自管 registerFactory（首个 A2A 请求才惰性拉起 server）；网关/admin 仍 eager 构建。
     */
    private void registerAll(String agentId, HarnessAgent agent) {
        // AG-UI / 单 Agent 真相源：经框架原生 registerFactory 注册（捕获同一 eager 实例，不每请求重建），框架 AG-UI 协议层服务端由此取 Agent。
        aguiAgentRegistry.registerFactory(agentId, () -> agent);
        // A2A 协议层：经 yunxi 自管 registerFactory 惰性注册（首个 A2A 请求才 buildA2aServer 拉起 server），由 A2aController 同端口路由。
        a2aServerRegistry.registerFactory(agentId, () -> buildA2aServer(agentId, agent));
        // 网关 runStream 真相源：web / Chat Completions 统一经 HarnessGateway#runStream 驱动 Agent。
        harnessGateway.registerAgent(agentId, agent);
        // admin 运维平面：注册进框架 AgentRegistry，供 /actuator/agentscope-agents 等只读盘点端点列示全局 agent inventory。
        // admin 关闭（agentscope.admin.enabled=false）时该 Bean 不存在，ObjectProvider#ifAvailable 安全跳过，不破坏启动。
        agentRegistryProvider.ifAvailable(reg -> reg.register(agent));
    }

    /** 为指定 Agent 构建框架 A2A server（含 AgentCard 与 JSON-RPC 传输），并标记为就绪。 */
    private YunxiA2aServer buildA2aServer(String agentId, HarnessAgent agent) {
        ConfigurableAgentCard card = new ConfigurableAgentCard.Builder()
                .name(agentId)
                .description(agent.getName())
                .url("http://" + a2aHost + ":" + a2aPort + a2aPathPrefix + "/" + agentId)
                .version("1.0.0")
                .build();
        TransportProperties transport = TransportProperties.builder(TransportProtocol.JSONRPC.asString())
                .host(a2aHost)
                .port(a2aPort)
                .path(a2aPathPrefix + "/" + agentId)
                .build();
        YunxiA2aServer server = new YunxiA2aServer(
                new KernelBackedA2aAgentRunner(agentId, agent.getName(), agent.getName(), agentExecutor),
                card, transport, a2aIdentityResolver, a2aExecutorProvider.executor(), List.of());
        server.postEndpointReady();
        return server;
    }
}
