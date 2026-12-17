package io.yunxi.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.yunxi.fabric.CrossInstanceEventBus;
import io.yunxi.fabric.InMemoryDistributedRuntimeConfig;
import io.yunxi.fabric.InProcessMessageBus;
import io.yunxi.runtime.DistributedRuntimeConfig;
import io.yunxi.runtime.MuseToolRegistrar;
import io.yunxi.intelligence.muse.sandbox.DockerSandboxRunner;
import io.yunxi.intelligence.muse.sandbox.LocalSubprocessSandboxRunner;
import io.yunxi.intelligence.muse.sandbox.SandboxRunner;
import io.yunxi.fabric.RedisSandboxExecutionGuard;
import io.yunxi.runtime.rag.DocumentChunkStore;
import io.agentscope.harness.agent.sandbox.SandboxExecutionGuard;
import io.yunxi.runtime.rag.RagToolRegistrar;
import io.yunxi.app.shard.AgentShardResolver;
import io.yunxi.observability.MetricRegistry;
import io.yunxi.observability.MicrometerMetricRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.TestPropertySource;

/**
 * 端到端验证：运行时平面（io.yunxi.runtime / io.yunxi.intelligence）经 {@code YunxiApplication} 的统一组件扫描后，
 * 各功能组件被注册并接入协议无关中间件链，且功能开关语义保持。
 *
 * <p>本测试启动完整应用上下文，是对「组件实际被加载、而非仅编译通过」的真实验证。</p>
 */
@SpringBootTest
@TestPropertySource(properties = {
        "yunxi.security.user-name=admin",
        "yunxi.security.user-password=test-secret",
        "yunxi.security.reset-admin-credential=true"
})
class RuntimePlaneWiringTest {

    @Autowired
    private ApplicationContext context;

    @Test
    void metricRegistryIsBridgedToMicrometer() {
        MetricRegistry registry = context.getBean(MetricRegistry.class);
        assertTrue(registry instanceof MicrometerMetricRegistry,
                "生产装配的 MetricRegistry 应桥接到 Micrometer，而非进程内内存实现");

        io.micrometer.core.instrument.MeterRegistry meters =
                context.getBean(io.micrometer.core.instrument.MeterRegistry.class);
        registry.incrementCounter("yunxi.wiring.probe");
        assertEquals(1.0d, meters.get("yunxi.wiring.probe").counter().count(),
                "经 MetricRegistry 记录的度量应真实进入 Micrometer registry（可被导出）");

        assertTrue(context.getEnvironment()
                        .getProperty("management.endpoints.web.exposure.include", "")
                        .contains("metrics"),
                "配置片段应把只读 metrics 端点纳入暴露清单");
        assertEquals("false", context.getEnvironment().getProperty("management.otlp.metrics.export.enabled"),
                "OTLP 指标导出默认关闭，未部署 Collector 时无外发流量");
    }

    @Test
    @SuppressWarnings("unchecked")
    void tracingUsesFrameworkNativeMiddlewareAndMetricsSeparated() {
        java.util.List<io.agentscope.core.middleware.MiddlewareBase> chain =
                (java.util.List<io.agentscope.core.middleware.MiddlewareBase>)
                        context.getBean("protocolAgnosticMiddlewares");
        // 框架原生追踪中间件应真实进入装配链；yunxi 同名平行实现应彻底消失（铁律一：命名主权）。
        assertTrue(chain.stream().anyMatch(m -> m.getClass().getName()
                        .equals("io.agentscope.core.tracing.OtelTracingMiddleware")),
                "链路追踪应改用 AgentScope-Java 框架原生 OtelTracingMiddleware");
        assertTrue(chain.stream().anyMatch(m -> m instanceof io.yunxi.runtime.middleware.InvocationMetricsMiddleware),
                "指标计数应独立为 InvocationMetricsMiddleware 中间件");
        assertFalse(chain.stream().anyMatch(m -> m.getClass().getName()
                        .equals("io.yunxi.runtime.middleware.OtelTracingMiddleware")),
                "yunxi 同名平行追踪中间件必须从装配链移除");
        assertTrue(chain.stream().anyMatch(m -> m instanceof io.yunxi.app.tenant.TenantAccessMiddleware),
                "租户准入中间件必须在协议无关链上，四协议与 IM 渠道共用同一闸门");
        assertTrue(chain.stream().anyMatch(m -> m instanceof io.yunxi.app.identity.CallIdentityObservationMiddleware),
                "调用身份观测中间件必须在协议无关链上，四协议统一在入口快照身份");
        assertTrue(context.getBeanNamesForType(io.yunxi.app.identity.IdentityCatalogStore.class).length > 0,
                "身份观测/目录存储必须装配为 bean，复用配置中心 DataSource");
    }

    @Test
    void traceIngestBridgeAssemblesAppOwnedSdkByDefault() {
        // 轨迹采集桥默认开启：装配应用自有 OpenTelemetry SDK（不注册全局单例），
        // 框架 OtelTracingMiddleware 产生的 span 经 SpanProcessor 落入轨迹存储，/v1/admin/traces 查询有数据。
        assertTrue(context.getBeanNamesForType(io.opentelemetry.sdk.trace.SdkTracerProvider.class).length > 0,
                "轨迹采集桥默认应装配 SdkTracerProvider（span → 轨迹存储）");
        assertTrue(context.getBean(io.opentelemetry.api.OpenTelemetry.class)
                        instanceof io.opentelemetry.sdk.OpenTelemetrySdk,
                "注入框架中间件的应为应用自有 SDK 实例，而非全局 no-op");
        assertTrue(context.getBean(io.yunxi.observability.TraceStore.class)
                        instanceof io.yunxi.app.observability.TenantEnrichingTraceStore,
                "轨迹出口应经租户维度装饰器包装，桥接写入点无需手工填租户");
    }

