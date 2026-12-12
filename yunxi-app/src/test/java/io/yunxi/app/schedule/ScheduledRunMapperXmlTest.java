package io.yunxi.app.schedule;

import static org.assertj.core.api.Assertions.assertThat;

import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

/** 契约测试：调度记录 Mapper 的 SQL 必须来自 XML，禁止注解式 SQL；保留期清理必须分批删除。 */
class ScheduledRunMapperXmlTest {

    @Test
    void statementsComeFromXml_notAnnotation() throws Exception {
        Configuration configuration = new Configuration(new Environment(
                "test", new JdbcTransactionFactory(), Mockito.mock(javax.sql.DataSource.class)));
        configuration.addMapper(ScheduledRunMapper.class);
        new SqlSessionFactoryBuilder().build(configuration);

        assertThat(configuration.hasStatement("io.yunxi.app.schedule.ScheduledRunMapper.insert"))
                .as("XML insert 语句必须被加载，否则落库期抛 Invalid bound statement")
                .isTrue();
        assertThat(configuration.hasStatement("io.yunxi.app.schedule.ScheduledRunMapper.query"))
                .as("XML 查询语句必须被加载")
                .isTrue();
        assertThat(configuration.hasStatement("io.yunxi.app.schedule.ScheduledRunMapper.purgeBefore"))
                .as("XML 保留期清理语句必须被加载")
                .isTrue();
        assertThat(ScheduledRunMapper.class.getMethod("insert", String.class, ScheduledRunRow.class)
                .getAnnotations())
                .as("SQL 注解必须移除")
                .isEmpty();
    }

    /** 内容级契约：分页查询必须强制 tenant_id 谓词（动态 if 只能追加条件，不能替代租户过滤）。 */
    @Test
    void queryXmlKeepsMandatoryTenantPredicate() throws Exception {
        String xml = java.nio.file.Files.readString(java.nio.file.Path.of(
                "src/main/resources/io/yunxi/app/schedule/ScheduledRunMapper.xml"));
        int queryStart = xml.indexOf("<select id=\"query\"");
        int queryEnd = xml.indexOf("</select>", queryStart);
        String queryBlock = xml.substring(queryStart, queryEnd);
        assertThat(queryBlock).contains("WHERE tenant_id = #{q.tenantId}");
    }

    /** 内容级契约：保留期清理必须主键子查询分批删除（单条无界 DELETE 在大表上产生长事务与长锁）。 */
    @Test
    void purgeBeforeXmlIsBatchedByPrimaryKeys() throws Exception {
        String xml = java.nio.file.Files.readString(java.nio.file.Path.of(
                "src/main/resources/io/yunxi/app/schedule/ScheduledRunMapper.xml"));
        int purgeStart = xml.indexOf("<delete id=\"purgeBefore\"");
        int purgeEnd = xml.indexOf("</delete>", purgeStart);
        String purgeBlock = xml.substring(purgeStart, purgeEnd);
        assertThat(purgeBlock).contains("WHERE id IN (");
        assertThat(purgeBlock).contains("LIMIT #{batchSize}");
    }
}
