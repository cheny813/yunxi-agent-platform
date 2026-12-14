package io.yunxi.app.database;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.zaxxer.hikari.HikariDataSource;
import io.yunxi.config.ConfigCenter;
import io.yunxi.config.ConfigFragment;
import io.yunxi.fabric.CrossInstanceEventBus;
import io.yunxi.fabric.CrossInstanceEventType;
import io.yunxi.fabric.InProcessMessageBus;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

/**
 * 池参数热应用契约：片段写入后即时改池运行参数；片段缺失不动池；坏条目跳过不影响其它池；
 * 广播事件触发重载。经 H2 连接池验证（HikariCP 运行期 setter 官方支持运行中池）。
 */
class DatabasePoolManagerTest {

    private HikariDataSource poolA;
    private HikariDataSource poolB;

    @AfterEach
    void tearDown() {
        closeQuietly(poolA);
        closeQuietly(poolB);
    }

    private Map<String, HikariDataSource> pools() {
        poolA = h2Pool("yunxi-config-center-pool");
        poolB = h2Pool("yunxi-skill-store");
        Map<String, HikariDataSource> map = new LinkedHashMap<>();
        map.put("yunxi-config-center-pool", poolA);
        map.put("yunxi-skill-store", poolB);
        return map;
    }

    private static HikariDataSource h2Pool(String name) {
        HikariDataSource ds = new HikariDataSource();
        ds.setJdbcUrl("jdbc:h2:mem:poolmgr-" + name + "-" + System.nanoTime()
                + ";DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE");
        ds.setUsername("sa");
        ds.setPassword("");
        ds.setPoolName(name);
        // 建立首个连接，让 Hikari 完成启动期数值校验（未启动时 getter 返回未校验的 -1）。
        try (java.sql.Connection ignored = ds.getConnection()) {
            // 仅启动池
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException("H2 测试池启动失败", e);
        }
        return ds;
    }

