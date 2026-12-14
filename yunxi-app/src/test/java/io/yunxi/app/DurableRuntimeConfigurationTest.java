package io.yunxi.app;

import static org.assertj.core.api.Assertions.assertThat;

import io.agentscope.core.agui.registry.AguiAgentRegistry;
import io.agentscope.durable.DurableRuntime;
import io.agentscope.durable.SessionBackend;
import io.yunxi.runtime.DefaultExecutionFacade;
import io.yunxi.runtime.tenant.TenantConfig;
import java.nio.file.Path;
import java.time.Duration;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * 验证 Durable 基础设施装配：功能开关两态、bean 集合、启动与关闭生命周期，
 * 以及集群必须使用独立 Postgres DataSource 而非 ConfigCenter 的数据库连接池。
 */
class DurableRuntimeConfigurationTest {

    @TempDir
    Path tempDir;

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withUserConfiguration(DurableRuntimeConfiguration.class)
                .withBean(io.yunxi.runtime.AgentDefinitionLoader.class,
                        () -> org.mockito.Mockito.mock(io.yunxi.runtime.AgentDefinitionLoader.class))
                .withBean(io.yunxi.runtime.AgentConfigurer.class,
                        () -> org.mockito.Mockito.mock(io.yunxi.runtime.AgentConfigurer.class))
                .withBean(DefaultExecutionFacade.class,
                        () -> org.mockito.Mockito.mock(DefaultExecutionFacade.class))
                // 切流片段持有者/装载器依赖配置平面；用内存实现，片段缺省时装载器回落 yml 种子。
                .withBean(io.yunxi.config.ConfigCenter.class, io.yunxi.config.InMemoryConfigCenter::new)
                .withBean(TenantConfig.class, () -> TenantConfig.DISABLED)
                .withBean(io.yunxi.observability.MetricRegistry.class,
                        () -> new io.yunxi.observability.MetricRegistry() {
                            @Override
                            public void incrementCounter(String name) {
                                // 装配测试不校验指标
                            }

                            @Override
                            public void recordGauge(String name, double value) {
                                // 装配测试不校验 gauge
                            }

                            @Override
                            public io.yunxi.observability.MetricSnapshot snapshot() {
                                return new io.yunxi.observability.MetricSnapshot(
                                        java.util.Map.of(), java.util.Map.of(), java.time.Instant.now());
                            }
                        });
    }

    /** 功能默认关闭：不得创建任何 Durable bean，也不得触碰 Postgres 数据源。 */
    @Test
    void flagOffCreatesNoDurableBeans() {
        runner().withPropertyValues("yunxi.durable.enabled=false")
                .run(context -> {
                    assertThat(context).doesNotHaveBean(DurableRuntime.class);
                    assertThat(context).doesNotHaveBean(SessionBackend.class);
                    assertThat(context).doesNotHaveBean(DurableCommandGateway.class);
                    assertThat(context).doesNotHaveBean(DurableExecutionRouter.class);
                    assertThat(context).doesNotHaveBean("durableDataSource");
                });
    }

    /** standalone：LocalBackend + DurableRuntime + gateway，ApplicationReadyEvent 触发 start。 */
    @Test
    void standaloneFlagOnCreatesBeansAndDrivesLifecycle() {
        runner().withPropertyValues(
                        "yunxi.durable.enabled=true",
                        "yunxi.cluster.mode=standalone",
                        "yunxi.durable.local-directory=" + tempDir.resolve("durable"))
                .run(context -> {
                    assertThat(context).hasSingleBean(SessionBackend.class);
                    assertThat(context).hasSingleBean(DurableRuntime.class);
                    assertThat(context).hasSingleBean(DurableCommandGateway.class);
                    assertThat(context).hasSingleBean(DurableExecutionRouter.class);
                    assertThat(context).doesNotHaveBean("durableDataSource");

                    SessionBackend backend = context.getBean(SessionBackend.class);
                    assertThat(backend.capabilities().storage()).containsIgnoringCase("sqlite");

                    context.publishEvent(new ApplicationReadyEvent(
                            new SpringApplication(), new String[0],
                            context.getSourceApplicationContext(), Duration.ZERO));
                    DurableRuntimeConfiguration.DurableLifecycle lifecycle =
                            context.getBean(DurableRuntimeConfiguration.DurableLifecycle.class);
                    assertThat(lifecycle.started()).isTrue();
                    assertThat(lifecycle.closed()).isFalse();

                    context.close();
                    assertThat(lifecycle.closed()).isTrue();
                });
    }

    /** cluster：后端必须是框架原生 PostgresBackend，且使用独立声明的 durable DataSource。 */
    @Test
    void clusterFlagOnUsesPostgresBackendAndSeparateDataSource() {
        DataSource durableDataSource = org.mockito.Mockito.mock(
                DataSource.class, org.mockito.Answers.RETURNS_DEEP_STUBS);
        runner().withBean("durableDataSource", DataSource.class, () -> durableDataSource)
                .withPropertyValues(
                        "yunxi.durable.enabled=true",
                        "yunxi.cluster.mode=cluster",
                        "yunxi.durable.initialize-schema=false")
                .run(context -> {
                    SessionBackend backend = context.getBean(SessionBackend.class);
                    assertThat(backend.capabilities().storage()).containsIgnoringCase("postgres");
                    assertThat(backend).isInstanceOf(SessionBackend.class);
                    assertThat(context.getBean("durableDataSource")).isSameAs(durableDataSource);
                    assertThat(context.getBean(DurableRuntime.class)).isNotNull();
                });
    }
}
