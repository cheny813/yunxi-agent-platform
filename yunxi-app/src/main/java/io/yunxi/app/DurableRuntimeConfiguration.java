package io.yunxi.app;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.agentscope.durable.DurableRuntime;
import io.agentscope.durable.DurableTypes.ThreadBinding;
import io.agentscope.durable.SessionBackend;
import io.agentscope.durable.agentscope.AgentScopeAdapter;
import io.agentscope.durable.codec.agentscope.AgentScopeCheckpoints;
import io.agentscope.extensions.durable.jdbc.LocalBackend;
import io.agentscope.extensions.durable.jdbc.PostgresBackend;
import io.yunxi.runtime.NoSuchAgentException;
import io.yunxi.runtime.middleware.DurableInvocationContextMiddleware;
import io.yunxi.runtime.tenant.InvocationContext;
import io.yunxi.runtime.tenant.TenantConfig;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;

/**
 * Durable 统一执行内核的基础设施装配。仅在 {@code yunxi.durable.enabled=true} 时创建任何 Durable bean；
 * 默认关闭时运行时完全沿用既有执行路径。
 *
 * <p>集群使用框架原生 {@link PostgresBackend} 与独立声明的 Postgres 连接池，不复用 ConfigCenter 的 MySQL
 * {@code @Primary} 数据源；standalone 使用框架原生 {@link LocalBackend}。
 */
@Configuration
@ConditionalOnProperty(prefix = "yunxi.durable", name = "enabled", havingValue = "true")
public class DurableRuntimeConfiguration {

    private final ObjectProvider<DurableLifecycle> lifecycleProvider;

    DurableRuntimeConfiguration(ObjectProvider<DurableLifecycle> lifecycleProvider) {
        this.lifecycleProvider = Objects.requireNonNull(lifecycleProvider, "lifecycleProvider");
    }

    /** 应用关闭时的排空与生命周期状态；由 Spring 容器负责关闭。 */
    public static final class DurableLifecycle implements AutoCloseable {
        private final DurableRuntime runtime;
        private final long drainGraceMillis;
        private final AtomicBoolean started = new AtomicBoolean();
        private final AtomicBoolean closed = new AtomicBoolean();

        DurableLifecycle(DurableRuntime runtime, long drainGraceMillis) {
            this.runtime = Objects.requireNonNull(runtime, "runtime");
            this.drainGraceMillis = drainGraceMillis;
        }

        public boolean started() {
            return started.get();
        }

        /** 生命周期是否已关闭，只反映闭门动作是否执行。 */
        public boolean closed() {
            return closed.get();
        }

        void start() {
            if (started.compareAndSet(false, true)) {
                runtime.start();
            }
        }

        /** drain 在途 Turn 后关闭运行时，重复关闭直接返回。 */
        @Override
        public void close() {
            if (!closed.compareAndSet(false, true)) {
                return;
            }
            try {
                runtime.drain(Duration.ofMillis(drainGraceMillis));
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } finally {
                runtime.close();
            }
        }
    }

    /** 独立 Postgres 连接池；仅集群形态使用，生产建表由部署脚本完成。 */
    @Bean(name = "durableDataSource", destroyMethod = "close")
    @ConditionalOnProperty(prefix = "yunxi.cluster", name = "mode", havingValue = "cluster")
    @ConditionalOnMissingBean(name = "durableDataSource")
    DataSource durableDataSource(
            @Value("${yunxi.durable.datasource.jdbc-url:}") String jdbcUrl,
            @Value("${yunxi.durable.datasource.username:}") String username,
            @Value("${yunxi.durable.datasource.password:}") String password) {
        if (jdbcUrl == null || jdbcUrl.isBlank()) {
            throw new IllegalStateException(
                    "yunxi.durable.enabled=true 且 cluster 形态时必须配置 yunxi.durable.datasource.jdbc-url");
        }
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(jdbcUrl);
        config.setUsername(username);
        config.setPassword(password);
        config.setDriverClassName("org.postgresql.Driver");
        config.setPoolName("yunxi-durable-pool");
        config.setMaximumPoolSize(8);
        return new HikariDataSource(config);
    }

    /** SessionBackend：cluster → PostgresBackend，standalone → LocalBackend。 */
    @Bean
    SessionBackend durableSessionBackend(
            @Value("${yunxi.cluster.mode:standalone}") String clusterMode,
            @Value("${yunxi.durable.local-directory:./tmp/durable}") String localDirectory,
            @Value("${yunxi.durable.initialize-schema:false}") boolean initializeSchema,
            @Qualifier("durableDataSource") ObjectProvider<DataSource> dataSource) {
        if ("cluster".equalsIgnoreCase(clusterMode == null ? "" : clusterMode.trim())) {
            DataSource durable = dataSource.getIfAvailable();
            if (durable == null) {
                throw new IllegalStateException("cluster 形态缺少 durableDataSource Bean");
            }
            return PostgresBackend.builder()
                    .dataSource(durable)
                    .initializeSchema(initializeSchema)
                    .build();
        }
        try {
            Path directory = Path.of(localDirectory).toAbsolutePath().normalize();
            Files.createDirectories(directory);
            return LocalBackend.open(directory);
        } catch (java.io.IOException error) {
            throw new IllegalStateException("无法创建 Durable 本地存储目录: " + localDirectory, error);
        }
    }

