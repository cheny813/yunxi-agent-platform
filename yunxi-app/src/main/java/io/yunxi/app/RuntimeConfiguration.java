package io.yunxi.app;

import io.agentscope.core.agui.registry.AguiAgentRegistry;
import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.core.skill.repository.ClasspathSkillRepository;
import io.yunxi.app.admin.ApplicationCredentialAdminController;
import io.yunxi.capability.ConfigurableModelRoutingPolicy;
import io.yunxi.capability.ModelProperties;
import io.yunxi.capability.InMemoryMcpDirectory;
import io.yunxi.capability.ModelRoutingPolicy;
import io.yunxi.capability.McpDirectory;
import io.yunxi.capability.RoutedModel;
import io.yunxi.capability.FineRankingScorer;
import io.yunxi.capability.ModelResolver;
import io.yunxi.capability.RuleBasedFineRankingScorer;
import io.yunxi.capability.SystemOneFineRankingScorer;
import io.yunxi.capability.Telev1FineRankingScorer;
import io.agentscope.extensions.judge.jev.JevClient;
import io.yunxi.config.ConfigCenter;
import io.yunxi.config.ConfigRevisionGate;
import io.yunxi.config.InMemoryConfigCenter;
import io.yunxi.definition.AgentSpecValidator;
import io.yunxi.definition.DefaultAgentSpecValidator;
import io.yunxi.fabric.InMemoryDistributedRuntimeConfig;
import io.yunxi.fabric.CrossInstanceEventBus;
import io.yunxi.fabric.InProcessMessageBus;
import io.yunxi.fabric.RedisDistributedRuntimeConfig;
import io.yunxi.fabric.RedisMessageBus;
import io.yunxi.fabric.RedisSessionTurnGate;
import io.yunxi.ingress.A2uiStreamProcessor;
import io.yunxi.ingress.ConversationController;
import io.yunxi.ingress.IngressGateway;
import io.yunxi.ingress.MacroDslStreamProcessor;
import io.yunxi.ingress.ProtocolAdapter;
import io.yunxi.ingress.WebProtocolAdapter;
import io.yunxi.app.mcp.McpNacosProperties;
import io.yunxi.app.config.ConfigCenterPostgresProperties;
import io.yunxi.app.config.IdentityProperties;
import io.yunxi.app.config.JdbcBackedConfigCenter;
import io.yunxi.app.config.ModelCatalogRegistryBridge;
import io.yunxi.app.config.ModelCatalogSeeder;
import io.yunxi.app.config.ModelCatalogSnapshot;
import io.yunxi.app.config.ModelCatalogTenantModelResolver;
import io.yunxi.app.config.ResilienceProperties;
import io.yunxi.app.config.ResilienceThresholdsManager;
import io.yunxi.app.config.ModelRoutingSnapshot;
import io.yunxi.runtime.tenant.HeaderIdentityResolver;
import io.yunxi.runtime.tenant.JwtIdentityResolver;
import io.yunxi.runtime.tenant.TenantIdentityResolver;
import io.yunxi.app.config.TenantProperties;
import io.yunxi.app.shard.AgentShardResolver;
import io.yunxi.app.shard.AgentForwardingRouter;
import io.yunxi.app.shard.AllOwnsShardResolver;
import io.yunxi.ingress.ShardForwarder;
import io.yunxi.app.tenant.TenantQuotaMiddleware;
import io.yunxi.app.billing.UsageLedgerMiddleware;
import io.yunxi.app.billing.UsageLedgerStore;
import io.yunxi.app.identity.CallIdentityObservationMiddleware;
import io.yunxi.app.identity.IdentityCatalogStore;
import io.yunxi.app.billing.BillingStore;
import io.yunxi.app.billing.PriceService;
import io.yunxi.app.billing.BillService;
import io.yunxi.runtime.tenant.HeaderTenantResolver;
import io.yunxi.runtime.tenant.TenantConfig;
import io.yunxi.runtime.tenant.TenantLifecycleService;
import io.yunxi.runtime.tenant.TenantResolver;
import io.yunxi.runtime.IngressGate;
import io.yunxi.runtime.TenantAccessGuard;
import io.yunxi.runtime.TenantAgentAllocationService;
import io.yunxi.intelligence.IntentEngine;
import io.yunxi.intelligence.IntentEngineConfiguration;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.yunxi.observability.AuditSink;
import io.yunxi.observability.InMemoryAuditSink;
import io.yunxi.observability.MetricRegistry;
import io.yunxi.observability.MicrometerMetricRegistry;
import io.yunxi.observability.TraceStore;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.yunxi.app.observability.TraceStoreSpanProcessor;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import io.agentscope.spring.boot.agui.common.AguiProperties;
import org.springframework.data.redis.core.StringRedisTemplate;
import io.agentscope.harness.agent.filesystem.remote.store.BaseStore;
import io.yunxi.runtime.AgentBuildContributor;
import io.yunxi.runtime.AgentConfigurer;
import io.yunxi.runtime.MemoryProperties;
import io.yunxi.runtime.rag.RagToolRegistrar;
import io.yunxi.runtime.AgentDefinitionLoader;
import io.yunxi.runtime.AgentLookup;
import io.yunxi.runtime.DefaultExecutionFacade;
import io.yunxi.runtime.DistributedRuntimeConfig;
import io.yunxi.runtime.ExecutionFacade;
import io.agentscope.core.model.ModelRegistry;
import io.yunxi.runtime.ModelFactory;
import io.yunxi.runtime.AgentSpecPublishGate;
import io.yunxi.runtime.CustomAgentCatalog;
import io.yunxi.runtime.MuseToolRegistrar;
import io.yunxi.runtime.ProtocolUserIdResolver;
import io.agentscope.harness.agent.gateway.HarnessGateway;
import io.agentscope.harness.agent.gateway.SessionTurnGate;
import io.yunxi.app.im.YunxiChannelRuntimeContextResolver;
import io.yunxi.runtime.middleware.ChatAuditMiddleware;
import io.yunxi.runtime.middleware.HitlMiddleware;
import io.yunxi.runtime.middleware.IntentSignalMiddleware;
import io.agentscope.core.tracing.OtelTracingMiddleware;
import io.yunxi.runtime.middleware.InvocationMetricsMiddleware;
import io.yunxi.runtime.middleware.ResilienceMiddleware;
import io.yunxi.runtime.middleware.ResilienceThresholds;
import io.yunxi.runtime.middleware.SessionToolGroupActivationMiddleware;
import io.yunxi.runtime.middleware.SessionToolGroupRegistry;
import io.yunxi.runtime.permission.PermissionTemplateResolver;
import io.yunxi.app.startup.NoOpStartupGate;
import io.yunxi.app.startup.RedisStartupGate;
import io.yunxi.app.startup.StartupGate;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import com.alibaba.nacos.api.NacosFactory;
import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.api.naming.NamingService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/**
 * 应用平面。运行时核心装配。这里是整个目标架构装配图的唯一汇聚点：
 * 所有平面（定义 / 配置 / 可观测 / 能力 / 运行时 / 入口 / 织面）的默认实现在此被装配为 Spring Bean，
 * 并由 {@link AgentConfigurer} 这个唯一运行时装配点统一构建 Agent。
 *
 * <p>Agent 定义全走 {@link ConfigCenter}（统一真相源，支持运行时热加载）；装配后的 Agent 注册进 AgentScope-Java
 * 框架协议层 {@link AguiAgentRegistry}（进程内单例 Agent 真相源），经 {@link AgentLookup} 供执行门面与各协议读取，
 * yunxi 不维护第二份 Agent 注册表。</p>
 *
 * <p>本配置只承接默认（内存 / 单机）实现；生产形态下的 Redis 后端、真实模型工厂等通过覆盖对应 Bean 注入。</p>
 */
@Configuration
@Import({IntentEngineConfiguration.class})
@EnableScheduling
@EnableConfigurationProperties({ModelProperties.class, McpNacosProperties.class, MemoryProperties.class, ConfigCenterPostgresProperties.class, IdentityProperties.class, TenantProperties.class, ResilienceProperties.class})
public class RuntimeConfiguration {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(RuntimeConfiguration.class);

    /**
     * 配置中心单一接线点：按 {@code yunxi.config.backend} 选择实现，保证全局唯一 ConfigCenter Bean。
     *
     * <p><b>生产只有一个真相源：PostgreSQL</b>。配置项 {@code yunxi.config.backend} 显式传
     * nacos/memory/mysql 会 fail-fast，装配路径无条件走 PostgreSQL，避免出现多个 ConfigCenter 实现
     * 导致定义与租户状态双份真相。进程内实现仅测试代码直接 new，不在生产装配路径上。
     *
     * <p>失效广播经 {@link CrossInstanceEventBus} 扇出：cluster 走 Redis，standalone 走进程内传输；
     * 裸上下文装配未提供事件门面时跳过。
     */
    /**
     * ConfigCenter 与审计共享的 PostgreSQL 连接池；@Primary 使按类型注入的既有消费方
     * （如 JdbcJevDecisionWriter）在 skillStoreDataSource 也启用时仍能确定目标。
     */
    @Bean
    @org.springframework.context.annotation.Primary
    public javax.sql.DataSource configCenterDataSource(ConfigCenterPostgresProperties postgresProps) {
        if (postgresProps.getJdbcUrl() == null || postgresProps.getJdbcUrl().isBlank()) {
            throw new IllegalStateException(
                    "未配置 POSTGRES_JDBC_URL：ConfigCenter 无法连接 PostgreSQL 权威库");
        }
        return new com.zaxxer.hikari.HikariDataSource(configCenterHikariConfig(postgresProps));
    }

