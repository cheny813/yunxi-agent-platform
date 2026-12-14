package io.yunxi.runtime.config;

import com.zaxxer.hikari.HikariDataSource;
import io.agentscope.core.skill.repository.GitSkillRepository;
import io.agentscope.extensions.jdbc.dialect.AbstractJdbcDialect;
import io.agentscope.extensions.jdbc.skill.JdbcAgentSkillRepository;
import io.yunxi.runtime.skill.TenantRoutingSkillRepository;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/**
 * 技能仓库外部后端接线：团队 Git 只读仓库与用户 JDBC 版本化仓库。
 *
 * <p>在框架 {@code composeSkillRepositories} 的 Layer 2（marketplace / repository）层追加两类框架原生外部技能仓库，
 * 与 builtin-classpath / workspace / 用户文件系统仓库共存，遵循框架 {@code mergeRepositories}
 * 「同名校验后者胜出」语义（列表顺序：内置 &lt; 团队 Git &lt; 用户 JDBC，故 L4 用户 &gt; L3 workspace/MUSE &gt;
 * L2 内置/团队/JDBC 末位优先）。
 *
 * <ul>
 *   <li>JDBC（{@link TenantRoutingSkillRepository} 包裹 {@link JdbcAgentSkillRepository}）：
 *       用户 / MUSE 可写、版本化技能后端，复用调度 MySQL。按请求期租户路由到框架 namespace scope，
 *       无租户上下文落默认 scope。经 {@code yunxi.skill.jdbc.*} 配置；部署默认启用，可用
 *       {@code YUNXI_SKILL_JDBC_ENABLED=false} 关闭。框架基础表
 *       （store/session/snapshot）与技能表由框架 dialect 在 build() 阶段幂等建表并校验
 *       （DDL 真相在框架内，不在本仓手抄）；{@code skill-store.sql} 仅作部署期参考文档。
 *       该 bean 为 {@code @Primary} AgentSkillRepository，使 MUSE 的 SkillRefiner 写回落到当前租户的
 *       版本化 JDBC 后端。</li>
 *   <li>Git（{@link GitSkillRepository}）：团队 / 策展只读技能仓库，经 {@code yunxi.skill.git.*} 配置，
 *       默认关闭。鉴权复用系统级 git 配置（SSH 密钥 {@code ~/.ssh} / HTTPS token 凭据助手 / token 内联 URL），
 *       仓库地址由 {@code yunxi.skill.git.url} 注入。构造期仅建临时目录，首次读时按需 clone / pull，不阻塞启动。</li>
 * </ul>
 *
 * JDBC 仓库默认启用，Git 仓库默认关闭；开关关闭时不加载对应外部技能仓库。严格复用框架原生扩展，不新建 yunxi 平行抽象。
 */
@Configuration
@EnableConfigurationProperties({
        SkillRepositoryConfiguration.JdbcProperties.class,
        SkillRepositoryConfiguration.GitProperties.class
})
public class SkillRepositoryConfiguration {

    /** 技能 JDBC 仓库启用开关属性名。 */
    public static final String JDBC_ENABLED = "yunxi.skill.jdbc.enabled";
    /** 团队 Git 技能仓库启用开关属性名。 */
    public static final String GIT_ENABLED = "yunxi.skill.git.enabled";

    /** 注册技能仓库数据源（HikariCP）；仅在 JDBC 技能仓库启用时创建，销毁时关闭连接池。 */
    @Bean(destroyMethod = "close")
    @ConditionalOnProperty(name = JDBC_ENABLED, havingValue = "true")
    public DataSource skillStoreDataSource(JdbcProperties props) {
        HikariDataSource ds = new HikariDataSource();
        ds.setJdbcUrl(props.getUrl());
        ds.setUsername(props.getUsername());
        ds.setPassword(props.getPassword());
        if (props.getDriverClassName() != null) {
            ds.setDriverClassName(props.getDriverClassName());
        }
        ds.setPoolName("yunxi-skill-store");
        if (props.getMaximumPoolSize() != null) {
            ds.setMaximumPoolSize(props.getMaximumPoolSize());
        }
        return ds;
    }

    /**
     * 注册租户路由的可写 JDBC 技能仓库（{@code @Primary}，MUSE 的 SkillRefiner 写回当前租户 scope）；仅启用时创建。
     * 数据源显式取 {@code skillStoreDataSource}，避免注入 {@code @Primary} 的 ConfigCenter 连接池。
     */
    @Bean
    @Primary
    @ConditionalOnProperty(name = JDBC_ENABLED, havingValue = "true")
    public TenantRoutingSkillRepository jdbcSkillRepository(
            @Qualifier("skillStoreDataSource") DataSource dataSource, JdbcProperties props) {
        AbstractJdbcDialect dialect = AbstractJdbcDialect.from(dataSource)
                .enableSkillTables(true)
                .build();
        return new TenantRoutingSkillRepository(
                namespace -> new JdbcAgentSkillRepository(dataSource, dialect, namespace, true),
                props.getNamespace());
    }

