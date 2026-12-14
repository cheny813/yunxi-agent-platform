package io.yunxi.app.database;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.tool.Tool;
import java.util.Objects;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 数据库连接池只读诊断工具（智能体辅助诊断入口）。
 *
 * <p>经 AgentScope-Java {@code @Tool} 暴露为 {@code db_pool_stats}，返回与
 * {@code /v1/admin/database/stats} 管理端点同源的池运行态与数据库侧统计，供智能体读取实时状态
 * 并给出调参建议。只读：不提供任何写操作，写路径只有管理端点（由管理员确认执行）。
 *
 * <p>仅当 {@code yunxi.database.admin.enabled=true} 时装配（默认关）；未启用时无本 bean，
 * {@code DatabaseDiagnosticsContributor} 跳过注册，对 Agent 零侵入。
 */
@Component
@ConditionalOnProperty(name = "yunxi.database.admin.enabled", havingValue = "true")
public class DbPoolStatsTool {

    /** 状态汇总的唯一所有者，与管理端点同源。 */
    private final DatabasePoolManager poolManager;
    /** 汇总结果的 JSON 序列化器（工具返回值以字符串回传模型）。 */
    private final ObjectMapper mapper = new ObjectMapper();

    /** 注入池管理器。 */
    public DbPoolStatsTool(DatabasePoolManager poolManager) {
        this.poolManager = Objects.requireNonNull(poolManager, "poolManager");
    }

    /**
     * 读取连接池与数据库实时状态：各池配置值 / 生效值 / 活跃 / 空闲 / 等待线程数，
     * 以及数据库侧 max_connections 与连接分布。返回 JSON 文本。
     */
    @Tool(name = "db_pool_stats",
            description = "读取数据库连接池与 PostgreSQL 数据库的实时状态（只读）：各连接池的最大连接数/"
                    + "最小空闲数/活跃/空闲/等待线程，以及数据库 max_connections 与连接分布。"
                    + "用于诊断连接耗尽、评估池参数是否需要调整。返回 JSON 文本。")
    public String poolStats() {
        try {
            return mapper.writeValueAsString(poolManager.stats());
        } catch (Exception e) {
            return poolManager.stats().toString();
        }
    }
}