    /**
     * 连接池参数装配：最大连接数与最小空闲数均经 {@code yunxi.config.postgres.*} 属性配置
     * （默认 max=4 / minIdle=1）；空闲池自动收缩到 minIdle，避免多 Spring 上下文场景的连接常驻叠加。
     */
    com.zaxxer.hikari.HikariConfig configCenterHikariConfig(ConfigCenterPostgresProperties postgresProps) {
        com.zaxxer.hikari.HikariConfig hikari = new com.zaxxer.hikari.HikariConfig();
        hikari.setJdbcUrl(postgresProps.getJdbcUrl());
        hikari.setUsername(postgresProps.getJdbcUser());
        hikari.setPassword(postgresProps.getJdbcPassword());
        hikari.setDriverClassName("org.postgresql.Driver");
        hikari.setPoolName("yunxi-config-center-pool");
        hikari.setMaximumPoolSize(postgresProps.getMaximumPoolSize());
        hikari.setMinimumIdle(postgresProps.getMinimumIdle());
        return hikari;
    }

    /**
     * 配置中心 bean：按 {@code yunxi.config.backend} 选择实现（当前仅 postgres）。
     * 生产实现读 PostgreSQL 并维护本实例内存镜像，写后经事件总线广播失效；总线不可达时 fail-open。
     */
    @Bean
    public ConfigCenter configCenter(
            @Value("${yunxi.config.backend:postgres}") String backend,
            ConfigCenterPostgresProperties postgresProps,
            javax.sql.DataSource configCenterDataSource,
            ObjectProvider<CrossInstanceEventBus> eventBusProvider,
            ConfigRevisionGate revisionGate) {
        String mode = backend == null ? "postgres" : backend.trim().toLowerCase();
        if (!"postgres".equals(mode)) {
            throw new IllegalStateException(
                    "yunxi.config.backend 只支持 postgres（唯一真相源），收到=" + backend);
        }
        CrossInstanceEventBus bus = eventBusProvider.getIfAvailable();
        JdbcBackedConfigCenter center = new JdbcBackedConfigCenter(
                configCenterDataSource, bus, postgresProps.getTablePrefix(), revisionGate);
        // 订阅失效广播：从共享库重读镜像（最终一致）；standalone 经进程内事件门面同样订阅。
        center.subscribeInvalidation();
        log.info("[ConfigCenter] 已装配 PostgreSQL 唯一真相源：table={} 失效广播={}",
                postgresProps.getTablePrefix() + "config",
                bus != null ? "启用" : "无事件总线（裸上下文装配）");
        return center;
    }

    /** 内置技能的框架只读仓库：与 Agent 构建使用同一 classpath 资源，供管理端列出内置技能。 */
    @Bean
    public ClasspathSkillRepository builtinSkillRepository() throws java.io.IOException {
        return new ClasspathSkillRepository("builtin-skills");
    }

    /**
     * 模型目录首启播种：ConfigCenter 目录为空时把 models.yml 目录段写入共享真相源（升级兼容），
     * 库中已有条目时忽略 yml（管理端成为唯一维护入口）。随 ConfigCenter 装配立即执行一次。
     */
    @Bean
    public ModelCatalogSeeder modelCatalogSeeder(ConfigCenter configCenter, ModelProperties modelProperties) {
        ModelCatalogSeeder seeder = new ModelCatalogSeeder(configCenter, modelProperties);
        seeder.seedIfNeeded();
        return seeder;
    }

    /**
     * 模型目录运行时快照：构造期装载一次，读路径零触达 ConfigCenter；失效广播驱动重载，
     * 失败 WARN 沿用旧快照。供模型翻译层与逐调用路由消费。
     */
    @Bean
    public ModelCatalogSnapshot modelCatalogSnapshot(
            ConfigCenter configCenter, ObjectProvider<CrossInstanceEventBus> eventBusProvider) {
        return new ModelCatalogSnapshot(configCenter, eventBusProvider.getIfAvailable());
    }

    /**
     * 模型目录框架翻译层：自定义条目注册为框架创建上下文（组合身份），配置变更随快照重载联动
     * 重注册（旋转换代热生效）。模型实例解析唯一真相源仍是框架 ModelRegistry。
     */
    @Bean
    public ModelCatalogRegistryBridge modelCatalogRegistryBridge(ModelCatalogSnapshot snapshot) {
        return new ModelCatalogRegistryBridge(snapshot);
    }

    /** 租户绑定解析器：逐调用路由点读绑定快照（TenantContext 租户），绑定优先、未绑定回落。 */
    @Bean
    public ModelCatalogTenantModelResolver modelCatalogTenantModelResolver(ModelCatalogSnapshot snapshot) {
        return new ModelCatalogTenantModelResolver(snapshot);
    }

    /**
     * 默认内存版 MCP 目录。跨 Agent 共享底层 MCP 客户端连接（clientCache），消灭 N×S 连接爆炸。
     * 客户端初始化超时可配（yunxi.mcp.initialization-timeout-seconds，默认 30s 与框架一致）；
     * 本地冷启动 MCP（SSE 建连 + 初始化握手）在 5s 下会偶发失败，故不再使用 5s 硬编码。
     */
    @Bean
    public McpDirectory mcpDirectory(
            @Value("${yunxi.mcp.client-cache.enabled:true}") boolean clientCacheEnabled,
            @Value("${yunxi.mcp.client-cache.evict-on-unregister:true}") boolean evictOnUnregister,
            @Value("${yunxi.mcp.initialization-timeout-seconds:30}") int initializationTimeoutSeconds) {
        return new InMemoryMcpDirectory(clientCacheEnabled, evictOnUnregister,
                Duration.ofSeconds(initializationTimeoutSeconds));
    }

    /** 跨实例启动协调闸门：并发启动时仅 leader 实例全量布建，降低启动风暴。 */
    @Bean
    @ConditionalOnProperty(name = "yunxi.startup-gate.enabled", havingValue = "true", matchIfMissing = true)
    public StartupGate startupGate(
            ObjectProvider<StringRedisTemplate> redisTemplateProvider,
            @Value("${yunxi.startup-gate.lock-key:yunxi:startup-gate:leader}") String lockKey,
            @Value("${yunxi.startup-gate.allow-concurrent-leaders:1}") int allowConcurrentLeaders,
            @Value("${yunxi.startup-gate.leader-lock-ttl-seconds:30}") int ttlSeconds) {
        return new RedisStartupGate(
                redisTemplateProvider, lockKey, allowConcurrentLeaders, Duration.ofSeconds(ttlSeconds));
    }

    /** 启动闸门禁用时的空实现：所有检查直接放行，仅供本地开发/测试显式关闭时使用。 */
    @Bean
    @ConditionalOnProperty(name = "yunxi.startup-gate.enabled", havingValue = "false")
    public StartupGate noOpStartupGate() {
        return new NoOpStartupGate();
    }

    /**
     * 模型路由：全部外部化到 application.yml 的 yunxi.models（catalog / routing / defaults），
     * 代码中不出现具体模型名；精排器不可用时回退规则式。
     */
    /** 模型路由 defaults 快照：片段 model_routing 热生效（缺失回落 yml 绑定值），失效广播驱动重载。 */
    @Bean
    public ModelRoutingSnapshot modelRoutingSnapshot(
            ConfigCenter configCenter,
            ModelProperties modelProperties,
            ObjectProvider<CrossInstanceEventBus> eventBusProvider) {
        return new ModelRoutingSnapshot(
                configCenter, eventBusProvider.getIfAvailable(), modelProperties::getDefaults);
    }

    /**
     * 模型路由：全部外部化到 application.yml 的 yunxi.models（catalog / routing / defaults），
     * 代码中不出现具体模型名；精排器不可用时回退规则式。
     */
    @Bean
    public ModelRoutingPolicy modelRoutingPolicy(
            ModelProperties modelProperties,
            ObjectProvider<FineRankingScorer> fineRankingScorer,
            ModelCatalogTenantModelResolver tenantModelResolver,
            ModelRoutingSnapshot defaultsSnapshot) {
        // 模型路由全部外部化到 application.yml 的 yunxi.models（catalog / routing / defaults），
        // 代码中不再出现具体模型名；未来新增模型或切换默认模型只需改配置。
        // 租户绑定解析在 route() 内完成：绑定优先，未绑定/空租户回落静态路由（零行为变化）。
        // defaults 经管理端快照读当前值（片段 model_routing 热生效，缺失回落 yml 绑定值）；
        // catalog / routing 是启动期结构（bean 装配依赖），仍走 yml，不走热改。
        return new ConfigurableModelRoutingPolicy(
                modelProperties, fineRankingScorer.getIfAvailable(RuleBasedFineRankingScorer::new),
                tenantModelResolver, defaultsSnapshot::defaults);
    }