    /** 注册团队 / 策展只读 Git 技能仓库；仅在 Git 技能仓库启用时创建。 */
    @Bean
    @ConditionalOnProperty(name = GIT_ENABLED, havingValue = "true")
    public GitSkillRepository teamSkillRepository(GitProperties props) {
        java.nio.file.Path localPath =
                props.getLocalPath() != null ? java.nio.file.Path.of(props.getLocalPath()) : null;
        return new GitSkillRepository(
                props.getUrl(), props.getBranch(), localPath, props.getSource(), props.isAutoSync());
    }

    /** JDBC 技能仓库的配置项，绑定 yunxi.skill.jdbc.*。 */
    @ConfigurationProperties("yunxi.skill.jdbc")
    public static class JdbcProperties {

        /** 是否启用 JDBC 技能仓库；部署配置默认开启。 */
        private boolean enabled = false;
        /** 技能库 JDBC 连接 URL。 */
        private String url;
        /** 技能库数据库用户名。 */
        private String username;
        /** 技能库数据库密码。 */
        private String password;
        /** JDBC 驱动类名，为 null 时由连接池按 URL 推断。 */
        private String driverClassName;
        /** 无租户上下文时使用的默认 namespace，取值与框架默认一致。 */
        private String namespace = "default";
        /** 连接池最大连接数，为 null 时用连接池默认值。 */
        private Integer maximumPoolSize;

        /** 返回是否启用 JDBC 技能仓库。 */
        public boolean isEnabled() {
            return enabled;
        }

        /** 设置是否启用 JDBC 技能仓库。 */
        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        /** 返回技能库 JDBC 连接 URL。 */
        public String getUrl() {
            return url;
        }

        /** 设置技能库 JDBC 连接 URL。 */
        public void setUrl(String url) {
            this.url = url;
        }

        /** 返回数据库用户名。 */
        public String getUsername() {
            return username;
        }

        /** 设置数据库用户名。 */
        public void setUsername(String username) {
            this.username = username;
        }

        /** 返回数据库密码。 */
        public String getPassword() {
            return password;
        }

        /** 设置数据库密码。 */
        public void setPassword(String password) {
            this.password = password;
        }

        /** 返回 JDBC 驱动类名。 */
        public String getDriverClassName() {
            return driverClassName;
        }

        /** 设置 JDBC 驱动类名。 */
        public void setDriverClassName(String driverClassName) {
            this.driverClassName = driverClassName;
        }

        /** 返回默认 namespace。 */
        public String getNamespace() {
            return namespace;
        }

        /** 设置默认 namespace。 */
        public void setNamespace(String namespace) {
            this.namespace = namespace;
        }

        /** 返回连接池最大连接数。 */
        public Integer getMaximumPoolSize() {
            return maximumPoolSize;
        }

        /** 设置连接池最大连接数。 */
        public void setMaximumPoolSize(Integer maximumPoolSize) {
            this.maximumPoolSize = maximumPoolSize;
        }
    }

    /** Git 技能仓库的配置项，绑定 yunxi.skill.git.*。 */
    @ConfigurationProperties("yunxi.skill.git")
    public static class GitProperties {

        /** 是否启用 Git 技能仓库，默认关闭。 */
        private boolean enabled = false;
        /** Git 仓库地址。 */
        private String url;
        /** 跟踪的分支名。 */
        private String branch;
        /** 本地检出路径，为 null 时使用临时目录。 */
        private String localPath;
        /** 技能来源标识。 */
        private String source;
        /** 是否自动同步（clone / pull），默认 true。 */
        private boolean autoSync = true;

        /** 返回是否启用 Git 技能仓库。 */
        public boolean isEnabled() {
            return enabled;
        }

        /** 设置是否启用 Git 技能仓库。 */
        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        /** 返回 Git 仓库地址。 */
        public String getUrl() {
            return url;
        }

        /** 设置 Git 仓库地址。 */
        public void setUrl(String url) {
            this.url = url;
        }

        /** 返回跟踪的分支名。 */
        public String getBranch() {
            return branch;
        }

        /** 设置跟踪的分支名。 */
        public void setBranch(String branch) {
            this.branch = branch;
        }

        /** 返回本地检出路径。 */
        public String getLocalPath() {
            return localPath;
        }

        /** 设置本地检出路径。 */
        public void setLocalPath(String localPath) {
            this.localPath = localPath;
        }

        /** 返回技能来源标识。 */
        public String getSource() {
            return source;
        }

        /** 设置技能来源标识。 */
        public void setSource(String source) {
            this.source = source;
        }

        /** 返回是否自动同步。 */
        public boolean isAutoSync() {
            return autoSync;
        }

        /** 设置是否自动同步。 */
        public void setAutoSync(boolean autoSync) {
            this.autoSync = autoSync;
        }
    }
}
