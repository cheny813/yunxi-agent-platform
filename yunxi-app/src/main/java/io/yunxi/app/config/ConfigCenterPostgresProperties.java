package io.yunxi.app.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 应用平面。ConfigCenter 的 PostgreSQL 后端配置（{@code yunxi.config.postgres.*}）。
 *
 * <p>连接参数占位符与调度库同源（{@code POSTGRES_JDBC_URL} / {@code POSTGRES_USER} /
 * {@code POSTGRES_PASSWORD}），即平台只有一个 PostgreSQL 实例真相源——环境变量；两者用不同表前缀
 * （{@code QRTZ_} vs {@code yunxi_}）共存于同库。
 */
@ConfigurationProperties(prefix = "yunxi.config.postgres")
public class ConfigCenterPostgresProperties {

    /** ConfigCenter 表名前缀（默认 yunxi_，表名 = 前缀 + config）。 */
    private String tablePrefix = "yunxi_";

    /** JDBC URL（外部占位注入，源码不含凭证）。 */
    private String jdbcUrl = "";

    /** 数据库用户名。 */
    private String jdbcUser = "";

    /** 数据库密码。 */
    private String jdbcPassword = "";

    /** 返回 ConfigCenter 表名前缀。 */
    public String getTablePrefix() {
        return tablePrefix;
    }

    /** 设置 ConfigCenter 表名前缀。 */
    public void setTablePrefix(String tablePrefix) {
        this.tablePrefix = tablePrefix;
    }

    /** 返回 JDBC URL。 */
    public String getJdbcUrl() {
        return jdbcUrl;
    }

    /** 设置 JDBC URL。 */
    public void setJdbcUrl(String jdbcUrl) {
        this.jdbcUrl = jdbcUrl;
    }

    /** 返回数据库用户名。 */
    public String getJdbcUser() {
        return jdbcUser;
    }

    /** 设置数据库用户名。 */
    public void setJdbcUser(String jdbcUser) {
        this.jdbcUser = jdbcUser;
    }

    /** 返回数据库密码。 */
    public String getJdbcPassword() {
        return jdbcPassword;
    }

    /** 设置数据库密码。 */
    public void setJdbcPassword(String jdbcPassword) {
        this.jdbcPassword = jdbcPassword;
    }
}
