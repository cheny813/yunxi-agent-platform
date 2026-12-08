package io.yunxi.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.yunxi.app.config.ConfigCenterMysqlProperties;
import io.yunxi.app.config.JdbcBackedConfigCenter;
import io.yunxi.config.ConfigCenter;
import io.yunxi.config.ConfigRevisionGate;
import io.yunxi.fabric.CrossInstanceEventBus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/**
 * ConfigCenter 后端装配门禁：生产唯一真相源 = MySQL，非 mysql 取值 fail-fast。
 */
class ConfigCenterBackendWiringTest {

    private static ConfigCenterMysqlProperties props(String url) {
        ConfigCenterMysqlProperties p = new ConfigCenterMysqlProperties();
        p.setJdbcUrl(url);
        p.setJdbcUser("root");
        p.setJdbcPassword("root");
        p.setTablePrefix("yunxi_");
        return p;
    }

    private static ObjectProvider<CrossInstanceEventBus> noBus() {
        return new ObjectProvider<>() {
            @Override
            public CrossInstanceEventBus getObject(Object... args) {
                return null;
            }

            @Override
            public CrossInstanceEventBus getIfAvailable() {
                return null;
            }
        };
    }

    @Test
    void defaultBackendIsSingleMysql() {
        ConfigCenter center = new RuntimeConfiguration().configCenter("mysql", props("jdbc:mysql://127.0.0.1:3306/yunxi_test_config"), new RuntimeConfiguration().configCenterDataSource(props("jdbc:mysql://127.0.0.1:3306/yunxi_test_config")), noBus(), ConfigRevisionGate.noOp());

        assertInstanceOf(JdbcBackedConfigCenter.class, center);
    }

    @Test
    void blankBackendDefaultsToMysql() {
        ConfigCenter center = new RuntimeConfiguration().configCenter(null, props("jdbc:mysql://127.0.0.1:3306/yunxi_test_config"), new RuntimeConfiguration().configCenterDataSource(props("jdbc:mysql://127.0.0.1:3306/yunxi_test_config")), noBus(), ConfigRevisionGate.noOp());

        assertInstanceOf(JdbcBackedConfigCenter.class, center);
    }

    @Test
    void nacosBackendIsRejected() {
        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> new RuntimeConfiguration().configCenter("nacos", props("jdbc:mysql://127.0.0.1:3306/yunxi_test_config"), new RuntimeConfiguration().configCenterDataSource(props("jdbc:mysql://127.0.0.1:3306/yunxi_test_config")), noBus(), ConfigRevisionGate.noOp()));

        assertTrue(error.getMessage().contains("只支持 mysql"));
    }

    @Test
    void memoryBackendIsRejected() {
        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> new RuntimeConfiguration().configCenter("memory", props("jdbc:mysql://127.0.0.1:3306/yunxi_test_config"), new RuntimeConfiguration().configCenterDataSource(props("jdbc:mysql://127.0.0.1:3306/yunxi_test_config")), noBus(), ConfigRevisionGate.noOp()));

        assertTrue(error.getMessage().contains("只支持 mysql"));
    }

    @Test
    void missingJdbcUrlFailsFast() {
        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> new RuntimeConfiguration().configCenterDataSource(props("")));

        assertEquals("未配置 MYSQL_JDBC_URL：ConfigCenter 无法连接 MySQL 权威库", error.getMessage());
    }
}
