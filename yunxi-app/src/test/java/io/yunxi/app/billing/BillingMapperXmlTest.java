package io.yunxi.app.billing;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

/**
 * 契约测试：BillingMapper 的 SQL 必须全部来自同名 XML，禁止注解式 SQL。
 *
 * <p>注解会在 addMapper 时注册 statement，掩盖 XML 缺失；因此逐一断言 statement 来自 XML 且方法无 SQL 注解。
 */
class BillingMapperXmlTest {

    @Test
    void statementsComeFromXml_notAnnotations() throws Exception {
        Configuration configuration = new Configuration(new Environment(
                "test", new JdbcTransactionFactory(), Mockito.mock(javax.sql.DataSource.class)));
        configuration.addMapper(BillingMapper.class);
        new SqlSessionFactoryBuilder().build(configuration);

        String ns = "io.yunxi.app.billing.BillingMapper.";
        for (String statement : new String[] {
                "appendUsage", "queryUsage", "queryUsageForSummary", "findLedgerByTraceId", "insertPrice", "closeOpenPrice", "listPrices",
                "insertBill", "insertBillLine", "findBill", "findBillById", "listBills", "listBillLines"}) {
            assertThat(configuration.hasStatement(ns + statement))
                    .as("XML mapper 必须声明 statement %s，否则落库/查询期抛 Invalid bound statement", statement)
                    .isTrue();
        }
        for (Method method : BillingMapper.class.getDeclaredMethods()) {
            assertThat(method.getAnnotations())
                    .as("Mapper 方法 %s 禁止 SQL 注解", method.getName())
                    .isEmpty();
        }
    }
}