    /**
     * 可选精排器（双通道，按 {@code yunxi.models.auto.fine-ranking.impl} 二选一）：
     * {@code systemone}（默认）经框架 JEV 客户端直连 SystemOne 判定服务（商业决策模型，见 jev.yml）；
     * {@code chat} 经 chat 契约用本地决策模型（model-id，须支持 chat/completions）。
     * 两通道实现同一 {@link FineRankingScorer} 接口；判定不可用或打分失败一律回退规则式。
     * {@code impl=systemone} 但无 {@link JevClient} 时同样降级为恒等规则式，不隐式切换到 chat 通道。
     */
    @Bean
    @ConditionalOnProperty(prefix = "yunxi.models.auto.fine-ranking", name = "enabled", havingValue = "true")
    public FineRankingScorer decisionFineRankingScorer(
            @Value("${yunxi.models.auto.fine-ranking.impl:systemone}") String impl,
            @Value("${yunxi.models.auto.fine-ranking.model-id:ollama:tev1:0.8b}") String modelId,
            ObjectProvider<JevClient> jevClientProvider) {
        if ("chat".equalsIgnoreCase(impl)) {
            // 决策模型经框架 ModelRegistry 按 provider:model 解析（须带 provider 前缀）；不可解析时回退规则式。
            ModelResolver resolver = ModelRegistry::resolve;
            return new Telev1FineRankingScorer(resolver, modelId);
        }
        JevClient client = jevClientProvider.getIfAvailable();
        if (client == null) {
            // judge-mode=local-chat 时无 SystemOne 客户端：配置组合不匹配，恒等降级而非隐式改走 chat 通道。
            log.warn("fine-ranking.impl=systemone 但 judge-mode!=remote-systemone（无 SystemOne 客户端），"
                    + "精排降级为恒等规则式；如需本地精排请显式设置 impl=chat（model-id={}）", modelId);
            return new RuleBasedFineRankingScorer();
        }
        return new SystemOneFineRankingScorer(client);
    }

    /** 未启用决策模型精排时的默认精排器（恒等，沿用规则式结果）。 */
    @Bean
    @ConditionalOnMissingBean(FineRankingScorer.class)
    public FineRankingScorer ruleBasedFineRankingScorer() {
        return new RuleBasedFineRankingScorer();
    }

    /**
     * 模型工厂：经框架 ModelRegistry 按 provider:modelName 解析（内置多 Provider 扩展），
     * yunxi 不维护第二份 Provider 实现，仅把模型 id 透传给框架注册表解析。
     */
    @Bean
    public ModelFactory modelFactory() {
        // 模型经框架 ModelRegistry 按 provider:modelName 模式解析（内置 DashScope / OpenAI / Anthropic / Gemini /
        // DeepSeek 等扩展，对应扩展在 classpath 上且环境变量提供 API Key 时自动建出真实 Model）。
        // yunxi 不维护第二份 Provider 实现，仅把模型 id 透传给框架注册表解析。
        return modelId -> ModelRegistry.resolve(modelId);
    }

    /**
     * 模型 Provider 白名单：启动期经框架 ModelProvider SPI（ServiceLoader，classpath 固定）发现的
     * providerId + openai-compatible 标记，运行期不可变；管理端只可引用其中 id，HTTP 传类名/反射串被拒。
     */
    @Bean
    public io.yunxi.app.config.ModelProviderWhitelist modelProviderWhitelist() {
        return io.yunxi.app.config.ModelProviderWhitelist.fromServiceLoader();
    }

