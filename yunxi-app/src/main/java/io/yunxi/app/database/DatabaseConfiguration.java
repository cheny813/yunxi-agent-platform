package io.yunxi.app.database;

import com.zaxxer.hikari.HikariDataSource;
import io.yunxi.config.ConfigCenter;
import io.yunxi.fabric.CrossInstanceEventBus;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 数据库连接池热调参装配：受管池注册表（ConfigCenter 主池 + 可选技能库池）、池参数管理器。
 *
 * <p>受管池名单来自真实装配的 Hikari 连接池（按池名注册，装配期确定，不硬编码白名单）；
 * 未装配的池（如技能库关闭）自然不在名单内，管理端写入未知池名会被拒绝。
 */
@Configuration
public class DatabaseConfiguration {

    /** 注册池参数热调参管理器：ConfigCenter 主池必在，技能库池可选。 */
    @Bean
    public DatabasePoolManager databasePoolManager(
            ConfigCenter configCenter,
            @Qualifier("configCenterDataSource") DataSource configCenterDataSource,
            ObjectProvider<DataSource> skillStoreDataSource,
            ObjectProvider<CrossInstanceEventBus> eventBusProvider) {
        Map<String, HikariDataSource> pools = new LinkedHashMap<>();
        if (configCenterDataSource instanceof HikariDataSource hikari) {
            pools.put(hikari.getPoolName(), hikari);
        }
        DataSource skillStore = skillStoreDataSource.getIfAvailable();
        if (skillStore instanceof HikariDataSource hikari) {
            pools.put(hikari.getPoolName(), hikari);
        }
        return new DatabasePoolManager(Objects.requireNonNull(pools, "pools"),
                configCenter, configCenterDataSource, eventBusProvider);
    }
}