    @Test
    void ragEnabledByDefaultRegistersStoreAndToolRegistrar() {
        assertTrue(context.getBeanNamesForType(DocumentChunkStore.class).length > 0,
                "RAG 默认启用，应注册 DocumentChunkStore 实现（共享存储后端）");
        assertTrue(context.getBeanNamesForType(RagToolRegistrar.class).length > 0,
                "RAG 默认启用，应注册 RagToolRegistrar");
    }

    @Test
    void ragEnabledByDefaultRegistersToolRegistrar() {
        assertTrue(context.getBeanNamesForType(RagToolRegistrar.class).length > 0,
                "RAG 默认启用，应注册 RagToolRegistrar");
    }

    @Test
    void museEnabledByDefaultRegistersToolRegistrar() {
        assertTrue(context.getBeanNamesForType(MuseToolRegistrar.class).length > 0,
                "MUSE 默认开启，应注册 MuseToolRegistrar 实现");
    }

    @Test
    void skillJdbcEnabledByDefaultRegistersWritableRepositoryAndAdminApi() {
        // 默认部署启用框架原生 JDBC 技能仓：租户技能管理 API 可用，使用遥测按开关联动启用。
        assertEquals("true", context.getEnvironment().getProperty("yunxi.skill.jdbc.enabled"),
                "默认配置应启用框架原生可写技能后端");
        assertTrue(context.getBeanNamesForType(io.yunxi.runtime.skill.TenantRoutingSkillRepository.class).length > 0,
                "默认态应装配租户路由的可写技能仓库");
        assertTrue(context.getBeanNamesForType(io.yunxi.app.admin.SkillAdminController.class).length > 0,
                "默认态应暴露租户技能管理 API");
        assertTrue(context.getBeanNamesForType(io.yunxi.runtime.skilluse.SkillUseEventStore.class).length > 0,
                "技能仓库启用时遥测应联动装配事件存储");
        assertTrue(context.getBeanNamesForType(io.yunxi.runtime.middleware.SkillUseEventRecorder.class).length > 0,
                "技能仓库启用时遥测应联动装配事件记录中间件");
    }

    @Test
    void shardDisabledByDefaultRegistersAllOwnsResolver() {
        // 单机形态（yunxi.cluster.mode 缺失 → standalone matchIfMissing），应装配全量兜底解析器（owns 永真），
        // 保证 AgentProvisioner 始终注入一个 AgentShardResolver；NacosBackedShardResolver 不应在上下文内。
        assertTrue(context.getBeanNamesForType(AgentShardResolver.class).length == 1,
                "分片关闭时应恰好存在一个默认 AgentShardResolver");
        AgentShardResolver resolver = context.getBean(AgentShardResolver.class);
        assertTrue(resolver.owns("any-agent-id"), "默认解析器应 owns 全部 agent（fail-open 全量）");
    }

    @Test
    void standaloneModeRegistersInMemoryBackendByDefault() {
        // 缺省（未设 yunxi.cluster.mode）应等价于 standalone：装配内存兜底后端，
        // 保证无 Redis 的演示 / 开发环境零配置可启动；生产显式设 cluster 即切 Redis。
        DistributedRuntimeConfig config = context.getBean(DistributedRuntimeConfig.class);
        assertTrue(config instanceof InMemoryDistributedRuntimeConfig,
                "缺省/standalone 模式应装配 InMemoryDistributedRuntimeConfig（演示/开发零配置），实际：" + config.getClass().getName());
    }

    @Test
    void standaloneModeActivatesLocalSandboxByDefault() {
        // 缺省（未设 yunxi.cluster.mode）应等价于 standalone：装配本机子进程沙箱，
        // 保证无 docker 的开发 / 演示环境零配置可启动；生产设 cluster 即切 Docker 强隔离。
        SandboxRunner runner = context.getBean(SandboxRunner.class);
        assertTrue(runner instanceof LocalSubprocessSandboxRunner,
                "缺省/standalone 模式应装配 LocalSubprocessSandboxRunner（开发零配置），实际：" + runner.getClass().getName());
        assertTrue(!(runner instanceof DockerSandboxRunner),
                "缺省/standalone 模式不得默认启用 Docker 沙箱");
    }

    @Test
    void standaloneModeSandboxGuardIsInProcess() {
        // 缺省（未设 yunxi.cluster.mode）应等价于 standalone：沙箱守卫为进程内信号量，非 Redis 跨实例锁。
        DistributedRuntimeConfig config = context.getBean(DistributedRuntimeConfig.class);
        SandboxExecutionGuard guard = config.sandboxExecutionGuard();
        assertTrue(!(guard instanceof RedisSandboxExecutionGuard),
                "缺省/standalone 模式 sandboxExecutionGuard 应为进程内信号量（非 Redis），实际：" + guard.getClass().getName());
    }

    @Test
    void standaloneModeRegistersLocalCrossInstanceEventBus() {
        assertEquals(1, context.getBeanNamesForType(InProcessMessageBus.class).length,
                "standalone 应装配唯一的进程内瞬时广播后端");
        assertEquals(1, context.getBeanNamesForType(CrossInstanceEventBus.class).length,
                "standalone 与 cluster 必须各自提供唯一的事件门面 bean");
        assertTrue(context.getBean(CrossInstanceEventBus.class) != null, "事件门面必须可注入");
    }
}
