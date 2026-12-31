package io.yunxi.app.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

/** 契约测试：ConfigCenterMapper 的 SQL 必须全部来自同名 XML，禁止注解式 SQL。 */
class ConfigCenterMapperXmlTest {

    @Test
    void statementsComeFromXml_notAnnotations() {
        Configuration configuration = new Configuration(new Environment(
                "test", new JdbcTransactionFactory(), Mockito.mock(javax.sql.DataSource.class)));
        configuration.addMapper(ConfigCenterMapper.class);
        new SqlSessionFactoryBuilder().build(configuration);

        String ns = "io.yunxi.app.config.ConfigCenterMapper.";
        for (String statement : new String[] {
                "loadAll", "readOne", "upsert", "insertIfAbsent",
                "upsertRequestIfStatus", "consumeClaimTokenIfUnused",
                "delete", "appendChange", "readChanges", "currentSeq"}) {
            assertThat(configuration.hasStatement(ns + statement))
                    .as("XML mapper 必须声明 statement %s", statement)
                    .isTrue();
        }
        for (Method method : ConfigCenterMapper.class.getDeclaredMethods()) {
            assertThat(method.getAnnotations())
                    .as("Mapper 方法 %s 禁止 SQL 注解", method.getName())
                    .isEmpty();
        }
    }
}
