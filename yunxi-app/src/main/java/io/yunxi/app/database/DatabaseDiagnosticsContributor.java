package io.yunxi.app.database;

import io.agentscope.core.tool.Toolkit;
import io.yunxi.definition.AgentSpec;
import io.yunxi.runtime.AgentBuildContributor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 数据库诊断工具的构建期贡献点实现：把 {@link DbPoolStatsTool} 挂入 toolkit 的 {@code database}
 * 工具组（仿 RAG 工具注册范式）。
 *
 * <p>仅当 {@code yunxi.database.admin.enabled=true} 时存在实现；未启用则无本 bean，
 * 运行时统一贡献点循环拿到空列表，对 Agent 零侵入。
 */
@Component
@ConditionalOnProperty(name = "yunxi.database.admin.enabled", havingValue = "true")
public class DatabaseDiagnosticsContributor implements AgentBuildContributor {

    /** 日志器：记录诊断工具未就绪与注册成功信息。 */
    private static final Logger log = LoggerFactory.getLogger(DatabaseDiagnosticsContributor.class);

    /** 诊断工具提供者，未启用诊断时无可用 bean。 */
    private final ObjectProvider<DbPoolStatsTool> statsToolProvider;

    /** 基于诊断工具提供者构造贡献点。 */
    public DatabaseDiagnosticsContributor(ObjectProvider<DbPoolStatsTool> statsToolProvider) {
        this.statsToolProvider = statsToolProvider;
    }

    /** 创建 database 工具组并把只读诊断工具注册进去；工具未就绪时跳过。 */
    @Override
    public void contributeTools(AgentSpec spec, Toolkit toolkit) {
        DbPoolStatsTool statsTool = statsToolProvider.getIfAvailable();
        if (statsTool == null) {
            log.warn("[db-pool] 诊断工具未就绪，跳过 toolkit 注册");
            return;
        }
        toolkit.createToolGroup("database", "数据库连接池只读诊断工具", true);
        toolkit.registration().tool(statsTool).group("database").apply();
        log.info("[db-pool] 已注册数据库诊断工具组: db_pool_stats");
    }
}