    /** Harness 执行边界的唯一标识；definitionVersion 承载 agentId。 */
    public static final String HARNESS_NAME = "yunxi-durable-harness";

    /**
     * 框架原生 Harness 执行边界：每次 claim 经框架 AgentScopeAdapter 从同一 AgentSpec 重建调用实例
     * （journalEnabled / threadJournalStore / executionHostHandlesAsyncWork 由框架安装），工具执行接入
     * 框架 Executor / ExecutionRecovery；工具结果不可确认时 Turn 进入 WAITING 等待宿主证据对账。
     * 身份从 Durable 会话元数据恢复并写入 RuntimeContext typed bag，由
     * {@code DurableInvocationContextMiddleware} 在 onAgent 重建订阅链身份。
     */
    @Bean
    AgentScopeAdapter durableAgentScopeAdapter(
            io.yunxi.runtime.AgentDefinitionLoader agentDefinitionLoader,
            io.yunxi.runtime.AgentConfigurer agentConfigurer,
            SessionBackend sessionBackend) {
        return AgentScopeAdapter.forHarness(binding -> {
            String agentId = binding.definition().definitionVersion();
            io.yunxi.definition.AgentSpec spec = agentDefinitionLoader.loadSpec(agentId)
                    .orElseThrow(() -> new NoSuchAgentException(agentId));
            InvocationContext identity = DurableSessionIdentity.invocation(
                    sessionBackend.session(binding.definition().key().session()).metadata());
            if (identity != null) {
                binding.context().put(DurableInvocationContextMiddleware.CONTEXT_KEY, identity);
            }
            return agentConfigurer.prepareBuilder(spec).builder();
        }, List.of());
    }

    /** DurableRuntime：所有 Turn 的唯一执行状态所有者。 */
    @Bean(destroyMethod = "close")
    DurableRuntime durableRuntime(SessionBackend backend, AgentScopeAdapter adapter) {
        return DurableRuntime.builder()
                .backend(backend)
                .resolver(HARNESS_NAME, spec -> adapter)
                .definitionResolver((key, name) -> new ThreadBinding(
                        HARNESS_NAME, name, adapter.capabilities().stateVersion()))
                .checkpoints(HARNESS_NAME, AgentScopeCheckpoints::restore)
                .build();
    }

    /** 执行内核的 Durable 实现：由路由器按租户选择，不直接成为全局首选。 */
    @Bean
    DurableCommandGateway durableCommandGateway(
            DurableRuntime runtime, TenantConfig tenantConfig,
            io.yunxi.observability.MetricRegistry metricRegistry) {
        return new DurableCommandGateway(runtime, tenantConfig, metricRegistry);
    }

    /** 启动期切流默认策略：片段缺失时回落值（yml 仅作首启种子）。 */
    private static DurableCutoverPolicy startupCutoverPolicy(boolean cutoverAll, String cutoverTenants) {
        Set<String> tenants = Arrays.stream(cutoverTenants.split(","))
                .map(String::trim)
                .filter(tenant -> !tenant.isEmpty())
                .collect(Collectors.toSet());
        return new DurableCutoverPolicy(cutoverAll, tenants);
    }

    /** 切流策略持有者：唯一运行期可换引用，供 router 每次决策读取。 */
    @Bean
    DurableCutoverPolicyHolder durableCutoverPolicyHolder(
            @Value("${yunxi.durable.cutover-all:false}") boolean cutoverAll,
            @Value("${yunxi.durable.cutover-tenants:}") String cutoverTenants) {
        return new DurableCutoverPolicyHolder(startupCutoverPolicy(cutoverAll, cutoverTenants));
    }

    /** 切流片段装载器：构造期装载 + 订阅广播重载，经持有者热生效（失败沿用旧策略）。 */
    @Bean
    io.yunxi.app.config.DurableCutoverManager durableCutoverManager(
            io.yunxi.config.ConfigCenter configCenter,
            DurableCutoverPolicyHolder holder,
            @Value("${yunxi.durable.cutover-all:false}") boolean cutoverAll,
            @Value("${yunxi.durable.cutover-tenants:}") String cutoverTenants,
            ObjectProvider<io.yunxi.fabric.CrossInstanceEventBus> eventBusProvider) {
        return new io.yunxi.app.config.DurableCutoverManager(
                configCenter, holder, startupCutoverPolicy(cutoverAll, cutoverTenants), eventBusProvider);
    }

    /** 唯一执行切流边界：切换租户走 Durable，其余租户沿用既有执行链。 */
    @Bean
    @org.springframework.context.annotation.Primary
    DurableExecutionRouter durableExecutionRouter(
            io.yunxi.runtime.DefaultExecutionFacade legacyExecutor,
            DurableCommandGateway durableExecutor,
            TenantConfig tenantConfig,
            DurableCutoverPolicyHolder cutover) {
        return new DurableExecutionRouter(legacyExecutor, durableExecutor, cutover, tenantConfig);
    }

    @Bean(destroyMethod = "close")
    DurableLifecycle durableLifecycle(
            DurableRuntime runtime,
            @Value("${yunxi.durable.drain-grace-ms:5000}") long drainGraceMillis) {
        return new DurableLifecycle(runtime, drainGraceMillis);
    }

    /** 应用就绪后启动 Durable 后台调度；关闭时先 drain 再 close。 */
    @EventListener(ApplicationReadyEvent.class)
    public void startDurable(ApplicationReadyEvent event) {
        lifecycleProvider.getObject().start();
    }
}
