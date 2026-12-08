package io.yunxi.app.observability;

import static org.assertj.core.api.Assertions.assertThat;

import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

/** 契约测试：Mapper 的 SQL 必须来自 XML，禁止注解式 SQL（注解会在 addMapper 时注册 statement，掩盖 XML 缺失）。 */
class AdminAuditMapperXmlTest {

    @Test
    void insertStatementComesFromXml_notAnnotation() throws Exception {
        Configuration configuration = new Configuration(new Environment(
                "test", new JdbcTransactionFactory(), Mockito.mock(javax.sql.DataSource.class)));
        configuration.addMapper(AdminAuditMapper.class);
        new SqlSessionFactoryBuilder().build(configuration);

        assertThat(configuration.hasStatement(
                "io.yunxi.app.observability.AdminAuditMapper.insert"))
                .as("XML mapper 必须被加载，否则落库期抛 Invalid bound statement")
                .isTrue();
        assertThat(AdminAuditMapper.class.getMethod("insert", String.class, AdminAuditRow.class)
                .getAnnotations())
                .as("SQL 注解必须移除")
                .isEmpty();
    }
}
