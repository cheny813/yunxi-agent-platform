package io.yunxi.app;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 调度能力配置（{@code yunxi.scheduler.*}）。
 *
 * <p><strong>归属</strong>：调度触发的真相在外部调度中心（Quartz JDBC JobStore 或 XXL-JOB admin），
 * 本配置只描述"连接哪个后端、用哪种存储、集群身份"，不持有任务定义副本。
 *
 * <p><strong>集群约束</strong>：{@code cluster} 模式下若启用调度，store 必须为 {@code jdbc}——
 * RAMJobStore 会让每个实例各自持有一份任务表，导致同一任务被多实例重复触发；
 * 该约束由 {@link SchedulerConfiguration#agentScheduler} 启动期 fail-fast 校验。
 *
 * <p>连接参数全部由外部占位注入（源码不含凭证），与项目配置单一真相源纪律一致。
 */
@ConfigurationProperties(prefix = "yunxi.scheduler")
public class SchedulerProperties {

    /** 是否启用调度能力；默认关闭（未配置外部调度中心时可零配置启动）。 */
    private boolean enabled = false;
    /** 调度后端：{@code harness-quartz}（默认，Quartz）或 {@code xxl-job}。 */
    private String backend = "harness-quartz";
    /** Quartz JobStore：{@code ram}（仅 standalone）或 {@code jdbc}（集群必须）。 */
    private String store = "ram";
    /** 调度器诊断标量（仅作 JobDataMap 标记，绝非 Quartz instanceName）。 */
    private String schedulerId = "";
    /** Quartz JDBC JobStore 表名前缀。 */
    private String tablePrefix = "QRTZ_";
    /** 调度库 JDBC 驱动类名。 */
    private String jdbcDriver = "com.mysql.cj.jdbc.Driver";
    /** 调度库 JDBC URL（外部占位注入）。 */
    private String jdbcUrl = "";
    /** 调度库用户名（外部占位注入）。 */
    private String jdbcUser = "";
    /** 调度库密码（外部占位注入，源码不含明文）。 */
    private String jdbcPassword = "";
    /** XXL-JOB admin 地址列表。 */
    private String xxlAdminAddresses = "";
    /** XXL-JOB 执行器 appname。 */
    private String xxlAppname = "yunxi-agent-platform";
    /** XXL-JOB 执行器端口。 */
    private int xxlPort = 9999;

    /** 是否启用调度。 */
    public boolean isEnabled() {
        return enabled;
    }

    /** 设置是否启用调度。 */
    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    /** 调度后端名。 */
    public String getBackend() {
        return backend;
    }

    /** 设置调度后端名。 */
    public void setBackend(String backend) {
        this.backend = backend;
    }

    /** Quartz JobStore 类型（ram / jdbc）。 */
    public String getStore() {
        return store;
    }

    /** 设置 JobStore 类型。 */
    public void setStore(String store) {
        this.store = store;
    }

    /** 调度器诊断 id。 */
    public String getSchedulerId() {
        return schedulerId;
    }

    /** 设置调度器诊断 id。 */
    public void setSchedulerId(String schedulerId) {
        this.schedulerId = schedulerId;
    }

    /** Quartz 表名前缀。 */
    public String getTablePrefix() {
        return tablePrefix;
    }

    /** 设置 Quartz 表名前缀。 */
    public void setTablePrefix(String tablePrefix) {
        this.tablePrefix = tablePrefix;
    }

    /** 调度库驱动。 */
    public String getJdbcDriver() {
        return jdbcDriver;
    }

    /** 设置调度库 JDBC 驱动。 */
    public void setJdbcDriver(String jdbcDriver) {
        this.jdbcDriver = jdbcDriver;
    }

    /** 调度库 URL。 */
    public String getJdbcUrl() {
        return jdbcUrl;
    }

    /** 设置调度库 JDBC URL。 */
    public void setJdbcUrl(String jdbcUrl) {
        this.jdbcUrl = jdbcUrl;
    }

    /** 调度库用户名。 */
    public String getJdbcUser() {
        return jdbcUser;
    }

    /** 设置调度库用户名。 */
    public void setJdbcUser(String jdbcUser) {
        this.jdbcUser = jdbcUser;
    }

    /** 调度库密码。 */
    public String getJdbcPassword() {
        return jdbcPassword;
    }

    /** 设置调度库密码。 */
    public void setJdbcPassword(String jdbcPassword) {
        this.jdbcPassword = jdbcPassword;
    }

    /** XXL admin 地址。 */
    public String getXxlAdminAddresses() {
        return xxlAdminAddresses;
    }

    /** 设置 XXL admin 地址。 */
    public void setXxlAdminAddresses(String xxlAdminAddresses) {
        this.xxlAdminAddresses = xxlAdminAddresses;
    }

    /** XXL 执行器 appname。 */
    public String getXxlAppname() {
        return xxlAppname;
    }

    /** 设置 XXL 执行器 appname。 */
    public void setXxlAppname(String xxlAppname) {
        this.xxlAppname = xxlAppname;
    }

    /** XXL 执行器端口。 */
    public int getXxlPort() {
        return xxlPort;
    }

    /** 设置 XXL 执行器端口。 */
    public void setXxlPort(int xxlPort) {
        this.xxlPort = xxlPort;
    }
}
