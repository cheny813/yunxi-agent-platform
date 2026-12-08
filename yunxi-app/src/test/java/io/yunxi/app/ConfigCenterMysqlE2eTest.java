package io.yunxi.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.yunxi.app.config.JdbcBackedConfigCenter;
import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.Tenant;
import io.yunxi.definition.TenantStatus;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * ConfigCenter MySQL 后端真实端到端（默认启用，测试库 {@code yunxi_test_config}）。
 *
 * <p>用本机 Docker MySQL 8.0 验证：唯一真相源能完整启动 Spring 上下文、写入真实落库、
 * 独立 JDBC 连接可回读（单一真相源可自证）、租户状态内存镜像生效。与普通单测共享测试库，
 * 用 UUID 前缀隔离条目、finally 清理，不污染其它测试。</p>
 */
@SpringBootTest(properties = {
        "yunxi.security.user-name=admin",
        "yunxi.security.user-password=test-secret",
        "yunxi.config.backend=mysql",
        "yunxi.config.mysql.jdbc-url=jdbc:mysql://127.0.0.1:3306/yunxi_test_config?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC",
        "yunxi.config.mysql.jdbc-user=root",
        "yunxi.config.mysql.jdbc-password=root"
})
class ConfigCenterMysqlE2eTest {

    private static final String JDBC_URL =
            "jdbc:mysql://127.0.0.1:3306/yunxi_test_config?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC";

    @Autowired
    private ConfigCenter configCenter;

    /** 变更日志表与配置写同事务，E2E 库须先具备该表。 */
    @BeforeAll
    static void ensureChangeLogTable() throws Exception {
        try (Connection c = DriverManager.getConnection(JDBC_URL, "root", "root");
             java.sql.Statement st = c.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS yunxi_config_change_log ("
                    + "seq BIGINT AUTO_INCREMENT PRIMARY KEY, kind VARCHAR(64) NOT NULL, "
                    + "item_id VARCHAR(255) NOT NULL, op VARCHAR(16) NOT NULL, ts VARCHAR(64) NOT NULL, "
                    + "KEY idx_kind_seq (kind, seq))");
        }
    }

    @Test
    void mysqlBackend_writesPersistToRealDb_andMemoryImageServesReads() throws Exception {
        assertInstanceOf(JdbcBackedConfigCenter.class, configCenter,
                "backend=mysql 必须装配 JdbcBackedConfigCenter");
        assertTrue(configCenter.isSharedAcrossInstances());

        String tenantId = "e2e-" + UUID.randomUUID().toString().substring(0, 8);
        try {
            // 写入：落 MySQL + 更新内存镜像
            configCenter.registerTenant(Tenant.active(tenantId, "E2E 机构"));

            // 读路径：内存镜像命中
            assertEquals(TenantStatus.ACTIVE, configCenter.getTenant(tenantId).orElseThrow().status());

            // 单一真相源可自证：独立 JDBC 连接能回读同一行
            try (Connection c = DriverManager.getConnection(JDBC_URL, "root", "root");
                 PreparedStatement ps = c.prepareStatement(
                         "SELECT payload FROM yunxi_config WHERE kind='tenant' AND item_id=?")) {
                ps.setString(1, tenantId);
                try (ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next(), "写入必须在真实 MySQL 表中可回读");
                    assertTrue(rs.getString(1).contains(tenantId), "payload 必须含刚写入的租户 ID");
                }
            }
        } finally {
            // 清理 E2E 数据，避免污染库
            try (Connection c = DriverManager.getConnection(JDBC_URL, "root", "root");
                 PreparedStatement ps = c.prepareStatement(
                         "DELETE FROM yunxi_config WHERE kind='tenant' AND item_id=?")) {
                ps.setString(1, tenantId);
                ps.executeUpdate();
            }
        }
    }
}
