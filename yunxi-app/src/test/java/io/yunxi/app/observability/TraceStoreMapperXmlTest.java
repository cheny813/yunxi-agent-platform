package io.yunxi.app.observability;

import static org.assertj.core.api.Assertions.assertThat;

import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

/** 契约测试：Mapper 的 SQL 必须来自 XML，禁止注解式 SQL（注解会在 addMapper 时注册 statement，掩盖 XML 缺失）。 */
class TraceStoreMapperXmlTest {

    @Test
    void statementsComeFromXml_notAnnotation() throws Exception {
        Configuration configuration = new Configuration(new Environment(
                "test", new JdbcTransactionFactory(), Mockito.mock(javax.sql.DataSource.class)));
        configuration.addMapper(TraceStoreMapper.class);
        new SqlSessionFactoryBuilder().build(configuration);

        assertThat(configuration.hasStatement("io.yunxi.app.observability.TraceStoreMapper.upsert"))
                .as("XML upsert 语句必须被加载，否则落库期抛 Invalid bound statement")
                .isTrue();
        assertThat(configuration.hasStatement("io.yunxi.app.observability.TraceStoreMapper.findById"))
                .as("XML 读取语句必须被加载")
                .isTrue();
        assertThat(configuration.hasStatement("io.yunxi.app.observability.TraceStoreMapper.query"))
                .as("XML 查询语句必须被加载")
                .isTrue();
        assertThat(configuration.hasStatement("io.yunxi.app.observability.TraceStoreMapper.purgeBefore"))
                .as("XML 保留期清理语句必须被加载")
                .isTrue();
        assertThat(TraceStoreMapper.class.getMethod("upsert", String.class, TraceStoreRow.class)
                .getAnnotations())
                .as("SQL 注解必须移除")
                .isEmpty();
    }

    /** 内容级契约：分页查询的 SQL 必须强制 tenant_id 谓词（动态 if 只能追加条件，不能替代租户过滤）。 */
    @Test
    void queryXmlKeepsMandatoryTenantPredicate() throws Exception {
        String xml = java.nio.file.Files.readString(java.nio.file.Path.of(
                "src/main/resources/io/yunxi/app/observability/TraceStoreMapper.xml"));
        int queryStart = xml.indexOf("<select id=\"query\"");
        int queryEnd = xml.indexOf("</select>", queryStart);
        String queryBlock = xml.substring(queryStart, queryEnd);
        assertThat(queryBlock).contains("WHERE tenant_id = #{q.tenantId}");
    }
}