    private static void closeQuietly(HikariDataSource ds) {
        if (ds != null) {
            ds.close();
        }
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<CrossInstanceEventBus> providerOf(CrossInstanceEventBus bus) {
        ObjectProvider<CrossInstanceEventBus> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(bus);
        return provider;
    }

    private static ConfigCenter configCenterWith(ConfigFragment fragment) {
        ConfigCenter configCenter = mock(ConfigCenter.class);
        when(configCenter.getFragment(PoolTuning.FRAGMENT_ID)).thenReturn(fragment);
        return configCenter;
    }

    @Test
    void applyStoredTuning_resizesPoolsImmediately() {
        Map<String, HikariDataSource> pools = pools();
        ConfigCenter configCenter = configCenterWith(new ConfigFragment(
                PoolTuning.FRAGMENT_ID, PoolTuning.FRAGMENT_KIND,
                PoolTuning.toContent(java.util.List.of(
                        new PoolTuning("yunxi-config-center-pool", 3, 1),
                        new PoolTuning("yunxi-skill-store", 12, 2)))));
        DatabasePoolManager manager = new DatabasePoolManager(
                pools, configCenter, poolA, providerOf(null));

        assertThat(poolA.getMaximumPoolSize()).isEqualTo(3);
        assertThat(poolA.getMinimumIdle()).isEqualTo(1);
        assertThat(poolB.getMaximumPoolSize()).isEqualTo(12);
        assertThat(poolB.getMinimumIdle()).isEqualTo(2);
        assertThat(manager.managedPoolNames()).containsExactlyInAnyOrder(
                "yunxi-config-center-pool", "yunxi-skill-store");
    }

    @Test
    void noStoredFragment_poolsKeepAssemblyDefaults() {
        Map<String, HikariDataSource> pools = pools();
        ConfigCenter configCenter = mock(ConfigCenter.class);
        when(configCenter.getFragment(PoolTuning.FRAGMENT_ID))
                .thenThrow(new IllegalArgumentException("unknown fragment: " + PoolTuning.FRAGMENT_ID));
        new DatabasePoolManager(pools, configCenter, poolA, providerOf(null));

        assertThat(poolA.getMaximumPoolSize()).isEqualTo(10);
        assertThat(poolA.getMinimumIdle()).isEqualTo(10);
    }

    @Test
    void invalidEntry_skipped_validPoolStillApplied() {
        Map<String, HikariDataSource> pools = pools();
        ConfigCenter configCenter = configCenterWith(new ConfigFragment(
                PoolTuning.FRAGMENT_ID, PoolTuning.FRAGMENT_KIND,
                Map.of("pools", Map.of(
                        "yunxi-config-center-pool", Map.of("maximumPoolSize", 2, "minimumIdle", 1),
                        "yunxi-skill-store", Map.of("maximumPoolSize", 0)))));
        new DatabasePoolManager(pools, configCenter, poolA, providerOf(null));

        assertThat(poolA.getMaximumPoolSize()).isEqualTo(2);
        assertThat(poolB.getMaximumPoolSize()).isEqualTo(10);
    }

    @Test
    void unknownPoolInFragment_ignored() {
        Map<String, HikariDataSource> pools = pools();
        ConfigCenter configCenter = configCenterWith(new ConfigFragment(
                PoolTuning.FRAGMENT_ID, PoolTuning.FRAGMENT_KIND,
                PoolTuning.toContent(java.util.List.of(new PoolTuning("ghost-pool", 5, 1)))));
        new DatabasePoolManager(pools, configCenter, poolA, providerOf(null));

        assertThat(poolA.getMaximumPoolSize()).isEqualTo(10);
    }

    @Test
    void invalidationBroadcast_triggersReload() {
        Map<String, HikariDataSource> pools = pools();
        ConfigCenter configCenter = mock(ConfigCenter.class);
        when(configCenter.getFragment(PoolTuning.FRAGMENT_ID))
                .thenThrow(new IllegalArgumentException("unknown fragment"))
                .thenReturn(new ConfigFragment(
                        PoolTuning.FRAGMENT_ID, PoolTuning.FRAGMENT_KIND,
                        PoolTuning.toContent(java.util.List.of(
                                new PoolTuning("yunxi-config-center-pool", 4, 1)))));
        CrossInstanceEventBus bus = new CrossInstanceEventBus(new InProcessMessageBus());
        new DatabasePoolManager(pools, configCenter, poolA, providerOf(bus));

        assertThat(poolA.getMaximumPoolSize()).isEqualTo(10);

        bus.publish(io.yunxi.fabric.CrossInstanceEvent.of(
                CrossInstanceEventType.AGENT_DEF_CHANGED, Map.of(), "test"));

        long deadline = System.currentTimeMillis() + 2000;
        while (poolA.getMaximumPoolSize() != 4 && System.currentTimeMillis() < deadline) {
            Thread.onSpinWait();
        }
        assertThat(poolA.getMaximumPoolSize()).isEqualTo(4);
    }

    @Test
    void poolConfig_reportsConfiguredAndEffective() {
        Map<String, HikariDataSource> pools = pools();
        ConfigCenter configCenter = configCenterWith(new ConfigFragment(
                PoolTuning.FRAGMENT_ID, PoolTuning.FRAGMENT_KIND,
                PoolTuning.toContent(java.util.List.of(
                        new PoolTuning("yunxi-config-center-pool", 3, 1)))));
        DatabasePoolManager manager = new DatabasePoolManager(
                pools, configCenter, poolA, providerOf(null));

        Map<String, Object> config = manager.poolConfig();

        assertThat(config).containsKey("pools");
        assertThat(config.get("pools").toString())
                .contains("configuredMaximumPoolSize=3")
                .contains("configuredMinimumIdle=1")
                .contains("effectiveMaximumPoolSize=3")
                .contains("effectiveMinimumIdle=1");
    }

    @Test
    void stats_reportsPoolRuntimeAndOmitsUnavailableDatabaseSection() {
        Map<String, HikariDataSource> pools = pools();
        // H2 无 pg_settings/pg_stat_activity：数据库段整体降级缺失，池段照常返回。
        DatabasePoolManager manager = new DatabasePoolManager(
                pools, mock(ConfigCenter.class), poolA, providerOf(null));

        Map<String, Object> stats = manager.stats();

        assertThat(stats).containsKey("pools");
        assertThat(stats.get("pools").toString()).contains("yunxi-config-center-pool");
        assertThat(stats.get("database")).isEqualTo("unavailable");
    }
}