    /**
     * standalone（开发/演示）审计出口：内存版。
     * cluster 模式由 {@code RedisAuditSink}（@Component + @ConditionalOnProperty）提供唯一实现，
     * 两条路径互斥，避免双 bean 歧义。
     */
    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            name = "yunxi.cluster.mode", havingValue = "standalone", matchIfMissing = true)
    public AuditSink auditSink() {
        return new InMemoryAuditSink();
    }

    /**
     * 通用 kind-revision 栅栏：版本键按 kind 隔离，供 ConfigCenter 读写边界兜底广播丢失。
     *
     * <p>Redis 经 ObjectProvider 取用；无 Redis 的 standalone 装配退化为 no-op（版本恒 0、读恒新鲜），
     * 不阻断主流程。key 前缀复用 cluster 统一前缀，与其它键空间隔离。</p>
     */
    @Bean
    public ConfigRevisionGate configRevisionGate(
            ObjectProvider<StringRedisTemplate> redisTemplateProvider,
            @Value("${yunxi.cluster.key-prefix:yunxi:}") String keyPrefix) {
        StringRedisTemplate redis = redisTemplateProvider.getIfAvailable();
        return redis == null
                ? ConfigRevisionGate.noOp()
                : new ConfigRevisionGate(redis, keyPrefix + "config:revision:");
    }

    /** 应用凭证验签服务：纯判定，凭证新鲜度由 ConfigCenter 读路径的版本栅栏兜底。 */
    @Bean
    public ApplicationCredentialAuthenticator applicationCredentialAuthenticator(
            io.yunxi.config.ConfigCenter configCenter, MetricRegistry metricRegistry) {
        return new ApplicationCredentialAuthenticator(configCenter, metricRegistry);
    }

    /** 轮换密钥工厂：keyId 用 UUID，secret 用安全随机 32 字节 Base64。 */
    @Bean
    public ApplicationCredentialAdminController.RotationKeyFactory rotationKeyFactory() {
        return new ApplicationCredentialAdminController.RotationKeyFactory() {
            @Override
            public String newKeyId() {
                return java.util.UUID.randomUUID().toString();
            }

            /** 生成 32 字节安全随机 secret，用 URL 安全的无填充 Base64 编码后仅首返调用方。 */
            @Override
            public String newSecret() {
                byte[] bytes = new byte[32];
                new java.security.SecureRandom().nextBytes(bytes);
                return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
            }
        };
    }

    /**
     * 控制面管理操作审计出口：唯一 MySQL 落库实现（与 ConfigCenter 共用 @Primary DataSource）。
     * 表名由配置白名单校验，表由部署期 SQL 脚本创建；standalone 也写库，与 ConfigCenter 同拓扑。
     */
    @Bean
    public io.yunxi.observability.AdminAuditSink adminAuditSink(
            @org.springframework.beans.factory.annotation.Qualifier("configCenterDataSource") javax.sql.DataSource dataSource,
            @org.springframework.beans.factory.annotation.Value(
                    "${yunxi.audit.admin-table:yunxi_admin_audit}") String table) {
        // 审计 payload 仅简单 Map，独立 ObjectMapper 不依赖 Spring 定制 bean（精简测试上下文也能装配）。
        return new io.yunxi.app.observability.JdbcAdminAuditSink(
                dataSource, new tools.jackson.databind.ObjectMapper(), table);
    }

    /**
     * 调度执行记录存储：唯一 MySQL 落库实现（与 ConfigCenter 共用 @Primary DataSource）。
     * 表名由配置白名单校验，表由部署期 SQL 脚本创建；standalone 也写库，与 ConfigCenter 同拓扑。
     */
    @Bean
    public io.yunxi.observability.ScheduledRunStore scheduledRunStore(
            @org.springframework.beans.factory.annotation.Qualifier("configCenterDataSource")
            javax.sql.DataSource dataSource,
            @org.springframework.beans.factory.annotation.Value(
                    "${yunxi.scheduler.run-table:yunxi_scheduled_run}") String table) {
        return new io.yunxi.app.schedule.JdbcScheduledRunStore(dataSource, table);
    }

    /**
     * 调度结果 webhook 投递通道：调度段声明 {@code webhookUrl} 时每次触发终态 JSON POST 到该地址
     * （群机器人 webhook 直接可用）；未配置零请求，发送失败 fail-observable。
     */
    @Bean
    public io.yunxi.app.schedule.DeliveryChannel webhookDeliveryChannel() {
        return new io.yunxi.app.schedule.WebhookDeliveryChannel(
                io.yunxi.app.schedule.WebhookDeliveryChannel.restClientPoster());
    }

    /**
     * 度量注册表：桥接到进程内 Micrometer registry（导出通道由 {@code management.otlp.metrics.export.*}
     * 决定，未启用导出时度量仍可经 actuator 指标端点读取）。消费方只依赖 {@link MetricRegistry}，不感知导出实现。
     *
     * <p>registry 由容器提供（完整 Boot 上下文中为自动配置的复合 registry）；不启用 Boot 自动配置的轻量上下文
     * 回退到进程内简单 registry，保证装配在对可观测组件无依赖的场景下仍成立，且桥接实现始终唯一。
     */
    @Bean
    public MetricRegistry metricRegistry(ObjectProvider<MeterRegistry> meterRegistries) {
        return new MicrometerMetricRegistry(meterRegistries.getIfAvailable(SimpleMeterRegistry::new));
    }

    /**
     * 轨迹存储的唯一生产实现：PostgreSQL 落库（与 ConfigCenter / 审计 / 调度记录共用连接池，同库同拓扑）。
     * 数据库是集群共享真相源：standalone 与 cluster 同一实现，不按模式切换，杜绝内存/Redis 残留实现
     * 造成双真相。表名由配置白名单校验，表由部署期 SQL 脚本创建；standalone 也写库。
     */
    @Bean
    public TraceStore traceStore(
            @org.springframework.beans.factory.annotation.Qualifier("configCenterDataSource")
            javax.sql.DataSource dataSource,
            @org.springframework.beans.factory.annotation.Value(
                    "${yunxi.trace.table:yunxi_trace}") String table) {
        return new io.yunxi.app.observability.JdbcTraceStore(dataSource, table);
    }

    /**
     * 轨迹保留期清理：按天删除超过保留期的轨迹行，防止 {@code yunxi_trace} 随调用次数无界增长。
     * {@code yunxi.trace.retention-days<=0} 表示禁用。
     */
    @Bean
    public io.yunxi.app.observability.TraceRetentionCleaner traceRetentionCleaner(
            TraceStore traceStore,
            @org.springframework.beans.factory.annotation.Value(
                    "${yunxi.trace.retention-days:30}") int retentionDays) {
        return new io.yunxi.app.observability.TraceRetentionCleaner(traceStore, retentionDays);
    }

    /**
     * 轨迹采集桥的追踪提供器（应用自有 OpenTelemetry SDK）：把框架 OtelTracingMiddleware 产生的
     * span 经 {@link TraceStoreSpanProcessor} 落入轨迹存储，使管理端 /v1/admin/traces 查询有数据。
     * 关闭（yunxi.trace.ingest.enabled=false）时不装配本 bean，中间件回退全局默认 no-op，零采集。
     */
    /** 多来源轨迹聚合器：SDK 处理器与浏览器上报控制器共用同一单实例缓冲。 */
    @Bean(destroyMethod = "close")
    public io.yunxi.app.observability.TraceAggregator traceAggregator(TraceStore traceStore,
            io.yunxi.runtime.tenant.TenantConfig tenantConfig,
            @org.springframework.beans.factory.annotation.Value(
                    "${yunxi.admin-observability.trace-flush-quiet-millis:2000}") long quietMillis,
            @org.springframework.beans.factory.annotation.Value(
                    "${yunxi.billing.platform-tenant-id:yunxi-platform}") String platformTenantId) {
        return new io.yunxi.app.observability.TraceAggregator(traceStore, quietMillis, 60_000L,
                tenantConfig.defaultTenant(), platformTenantId);
    }

    @Bean(destroyMethod = "close")
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            name = "yunxi.trace.ingest.enabled", havingValue = "true", matchIfMissing = true)
    public SdkTracerProvider traceIngestTracerProvider(
            io.yunxi.app.observability.TraceAggregator traceAggregator) {
        return SdkTracerProvider.builder()
                .addSpanProcessor(new TraceStoreSpanProcessor(traceAggregator))
                .build();
    }

    /** 应用自有 OpenTelemetry 实例：仅供框架追踪中间件消费，不注册全局单例。 */
    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            name = "yunxi.trace.ingest.enabled", havingValue = "true", matchIfMissing = true)
    public OpenTelemetry traceIngestOpenTelemetry(SdkTracerProvider traceIngestTracerProvider) {
        return OpenTelemetrySdk.builder().setTracerProvider(traceIngestTracerProvider).build();
    }

    @Bean
    public List<MiddlewareBase> protocolAgnosticMiddlewares(
            AuditSink auditSink, MetricRegistry metricRegistry, ModelRoutingPolicy modelRoutingPolicy,
            SessionToolGroupRegistry sessionToolGroupRegistry, TenantQuotaMiddleware tenantQuotaMiddleware,
            UsageLedgerMiddleware usageLedgerMiddleware,
            CallIdentityObservationMiddleware callIdentityObservationMiddleware,
            io.yunxi.runtime.middleware.ResilienceState resilienceState,
            io.yunxi.runtime.middleware.ResilienceThresholdsHolder resilienceThresholdsHolder,
            TenantAccessGuard tenantAccessGuard,
            org.springframework.beans.factory.ObjectProvider<OpenTelemetry> traceIngestOpenTelemetry,
            ObjectProvider<io.yunxi.runtime.jev.JevGovernanceMiddleware> jevGovernanceMiddleware,
            io.yunxi.app.observability.ActiveHttpSpanRegistry activeHttpSpanRegistry,
            io.yunxi.runtime.tenant.TenantConfig tenantConfig) {
        // 协议无关横切中间件在此统一装配（租户准入 / 审计 / 追踪 / 人机协同 / 韧性 / 会话级工具组激活 / 租户配额 / 意图信号透传 / 调用者策略门）。
        // 所有协议（web / A2A / AG-UI / Chat Completions / IM 渠道）统一经此链；运行时装配点按 order 挂载。
        // 跨会话长期记忆已下沉为 AgentScope-Java 框架原生的 MEMORY.md（由框架组件扫描注册），
        // 不再由 yunxi 自建中间件接兂，故此处只装配 yunxi 拥有的横切中间件。
        // 轨迹采集桥开启时注入应用自有 SDK（span 落入轨迹存储）；关闭时无 bean，走全局默认 no-op。
        OpenTelemetry ingestOtel = traceIngestOpenTelemetry.getIfAvailable();
        List<MiddlewareBase> middlewares = new ArrayList<>(List.of(
                new io.yunxi.app.observability.TraceContextBridgeMiddleware(
                        ingestOtel != null ? ingestOtel : OpenTelemetry.noop(),
                        activeHttpSpanRegistry, tenantConfig.defaultTenant()),
                tenantQuotaMiddleware,
                // 用量账本（order=99，常驻）：独立于配额配置，所有协议统一在模型调用结束落账本；
                // 配了价目但未配配额的租户同样产生账本行，计费真相源不依赖配额闸门。
                usageLedgerMiddleware,
                // 调用身份观测（order=98，入口即观测）：所有协议在 Agent 入口快照身份 upsert 观测行，
                // 覆盖无模型调用的请求；自报展示名只入观测表与下拉，不参与配额/计费/身份判定。
                callIdentityObservationMiddleware,
                // 租户准入闸门（order=150，配额之外 / 韧性之内，越大越外层）：所有协议统一做租户状态 +
                // Agent 分配越权拦截，取代四协议入口散点断言；身份由入口订阅链绑定。
                new io.yunxi.app.tenant.TenantAccessMiddleware(tenantAccessGuard),
                new ChatAuditMiddleware(auditSink),
                // 链路追踪用框架原生实现（含 span 父子链与 Reactor 上下文传播）；平台指标独立成件。
                ingestOtel != null ? new OtelTracingMiddleware(ingestOtel) : new OtelTracingMiddleware(),
                new InvocationMetricsMiddleware(metricRegistry),
                new HitlMiddleware(auditSink, metricRegistry),
                // 调用者策略门已下沉到框架 Toolkit 层 CallerPolicyInterceptor（AgentConfigurer 装配），
                // 此处不再挂 onActing 中间件——避免判定双实现。
                // 集群是唯一形态：限流/熔断状态由 RedisResilienceState 单一真相支撑，无进程内兜底。
                // 阈值经持有者运行期读当前值：片段装载器热调整即对后续调用生效。
                new ResilienceMiddleware(metricRegistry, auditSink, modelRoutingPolicy,
                        resilienceThresholdsHolder, resilienceState),
                new SessionToolGroupActivationMiddleware(sessionToolGroupRegistry),
                new IntentSignalMiddleware()));
        // 裸上下文（手工 AnnotationConfigApplicationContext）未扫描治理配置时跳过，保持既有测试/嵌入场景可装配。
        jevGovernanceMiddleware.ifAvailable(middlewares::add);
        return middlewares;
    }

    /** 韧性阈值持有者：装配默认取 yunxi.resilience.*，片段装载器运行期换值热生效。 */
    @Bean
    public io.yunxi.runtime.middleware.ResilienceThresholdsHolder resilienceThresholdsHolder(
            ResilienceProperties resilienceProperties) {
        return new io.yunxi.runtime.middleware.ResilienceThresholdsHolder(new ResilienceThresholds(
                resilienceProperties.getSlidingWindowSize(),
                resilienceProperties.getFailureRateThreshold(),
                resilienceProperties.getLimitForPeriod(),
                resilienceProperties.getLimitRefreshSeconds(),
                resilienceProperties.getWaitOpenSeconds()));
    }

    /** 韧性阈值片段装载器：片段存在即唯一真相（缺失回落 yml 默认），订阅失效广播热生效。 */
    @Bean
    public ResilienceThresholdsManager resilienceThresholdsManager(
            io.yunxi.runtime.middleware.ResilienceThresholdsHolder holder,
            ConfigCenter configCenter,
            ResilienceProperties resilienceProperties,
            ObjectProvider<CrossInstanceEventBus> eventBusProvider) {
        return new ResilienceThresholdsManager(holder, configCenter, resilienceProperties, eventBusProvider);
    }

    /**
     * 集群模式运行时后端：{@code yunxi.cluster.mode=cluster} 时装配 Redis 分布式后端，
     * 启用跨实例 CAS。纯配置驱动，无需改程序源码。
     */
    @Bean
    @ConditionalOnProperty(name = "yunxi.cluster.mode", havingValue = "cluster")
    public DistributedRuntimeConfig clusterRuntimeConfig(
            StringRedisTemplate redisTemplate,
            @Value("${yunxi.cluster.key-prefix:yunxi:}") String keyPrefix,
            BaseStore unifiedBaseStoreFallback) {
        // 会话状态/锁仍走 Redis；工作区/MEMORY/RAG/技能等文件统一走 BaseStore（一处配置）。
        return new RedisDistributedRuntimeConfig(redisTemplate, keyPrefix, unifiedBaseStoreFallback);
    }

    /**
     * 跨实例 keyed 租约锁（cluster 模式）：MUSE 技能演进等离线批处理按键互斥，
     * 防多副本 last-write-wins 覆盖。复用全局 Lettuce 工厂与集群 key-prefix；
     * 仅 cluster 模式装配，standalone 下 MUSE 演进无跨实例互斥需求，锁缺失时消费方安全降级。
     */
    @Bean(destroyMethod = "shutdown")
    @ConditionalOnProperty(name = "yunxi.cluster.mode", havingValue = "cluster")
    public SessionTurnGate crossInstanceKeyedLeaseLock(
            StringRedisTemplate redisTemplate,
            @Value("${yunxi.cluster.key-prefix:yunxi:}") String keyPrefix) {
        return new RedisSessionTurnGate(redisTemplate, keyPrefix);
    }

    /**
     * 跨实例事件总线后端（cluster 模式）。复用全局 Lettuce 工厂与集群同一 key-prefix，和
     * RedisDistributedRuntimeConfig 同源共享命名空间，不私建 Redis 连接。
     * 仅 cluster 模式装配 Redis 后端；standalone 使用进程内瞬时广播后端，不依赖 Redis。
     */
    @Bean
    @ConditionalOnProperty(name = "yunxi.cluster.mode", havingValue = "cluster")
    public RedisMessageBus clusterMessageBus(
            StringRedisTemplate redisTemplate,
            @Value("${yunxi.cluster.key-prefix:yunxi:}") String keyPrefix) {
        return new RedisMessageBus(redisTemplate, keyPrefix);
    }

    /**
     * 跨实例业务事件总线门面（cluster 模式）。封装 {@code clusterMessageBus}（Redis pub/sub），
     * 提供强类型事件发布 / 订阅与 JSON 路由（事件契约见 {@link CrossInstanceEvent}）。standalone 由
     * {@link #standaloneCrossInstanceEventBus(InProcessMessageBus)} 提供同一契约的进程内门面。
     */
    @Bean
    @ConditionalOnProperty(name = "yunxi.cluster.mode", havingValue = "cluster")
    public CrossInstanceEventBus crossInstanceEventBus(RedisMessageBus clusterMessageBus) {
        return new CrossInstanceEventBus(clusterMessageBus);
    }

    /**
     * 单机（默认）瞬时广播后端：进程内投递，不依赖 Redis。删除 Agent 等事件在发布时即可被本进程订阅方收到。
     */
    @Bean
    @ConditionalOnProperty(name = "yunxi.cluster.mode", havingValue = "standalone", matchIfMissing = true)
    public InProcessMessageBus standaloneMessageBus() {
        return new InProcessMessageBus();
    }

    /** 单机事件门面：与 cluster 共用 {@link CrossInstanceEventBus} 契约，仅底层传输不同。 */
    @Bean
    @ConditionalOnProperty(name = "yunxi.cluster.mode", havingValue = "standalone", matchIfMissing = true)
    public CrossInstanceEventBus standaloneCrossInstanceEventBus(InProcessMessageBus standaloneMessageBus) {
        return new CrossInstanceEventBus(standaloneMessageBus);
    }

    /**
     * 单机（默认）运行时后端：未设 {@code yunxi.cluster.mode} 或显式 standalone 时装配内存兜底后端，
     * 保证无 Redis 的演示 / 开发环境零配置可启动。生产显式设 cluster 即切 Redis。
     */
    @Bean
    @ConditionalOnProperty(name = "yunxi.cluster.mode", havingValue = "standalone", matchIfMissing = true)
    public DistributedRuntimeConfig standaloneRuntimeConfig(BaseStore unifiedBaseStoreFallback) {
        // 按类型注入唯一 BaseStore：完整上下文是 @Primary 的 FileStorageConfiguration.unifiedBaseStore，
        // 独立上下文是本类 @ConditionalOnMissingBean 兜底 bean。两种形态下都只有一个真相。
        return new InMemoryDistributedRuntimeConfig(unifiedBaseStoreFallback);
    }

    /**
     * BaseStore 装配兜底：仅独立上下文（如 AnnotationConfigApplicationContext 集成测试）未扫到
     * {@code FileStorageConfiguration} 时提供 InMemoryStore，保证所有文件功能有唯一后端。
     * 完整 Spring Boot 上下文由 FileStorageConfiguration 提供 @Primary 的统一 bean，本 bean 不激活。
     */
    @Bean(name = "unifiedBaseStoreFallback")
    @org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean(BaseStore.class)
    public BaseStore unifiedBaseStoreFallback() {
        return new io.agentscope.harness.agent.filesystem.remote.store.InMemoryStore();
    }

    /**
     * RAG 分块存储后端：完整上下文取 @Primary 的 unifiedBaseStore（FileStorageConfiguration），
     * 独立上下文取上面的 unifiedBaseStoreFallback；两者互斥，始终单一真相。
     */
    @Bean
    public BaseStore documentChunkStoreBackend(BaseStore unifiedBaseStoreFallback) {
        return unifiedBaseStoreFallback;
    }

    /** 默认 AgentSpec 结构校验器。 */
    @Bean
    public AgentSpecValidator agentSpecValidator() {
        return new DefaultAgentSpecValidator();
    }

    @Bean
    public AgentDefinitionLoader agentDefinitionLoader(ConfigCenter configCenter, AgentSpecValidator agentSpecValidator,
            @org.springframework.beans.factory.annotation.Value("${yunxi.definition.parse-failure-mode:skip}") String parseFailureMode) {
        // 定义加载器：启动期扫描 classpath agent-definitions/*.yml，写入配置中心（全平台 Agent 定义唯一真相源）。
        // AgentDefinitionLoader 未标注 @Component，故在此显式声明以确保 @PostConstruct 触发
        // （io.yunxi.runtime 现已纳入应用组件扫描，但本类仍需显式装配）。
        // 解析失败口径由 yunxi.definition.parse-failure-mode 决定（默认 skip，fail-fast 供严格环境）。
        return new AgentDefinitionLoader(configCenter, agentSpecValidator, parseFailureMode);
    }

    /**
     * 共享发布安全门禁：自定义 Agent 的保存 / 发布 / 回滚统一经此校验安全不变量；
     * MCP 已注册服务名经 {@link McpDirectory} 动态求值（门禁取当时值，服务注销后仍引用
     * 该服务的定义在校验时被点名拒绝）。
     */
    @Bean
    public AgentSpecPublishGate agentSpecPublishGate(
            AgentSpecValidator agentSpecValidator,
            McpDirectory mcpDirectory,
            ConfigCenter configCenter) {
        return new AgentSpecPublishGate(
                agentSpecValidator,
                () -> mcpDirectory.all().stream()
                        .map(io.yunxi.capability.McpServerSpec::name)
                        .collect(java.util.stream.Collectors.toSet()),
                agentId -> configCenter.findCustomAgent(agentId)
                        .filter(head -> head.status() == io.yunxi.definition.CustomAgentDefinition.Status.PUBLISHED)
                        .map(io.yunxi.definition.CustomAgentDefinition::spec));
    }

    /** 自定义 Agent 目录：与发布安全门禁共用 AgentSpec 校验口径。 */
    @Bean
    public CustomAgentCatalog customAgentCatalog(
            ConfigCenter configCenter, AgentSpecPublishGate agentSpecPublishGate) {
        return new CustomAgentCatalog(configCenter, agentSpecPublishGate);
    }

    /** 会话级工具组注册表（供工具组激活中间件读取）。 */
    @Bean
    public SessionToolGroupRegistry sessionToolGroupRegistry() {
        return new SessionToolGroupRegistry();
    }

    /** 权限模板解析器（工具调用鉴权模板渲染）。 */
    @Bean
    public PermissionTemplateResolver permissionTemplateResolver() {
        return new PermissionTemplateResolver();
    }

    /** 多租户轴配置 Bean：从 {@link TenantProperties} 构建，默认关闭（装饰器 pass-through）。 */
    @Bean
    public TenantConfig tenantConfig(TenantProperties tenantProperties) {
        return new TenantConfig(tenantProperties.isEnabled(), tenantProperties.getDefaultTenant());
    }

    /** 运行时唯一装配点：收集全部依赖构建 AgentConfigurer（构建 HarnessAgent 的收口）。 */
    @Bean
    public AgentConfigurer agentConfigurer(
            ConfigCenter configCenter,
            TenantConfig tenantConfig,
            McpDirectory mcpDirectory,
            ModelRoutingPolicy modelRoutingPolicy,
            ModelFactory modelFactory,
            DistributedRuntimeConfig distributedRuntimeConfig,
            AgentSpecValidator agentSpecValidator,
            List<MiddlewareBase> protocolAgnosticMiddlewares,
            List<MuseToolRegistrar> museToolRegistrars,
            List<RagToolRegistrar> ragToolRegistrars,
            List<AgentBuildContributor> agentBuildContributors,
            SessionToolGroupRegistry sessionToolGroupRegistry,
            PermissionTemplateResolver permissionTemplateResolver,
            MemoryProperties memoryProperties,
            @Value("${yunxi.muse.builtin-export-dir:.agentscope/workspace/skills}") String builtinExportDir) {
        return new AgentConfigurer(
                configCenter,
                mcpDirectory,
                modelRoutingPolicy,
                modelFactory,
                distributedRuntimeConfig,
                agentSpecValidator,
                protocolAgnosticMiddlewares,
                museToolRegistrars,
                ragToolRegistrars,
                agentBuildContributors,
                sessionToolGroupRegistry,
                permissionTemplateResolver,
                memoryProperties,
                builtinExportDir,
                tenantConfig);
    }

    /** AG-UI 协议层的进程内 Agent 注册表：所有 Agent 经 AgentProvisioner 注册于此，作为唯一 Agent 真相源。 */
    @Bean
    public AguiAgentRegistry aguiAgentRegistry() {
        // 框架协议层 in-process 单例 Agent 真相源（AgentScope-Java AguiAgentRegistry，源自 agentscope-extensions-agui）。
        // 所有 Agent 注册于此；yunxi 自有 ingress 经 AgentLookup 读取，消除第二份注册表。
        return new AguiAgentRegistry();
    }

    /** 把 AgentLookup 收口到框架协议层 AguiAgentRegistry（进程内 Agent 唯一真相源）。 */
    @Bean
    public AgentLookup agentLookup(AguiAgentRegistry aguiAgentRegistry) {
        return new FrameworkAgentLookup(aguiAgentRegistry);
    }

    /** 四协议统一的身份归一解析器（运行时平面，单一真相源；ProtocolUserIdResolver 未标注 @Component，故在此显式声明）。 */
    @Bean
    public ProtocolUserIdResolver protocolUserIdResolver() {
        return new ProtocolUserIdResolver();
    }

    /**
     * 统一网关核心（AgentScope-Java HarnessGateway）：web / Chat Completions 执行门面经其 runStream 驱动 Agent。
     * 身份与富化经 {@code ChannelRuntimeContextResolver}（yunxi 实现 YunxiChannelRuntimeContextResolver）收口；
     * Agent 真相源由 AgentProvisioner 在布建期经 {@code registerAgent} 统一注册进本网关 agentRegistry。
     * 轮次串行化由 Durable 执行内核的 lease/fencing 承载，网关不再装配会话轮次闸门。
     */
    @Bean
    public HarnessGateway harnessGateway(ObjectProvider<YunxiChannelRuntimeContextResolver> resolver) {
        // 解析器在完整应用上下文由 @Component 扫描提供；独立装配图（如 ReactorWiringTest 仅注册本配置类、
        // 无组件扫描）场景下回退到直接构造，保证 Bean 可创建、runStream 路径可装配。
        HarnessGateway gw = HarnessGateway.create();
        gw.setRuntimeContextResolver(resolver.getIfAvailable(YunxiChannelRuntimeContextResolver::new));
        return gw;
    }

    /** 租户 → Agent 分配授权服务：Guard 的分配真相源消费者。 */
    @Bean
    public TenantAgentAllocationService tenantAgentAllocationService(ConfigCenter configCenter) {
        return new TenantAgentAllocationService(configCenter);
    }

    /**
     * 统一准入 Guard：协议入口在建立响应流之前同步判定（保证 HTTP 404/423 语义），
     * 执行期 TenantAccessMiddleware 调用同一实例做纵深兜底。两种时机、一份策略。
     */
    @Bean
    public TenantAccessGuard tenantAccessGuard(TenantLifecycleService tenantLifecycleService,
            TenantAgentAllocationService tenantAgentAllocationService, ConfigCenter configCenter) {
        return new TenantAccessGuard(tenantLifecycleService, tenantAgentAllocationService, configCenter);
    }

    /** 入站前置闸门：协议入口在建立响应流之前调用，保证拒绝能映射为 HTTP 404/423。 */
    @Bean
    public IngressGate ingressGate(TenantAccessGuard tenantAccessGuard) {
        return new IngressGate(tenantAccessGuard);
    }

    /** 凭证过期扫描器的 ConfigCenter 持有者（打破调度器与配置工厂的循环依赖）。 */
    @Bean
    public CredentialLifecycleScheduler.ConfigCenterHolder credentialConfigCenterHolder(
            ConfigCenter configCenter) {
        return new CredentialLifecycleScheduler.ConfigCenterHolder(configCenter);
    }

    /**
     * 执行门面：web / Chat Completions 统一经 AgentScope-Java HarnessGateway#runStream 驱动 Agent。
     * Agent 查找（agentRegistry）、身份富化（ChannelRuntimeContextResolver）、会话轮次闸门（SessionTurnGate）
     * 全部由网关承担，本门面仅做「Command → MsgContext + Msg」薄翻译。租户授权在 findAgent 之前经
     * TenantAgentAllocationService 拦截。
     */
    @Bean
    public DefaultExecutionFacade executionFacade(HarnessGateway harnessGateway, ConfigCenter configCenter) {
        // 定义存在性谓词兜底框架网关无 unregister：已删 Agent 仍留在网关注册表时，
        // 执行期按配置中心真相源拒绝，阻断 web / Chat Completions 对已删 Agent 的调用。
        return new DefaultExecutionFacade(harnessGateway,
                id -> configCenter.containsAgentSpec(id)
                        || configCenter.findCustomAgent(id).isPresent());
    }

    /**
     * 仅保留 web 协议适配器：单 Agent 的 web 入口由 yunxi 自有；
     * A2A / AG-UI / Chat Completions 三个协议改由框架 web starter 直接服务，不在自有 ingress 内重建。
     */
    @Bean
    public List<ProtocolAdapter> protocolAdapters() {
        // 仅保留 web 协议适配器：单 Agent 的 web 入口（/api/conversations）由 yunxi 自有；
        // A2A / AG-UI / Chat Completions 三个协议改由 AgentScope-Java 框架 web starter 直接服务，
        // 不在自有 ingress 内重建。
        return List.of(new WebProtocolAdapter());
    }

    /** 四协议聚合入口网关（聚合 web 执行门面与意图引擎）。 */
    @Bean
    public IngressGateway ingressGateway(ExecutionFacade executionFacade,
            List<ProtocolAdapter> protocolAdapters, IntentEngine intentEngine,
            TenantLifecycleService tenantLifecycleService, IngressGate ingressGate) {
        return new IngressGateway(executionFacade, protocolAdapters, intentEngine, tenantLifecycleService, ingressGate);
    }

    /** 多租户解析器 Bean：按配置头名从入站 HTTP 头提取租户（默认 {@code X-Tenant-Id}）。 */
    @Bean
    public TenantResolver tenantResolver(TenantProperties tenantProperties) {
        return new HeaderTenantResolver(tenantProperties.getHeaderName());
    }

    /**
     * 调用方身份解析 SPI 单点装配：按 {@code yunxi.identity.mode} 二选一（dev / jwt）。
     *
     * <p>dev 仅供本地开发；jwt 为生产模式，配置缺失时 fail-fast（不静默退化为裸头信任）。
     * JWT 公钥由 JWKS URL 提供，按 token 的 kid 动态选取并随 IdP 密钥轮换刷新。</p>
     */
    @Bean
    public TenantIdentityResolver tenantIdentityResolver(
            IdentityProperties properties,
            @org.springframework.beans.factory.annotation.Value("${yunxi.cluster.mode:standalone}") String clusterMode,
            @org.springframework.beans.factory.annotation.Value("${spring.profiles.active:}") String activeProfiles) {
        String mode = properties.getMode() == null ? "dev" : properties.getMode().trim().toLowerCase();
        // 集群形态 + dev 身份的组合在启动期直接拒绝：多实例生产部署下每实例自行信任裸头，
        // 可被内网任意调用方伪造身份跨实例越权——身份配错没有合法场景，fail-closed。
        if ("cluster".equalsIgnoreCase(clusterMode) && "dev".equals(mode)) {
            throw new IllegalStateException(
                    "yunxi.identity.mode=dev 不允许与 yunxi.cluster.mode=cluster 同时使用："
                            + "多实例部署下裸头身份可被伪造跨实例越权，"
                            + "请切换为 yunxi.identity.mode=jwt 或改回 standalone 形态");
        }
        // 生产 profile 同样拒绝裸头身份：单机部署也可能公网可达，默认 dev 不能静默成为生产身份来源。
        if ("dev".equals(mode) && isProductionProfile(activeProfiles)) {
            throw new IllegalStateException(
                    "yunxi.identity.mode=dev 不允许在 prod/production profile 使用："
                            + "裸头身份可被伪造跨租户越权，"
                            + "请设置 YUNXI_IDENTITY_MODE=jwt 并配置 JWT issuer/audience/JWKS，"
                            + "或改用非生产 profile（仅供本地开发）");
        }
        switch (mode) {
            case "dev":
                log.info("[身份] dev 模式：裸头解析，不做验签（仅供本地开发）");
                return new HeaderIdentityResolver();
            case "jwt":
                if (properties.getJwtIssuer().isBlank() || properties.getJwtAudience().isBlank()
                        || properties.getJwtJwksUrl().isBlank()) {
                    throw new IllegalStateException(
                            "yunxi.identity.mode=jwt 但 jwt-issuer / jwt-audience / jwt-jwks-url 未全配：拒绝启动");
                }
                try {
                    com.nimbusds.jose.jwk.source.RemoteJWKSet<com.nimbusds.jose.proc.SecurityContext> jwkSource =
                            new com.nimbusds.jose.jwk.source.RemoteJWKSet<>(
                                    new java.net.URL(properties.getJwtJwksUrl()));
                    JwtIdentityResolver.PublicKeyResolver keyResolver = kid -> {
                        try {
                            com.nimbusds.jose.jwk.JWKMatcher.Builder matcherBuilder =
                                    new com.nimbusds.jose.jwk.JWKMatcher.Builder()
                                            .keyType(com.nimbusds.jose.jwk.KeyType.RSA);
                            if (kid != null) {
                                matcherBuilder.keyID(kid);
                            }
                            java.util.List<com.nimbusds.jose.jwk.JWK> keys = jwkSource.get(
                                    new com.nimbusds.jose.jwk.JWKSelector(matcherBuilder.build()), null);
                            if (keys.size() == 1 && keys.get(0) instanceof com.nimbusds.jose.jwk.RSAKey rsa) {
                                return rsa.toRSAPublicKey();
                            }
                            log.debug("[身份] JWKS 按 kid={} 未唯一匹配 RSA 公钥（命中 {} 个）", kid, keys.size());
                            return null;
                        } catch (com.nimbusds.jose.JOSEException e) {
                            log.warn("[身份] JWKS 拉取失败: {}", e.getMessage());
                            return null;
                        }
                    };
                    log.info("[身份] jwt 模式：issuer={} audience={} JWKS 已接入（按 kid 动态选取）",
                            properties.getJwtIssuer(), properties.getJwtAudience());
                    return new JwtIdentityResolver(
                            keyResolver, properties.getJwtIssuer(), properties.getJwtAudience());
                } catch (Exception e) {
                    throw new IllegalStateException("接入 JWKS 失败: " + e.getMessage(), e);
                }
            default:
                throw new IllegalStateException(
                        "未知 yunxi.identity.mode=" + properties.getMode() + "（可选：dev / jwt）");
        }
    }

    /**
     * 判断激活 profile 是否属于生产：逗号分隔、大小写不敏感，命中 {@code prod} 或 {@code production} 即为生产。
     */
    static boolean isProductionProfile(String activeProfiles) {
        if (activeProfiles == null || activeProfiles.isBlank()) {
            return false;
        }
        for (String profile : activeProfiles.split(",")) {
            String normalized = profile.trim().toLowerCase(java.util.Locale.ROOT);
            if ("prod".equals(normalized) || "production".equals(normalized)) {
                return true;
            }
        }
        return false;
    }

    /** 租户生命周期编排（四协议准入闸门 {@code admit} 的单一实现）。 */
    @Bean
    public TenantLifecycleService tenantLifecycleService(ConfigCenter configCenter) {
        return new TenantLifecycleService(configCenter);
    }

    /**
     * 租户配额中间件（协议无关横切闸门）：按租户与用户两个维度强制执行每日请求数、并发会话数与
     * 每日 token 配额。配额覆盖唯一来源是 ConfigCenter（管理端写入、PostgreSQL 持久化）；
     * 复用平台全局 {@code StringRedisTemplate}（经 {@code ObjectProvider} 取用，无 Redis 时 fail-open）；
     * 挂入 {@code protocolAgnosticMiddlewares} 单一接线点，四协议统一生效。
     */
    @Bean
    public TenantQuotaMiddleware tenantQuotaMiddleware(ConfigCenter configCenter,
            ObjectProvider<StringRedisTemplate> redisTemplateProvider,
            ObjectProvider<PriceService> priceServiceProvider) {
        return new TenantQuotaMiddleware(configCenter, redisTemplateProvider, priceServiceProvider);
    }

    /**
     * 用量账本存储：append-only 写入与账期查询，计费唯一真相源（PostgreSQL，与 ConfigCenter 同库同拓扑）。
     */
    @Bean
    public UsageLedgerStore usageLedgerStore(
            @org.springframework.beans.factory.annotation.Qualifier("configCenterDataSource")
            javax.sql.DataSource dataSource,
            ConfigCenterPostgresProperties postgresProps) {
        return new UsageLedgerStore(dataSource, postgresProps.getTablePrefix());
    }

    /** AI 诊断快照存储：与轨迹/配置同库，保存模型诊断结论快照与缓存 hash。 */
    @Bean
    public io.yunxi.app.diagnosis.DiagnosisStore diagnosisStore(
            @org.springframework.beans.factory.annotation.Qualifier("configCenterDataSource")
            javax.sql.DataSource dataSource,
            ConfigCenterPostgresProperties postgresProps) {
        return new io.yunxi.app.diagnosis.DiagnosisStore(dataSource,
                postgresProps.getTablePrefix() + "diagnosis_record");
    }

    /** 价目与账单存储：价目版本表与账单/账单行的读写（PostgreSQL，append-only + 不可变快照）。 */
    @Bean
    public BillingStore billingStore(
            @org.springframework.beans.factory.annotation.Qualifier("configCenterDataSource")
            javax.sql.DataSource dataSource,
            ConfigCenterPostgresProperties postgresProps) {
        return new BillingStore(dataSource, postgresProps.getTablePrefix());
    }

    /** 价目服务：写入即关闭旧版本（单事务）、历史与边界命中的唯一入口。 */
    @Bean
    public PriceService priceService(BillingStore billingStore) {
        return new PriceService(billingStore);
    }

    /** 账单服务：按账期 + scope 生成金额账单、幂等与逐行对账。 */
    @Bean
    public BillService billService(BillingStore billingStore, UsageLedgerStore usageLedgerStore,
            PriceService priceService) {
        return new BillService(billingStore, usageLedgerStore, priceService);
    }

    /**
     * 用量账本中间件（协议无关横切，order=99）：独立常驻，不看配额配置，
     * 在模型调用结束时把 input+output 落账本，挂入 {@code protocolAgnosticMiddlewares} 单一接线点。
     */
    @Bean
    public UsageLedgerMiddleware usageLedgerMiddleware(UsageLedgerStore usageLedgerStore,
            io.yunxi.app.billing.UsageAttributionResolver usageAttributionResolver,
            io.yunxi.app.billing.UsageLedgerWriter usageLedgerWriter) {
        return new UsageLedgerMiddleware(usageLedgerStore, usageAttributionResolver, usageLedgerWriter);
    }

    /** 活跃 HTTP span 注册表：传输层 Filter 登记真实 span 引用，运行时桥据此标记根错误。 */
    @Bean
    public io.yunxi.app.observability.ActiveHttpSpanRegistry activeHttpSpanRegistry() {
        return new io.yunxi.app.observability.ActiveHttpSpanRegistry();
    }

    /** HTTP 传输层追踪 Filter：注册在 Spring Security 过滤链之前并开启异步支持，追踪关闭时不启用。 */
    @Bean
    public FilterRegistrationBean<io.yunxi.app.observability.HttpTraceContextFilter> httpTraceContextFilter(
            org.springframework.beans.factory.ObjectProvider<OpenTelemetry> traceIngestOpenTelemetry,
            io.yunxi.app.observability.ActiveHttpSpanRegistry activeHttpSpanRegistry) {
        FilterRegistrationBean<io.yunxi.app.observability.HttpTraceContextFilter> registration =
                new FilterRegistrationBean<>();
        OpenTelemetry otel = traceIngestOpenTelemetry.getIfAvailable();
        if (otel != null) {
            registration.setFilter(new io.yunxi.app.observability.HttpTraceContextFilter(otel, activeHttpSpanRegistry));
        }
        registration.setEnabled(otel != null);
        registration.setAsyncSupported(true);
        registration.setOrder(org.springframework.core.Ordered.HIGHEST_PRECEDENCE + 10);
        registration.addUrlPatterns("/*");
        return registration;
    }

    /** 账本统一写入出口：fail-observable 落库，供 Agent 账本中间件与受治理直调共用。 */
    @Bean
    public io.yunxi.app.billing.UsageLedgerWriter usageLedgerWriter(UsageLedgerStore usageLedgerStore) {
        return new io.yunxi.app.billing.UsageLedgerWriter(usageLedgerStore);
    }

    /** 用量归因解析器：内置默认自耗规则 + ConfigCenter 场景策略覆盖。 */
    @Bean
    public io.yunxi.app.billing.UsageAttributionResolver usageAttributionResolver(ConfigCenter configCenter,
            @org.springframework.beans.factory.annotation.Value(
                    "${yunxi.billing.platform-tenant-id:yunxi-platform}") String platformTenantId) {
        return new io.yunxi.app.billing.UsageAttributionResolver(configCenter, platformTenantId);
    }

    /** 直调预算守卫：场景预算桶与共享客户配额桶预留-结算。 */
    @Bean
    public io.yunxi.app.billing.AiBudgetGuard aiBudgetGuard(ConfigCenter configCenter,
            org.springframework.beans.factory.ObjectProvider<
                    org.springframework.data.redis.core.StringRedisTemplate> redisProvider) {
        return new io.yunxi.app.billing.AiBudgetGuard(configCenter, redisProvider);
    }

    /** 受治理模型直调入口：仅服务 Agent 洋葱链之外的模型调用，统一预算、计量落账与 OTel span。 */
    @Bean
    public io.yunxi.app.billing.GovernedModelInvoker governedModelInvoker(ConfigCenter configCenter,
            io.yunxi.app.billing.PriceService priceService,
            io.yunxi.app.billing.UsageLedgerWriter usageLedgerWriter,
            io.yunxi.app.billing.UsageAttributionResolver usageAttributionResolver,
            io.yunxi.app.billing.AiBudgetGuard aiBudgetGuard,
            org.springframework.beans.factory.ObjectProvider<OpenTelemetry> traceIngestOpenTelemetry,
            @org.springframework.beans.factory.annotation.Value(
                    "${yunxi.billing.platform-tenant-id:yunxi-platform}") String platformTenantId,
            @org.springframework.beans.factory.annotation.Value(
                    "${yunxi.billing.platform-price-tenant-id:${yunxi.billing.platform-tenant-id:yunxi-platform}}")
            String platformPriceTenantId,
            @org.springframework.beans.factory.annotation.Value(
                    "${yunxi.billing.governed-model-timeout-seconds:45}") long timeoutSeconds) {
        return new io.yunxi.app.billing.GovernedModelInvoker(configCenter, priceService, usageLedgerWriter,
                usageAttributionResolver, aiBudgetGuard, traceIngestOpenTelemetry.getIfAvailable(),
                modelId -> io.agentscope.core.model.ModelRegistry.resolve(modelId),
                new io.yunxi.app.billing.GovernedModelConfig(platformTenantId, platformPriceTenantId,
                        timeoutSeconds, 2048));
    }

    /** 身份观测与机构目录存储：复用配置中心 DataSource 与表前缀（PostgreSQL，观测 upsert + 目录读写）。 */
    @Bean
    public IdentityCatalogStore identityCatalogStore(
            @org.springframework.beans.factory.annotation.Qualifier("configCenterDataSource")
            javax.sql.DataSource dataSource,
            ConfigCenterPostgresProperties postgresProps) {
        return new IdentityCatalogStore(dataSource, postgresProps.getTablePrefix());
    }

    /** 调用身份观测中间件（协议无关横切，order=98）：入口快照身份 upsert，挂入少数统一装配点。 */
    @Bean
    public CallIdentityObservationMiddleware callIdentityObservationMiddleware(
            IdentityCatalogStore identityCatalogStore) {
        return new CallIdentityObservationMiddleware(identityCatalogStore);
    }

    /** A2UI 流末分流器（传输层）：无配置态，仅在正文含哨兵块时动作。 */
    @Bean
    public A2uiStreamProcessor a2uiStreamProcessor() {
        return new A2uiStreamProcessor();
    }

    /** @macroui/a2ui DSL 流末分流器（传输层）：与 Google A2UI 通道并存。 */
    @Bean
    public MacroDslStreamProcessor macroDslStreamProcessor() {
        return new MacroDslStreamProcessor();
    }

    /** 四协议聚合 HTTP 入口控制器（对外唯一端点，横切关切已由运行时装配点统一承担）。 */
    @Bean
    public ConversationController conversationController(IngressGateway ingressGateway,
            ProtocolUserIdResolver protocolUserIdResolver,
            TenantResolver tenantResolver,
            TenantConfig tenantConfig,
            ObjectProvider<ShardForwarder> shardForwarder,
            A2uiStreamProcessor a2uiStreamProcessor,
            MacroDslStreamProcessor macroDslStreamProcessor) {
        // 四协议聚合的 HTTP 入口；经此唯一端点对外暴露运行时，所有横切关切已由运行时装配点统一承担。
        // shardForwarder 以 ObjectProvider 注入：standalone 形态无 bean → 空 → 本地兜底；cluster 形态装配
        // AgentForwardingRouter，按 agentId 转发到 owner 实例（RAG/技能写入因此天然单写者）。
        return new ConversationController(ingressGateway, protocolUserIdResolver, tenantResolver,
                tenantConfig, shardForwarder, a2uiStreamProcessor, macroDslStreamProcessor);
    }

    /**
     * 分片路由由部署形态派生：{@code yunxi.cluster.mode=cluster} 时自动开启，本实例仅布建命中一致性哈希环
     * 分片的 agent；{@code standalone}（默认）时全量布建（行为等同单机）。不再有独立的 shard.enabled 开关，
     * 避免"是否集群"出现双份真相。
     */

    /**
     * Nacos 命名服务 Bean：仅 cluster 形态（分片开启）时创建，供 {@link NacosBackedShardResolver} 与
     * {@link io.yunxi.app.shard.ShardInstanceRegistrar} 复用（沿用 {@code nacos-client:3.2.4}，不引 spring-cloud-alibaba）。
     * 连接参数来自 {@code yunxi.nacos.*}——服务发现的独立配置，与已删除的 ConfigCenter Nacos 后端无关。
     */
    @Bean
    @ConditionalOnProperty(name = "yunxi.cluster.mode", havingValue = "cluster")
    public NamingService shardNamingService(
            @Value("${yunxi.nacos.server-addr:127.0.0.1:8848}") String serverAddr,
            @Value("${yunxi.nacos.namespace:public}") String namespace) throws NacosException {
        Properties properties = new Properties();
        properties.setProperty("serverAddr", serverAddr);
        if (namespace != null && !namespace.isBlank()) {
            properties.setProperty("namespace", namespace);
        }
        return NacosFactory.createNamingService(properties);
    }

    /**
     * 单机（默认）形态的默认 {@link AgentShardResolver}：本实例拥有全部 agent（{@code owns} 永真），
     * 保证 {@code AgentProvisioner} 始终注入一个解析器；cluster 形态由 {@link NacosBackedShardResolver} 取代（互斥）。
     */
    @Bean
    @ConditionalOnProperty(name = "yunxi.cluster.mode", havingValue = "standalone", matchIfMissing = true)
    public AgentShardResolver allOwnsShardResolver() {
        return new AllOwnsShardResolver();
    }

    /**
     * 跨实例转发客户端 Bean：仅当分片开启时创建，供 {@link io.yunxi.app.shard.AgentForwardingRouter} 复用。
     * 超时 / 重试当前取默认，后续可在配置中开放。
     */
    @Bean
    @ConditionalOnProperty(name = "yunxi.cluster.mode", havingValue = "cluster")
    public RestClient forwardingRestClient(
            @Value("${yunxi.shard.forward.connect-timeout-ms:3000}") int connectTimeout,
            @Value("${yunxi.shard.forward.read-timeout-ms:10000}") int readTimeout) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(connectTimeout);
        factory.setReadTimeout(readTimeout);
        return RestClient.builder().requestFactory(factory).build();
    }

    /**
     * AG-UI 跨实例流式转发过滤器：在 HTTP 边界拦截 AG-UI run 端点，non-owned {@code agentId} 经
     * {@link io.yunxi.app.shard.AgentForwardingRouter} 流式转发至 owner（框架 {@code AguiRestController} 仍驱动本地处理，
     * 本过滤器零改框架 bean、零子类化——框架 AG-UI 控制器构造不可继承，无法以子类覆盖方式替换）。
     * 分片关闭时 {@link io.yunxi.app.shard.AgentForwardingRouter} bean 缺失，过滤器退化为纯透传（fail-open 本地）。
     */
    @Bean
    public FilterRegistrationBean<AguiForwardingFilter> aguiForwardingFilter(AguiProperties aguiProperties,
            ObjectProvider<AgentForwardingRouter> agentForwardingRouterProvider) {
        FilterRegistrationBean<AguiForwardingFilter> registration = new FilterRegistrationBean<>(
                new AguiForwardingFilter(agentForwardingRouterProvider, aguiProperties));
        String prefix = aguiProperties.getPathPrefix();
        registration.addUrlPatterns(prefix + "/run", prefix + "/run/*");
        registration.setName("aguiForwardingFilter");
        return registration;
    }

}
