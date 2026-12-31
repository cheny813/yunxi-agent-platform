package io.yunxi.app.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.ModelCallEndEvent;
import io.agentscope.core.middleware.AgentInput;
import io.agentscope.core.model.ChatUsage;
import io.yunxi.app.admin.BillingAdminController;
import io.yunxi.definition.Bill;
import io.yunxi.definition.BillLine;
import io.yunxi.definition.PriceHit;
import io.yunxi.definition.PriceMetric;
import io.yunxi.definition.PriceVersion;
import io.yunxi.definition.TenantStatus;
import io.yunxi.definition.UsageRecord;
import io.yunxi.observability.AdminAuditSink;
import io.yunxi.runtime.tenant.InvocationContext;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.Statement;
import java.util.List;
import java.util.function.Function;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 按次计费通用适配契约：价目指标单位换算、三指标组合金额、账本零 token 调用留痕、管理端按次价目写入与账单落库。
 */
class PerCallBillingTest {

    private static final String FROM = "2026-06-01T00:00:00Z";
    private static final String TO = "2026-07-01T00:00:00Z";
    private static final String AT = "2026-06-15T10:00:00Z";

    @AfterEach
    void clearContext() {
        InvocationContext.clear();
    }

    @Test
    void costMicrosRoundsFractionalMicroYuanHalfUpConsistentWithAmount() {
        assertThat(PriceMetric.INPUT_TOKENS.costMicros(662L, new BigDecimal("0.6"))).isEqualTo(397L);
        assertThat(PriceMetric.INPUT_TOKENS.costMicros(7631L, new BigDecimal("0.8"))).isEqualTo(6105L);
        assertThat(PriceMetric.OUTPUT_TOKENS.costMicros(2165L, new BigDecimal("2.4"))).isEqualTo(5196L);
        assertThat(PriceMetric.INPUT_TOKENS.costMicros(1L, new BigDecimal("0.4"))).isEqualTo(0L);
        assertThat(PriceMetric.INPUT_TOKENS.costMicros(1L, new BigDecimal("0.5"))).isEqualTo(1L);
    }

    @Test
    void priceMetricConvertsUnitsToMoneyAndMicros() {
        assertThat(PriceMetric.CALLS.amount(1, new BigDecimal("4")))
                .isEqualByComparingTo("0.004000");
        assertThat(PriceMetric.CALLS.amount(1250, new BigDecimal("4")))
                .isEqualByComparingTo("5.000000");
        assertThat(PriceMetric.CALLS.costMicros(1, new BigDecimal("4"))).isEqualTo(4000L);
        assertThat(PriceMetric.INPUT_TOKENS.amount(1_000_000L, new BigDecimal("2.50")))
                .isEqualByComparingTo("2.500000");
        assertThat(PriceMetric.INPUT_TOKENS.costMicros(1_000_000L, new BigDecimal("2.50")))
                .isEqualTo(2_500_000L);
        assertThat(PriceMetric.CALLS.unitSize()).isEqualTo(1_000L);
    }

    @Test
    void calculatorPricesCallsTogetherWithTokensAndCountsZeroTokenCalls() {
        PriceVersion in = new PriceVersion("t1", "", PriceMetric.INPUT_TOKENS,
                new BigDecimal("2.50"), FROM, null, FROM);
        PriceVersion out = new PriceVersion("t1", "", PriceMetric.OUTPUT_TOKENS,
                new BigDecimal("10"), FROM, null, FROM);
        PriceVersion call = new PriceVersion("t1", "", PriceMetric.CALLS,
                new BigDecimal("4"), FROM, null, FROM);
        List<PriceVersion> versions = List.of(in, out, call);
        BillingCalculator.PriceResolver resolver = (tenant, modelId, metric, instant) ->
                versions.stream()
                        .filter(v -> v.priceMetric() == metric && v.covers(instant))
                        .filter(v -> v.modelId().isEmpty() || v.modelId().equals(modelId))
                        .findFirst()
                        .map(v -> new PriceHit(v.pricePerUnit(), v.priceMetric(),
                                v.priceMetric() + "@" + v.validFrom()))
                        .orElse(null);

        List<UsageRecord> rows = List.of(
                new UsageRecord("t1", "", "orgA", "", "s1", "u1", "m-a", "", 1_000_000L, 500_000L,
                        AT, "tr1", "r1"),
                new UsageRecord("t1", "", "orgA", "", "s1", "u1", "m-a", "", 0L, 0L,
                        AT, "tr2", "r2"));

        Bill bill = BillingCalculator.build("t1", "orgA", FROM, TO, rows, resolver);

        assertThat(bill.unpricedRows()).isZero();
        assertThat(bill.totalAmount()).isEqualByComparingTo("7.508000");
        assertThat(bill.lines()).singleElement().satisfies(line -> {
            assertThat(line.callCount()).isEqualTo(2L);
            assertThat(line.inputTokens()).isEqualTo(1_000_000L);
            assertThat(line.outputTokens()).isEqualTo(500_000L);
            assertThat(line.priceVersion()).contains("CALLS");
        });
    }

    @Test
    void calculatorMarksUnpricedCallMetric() {
        PriceVersion in = new PriceVersion("t1", "", PriceMetric.INPUT_TOKENS,
                new BigDecimal("1"), FROM, null, FROM);
        BillingCalculator.PriceResolver resolver = (tenant, modelId, metric, instant) ->
                metric == PriceMetric.INPUT_TOKENS
                        ? new PriceHit(in.pricePerUnit(), metric, in.validFrom()) : null;

        Bill bill = BillingCalculator.build("t1", "orgA", FROM, TO,
                List.of(new UsageRecord("t1", "", "orgA", "", "", "u1", "m-a", "", 1_000_000L, 0L,
                        AT, "", "")), resolver);

        assertThat(bill.unpricedRows()).isEqualTo(1);
        assertThat(bill.totalAmount()).isEqualByComparingTo("1.000000");
        assertThat(bill.lines().get(0).callCount()).isEqualTo(1L);
    }

    @Test
    void priceServiceResolvesAndPricesCalls() throws Exception {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:per-call-price;MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        try (Connection c = dataSource.getConnection(); Statement s = c.createStatement()) {
            s.execute("DROP TABLE IF EXISTS yunxi_price_catalog");
            s.execute("CREATE TABLE yunxi_price_catalog ("
                    + "id BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY, "
                    + "tenant_id VARCHAR(128) NOT NULL, model_id VARCHAR(255) NOT NULL DEFAULT '', "
                    + "price_metric VARCHAR(16) NOT NULL, "
                    + "price_per_unit NUMERIC(20,6) NOT NULL, valid_from VARCHAR(40) NOT NULL, "
                    + "valid_to VARCHAR(40), created_at VARCHAR(40) NOT NULL)");
        }
        PriceService service = new PriceService(new BillingStore(dataSource, "yunxi_"));
        service.write("t1", "", PriceMetric.CALLS, new BigDecimal("4"), FROM);
        service.write("t1", "", PriceMetric.INPUT_TOKENS, new BigDecimal("2"), FROM);

        PriceHit hit = service.resolve("t1", "m-a", PriceMetric.CALLS, AT);
        assertThat(hit.priceMetric()).isEqualTo(PriceMetric.CALLS);
        assertThat(hit.pricePerUnit()).isEqualByComparingTo("4");
        assertThat(service.resolveCostMicros("t1", "m-a", 1_000_000L, 0L, AT))
                .isEqualTo(2_000_000L + 4_000L);
        assertThat(service.resolveCostMicros("t1", "m-a", 0L, 0L, AT)).isEqualTo(4_000L);
    }

    @Test
    void billServicePersistsCallCountAndCallAmount() throws Exception {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:per-call-bill;MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        try (Connection c = dataSource.getConnection(); Statement s = c.createStatement()) {
            s.execute("DROP TABLE IF EXISTS yunxi_usage_ledger");
            s.execute("DROP TABLE IF EXISTS yunxi_price_catalog");
            s.execute("DROP TABLE IF EXISTS yunxi_bill");
            s.execute("DROP TABLE IF EXISTS yunxi_bill_line");
            s.execute("CREATE TABLE yunxi_usage_ledger ("
                    + "id BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY, "
                    + "occurred_at VARCHAR(40) NOT NULL, tenant_id VARCHAR(128) NOT NULL, "
                    + "app_id VARCHAR(128) NOT NULL DEFAULT '', "
                    + "org_id VARCHAR(128) NOT NULL DEFAULT '', "
                    + "region_id VARCHAR(128) NOT NULL DEFAULT '', "
                    + "site_id VARCHAR(128) NOT NULL DEFAULT '', "
                    + "user_id VARCHAR(128) NOT NULL DEFAULT '', model_id VARCHAR(255) NOT NULL DEFAULT '', "
                    + "request_preview VARCHAR(500) NOT NULL DEFAULT '', "
                    + "input_tokens BIGINT NOT NULL DEFAULT 0, "
                    + "output_tokens BIGINT NOT NULL DEFAULT 0, trace_id VARCHAR(255) NOT NULL DEFAULT '', "
                    + "reply_id VARCHAR(255) NOT NULL DEFAULT '', "
                    + "actor_type VARCHAR(32) NOT NULL DEFAULT 'END_USER', "
                    + "scene_code VARCHAR(64) NOT NULL DEFAULT 'AGENT_CHAT', "
                    + "cost_bearer_type VARCHAR(32) NOT NULL DEFAULT 'TENANT', "
                    + "cost_bearer_id VARCHAR(128) NOT NULL DEFAULT '', "
                    + "charge_mode VARCHAR(32) NOT NULL DEFAULT 'CUSTOMER_BILLABLE')");
            s.execute("CREATE TABLE yunxi_price_catalog ("
                    + "id BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY, "
                    + "tenant_id VARCHAR(128) NOT NULL, model_id VARCHAR(255) NOT NULL DEFAULT '', "
                    + "price_metric VARCHAR(16) NOT NULL, "
                    + "price_per_unit NUMERIC(20,6) NOT NULL, valid_from VARCHAR(40) NOT NULL, "
                    + "valid_to VARCHAR(40), created_at VARCHAR(40) NOT NULL)");
            s.execute("CREATE TABLE yunxi_bill ("
                    + "id BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY, "
                    + "tenant_id VARCHAR(128) NOT NULL, org_id VARCHAR(128) NOT NULL DEFAULT '', "
                    + "period_from VARCHAR(40) NOT NULL, period_to VARCHAR(40) NOT NULL, "
                    + "currency VARCHAR(16) NOT NULL DEFAULT 'CNY', total_amount NUMERIC(24,6) NOT NULL, "
                    + "unpriced_rows INT NOT NULL DEFAULT 0, created_at VARCHAR(40) NOT NULL, "
                    + "CONSTRAINT uq_bill_period UNIQUE (tenant_id, org_id, period_from, period_to))");
            s.execute("CREATE TABLE yunxi_bill_line ("
                    + "id BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY, "
                    + "bill_id BIGINT NOT NULL, org_id VARCHAR(128) NOT NULL DEFAULT '', "
                    + "site_id VARCHAR(128) NOT NULL DEFAULT '', user_id VARCHAR(128) NOT NULL DEFAULT '', "
                    + "model_id VARCHAR(255) NOT NULL DEFAULT '', "
                    + "input_tokens BIGINT NOT NULL DEFAULT 0, output_tokens BIGINT NOT NULL DEFAULT 0, "
                    + "call_count BIGINT NOT NULL DEFAULT 0, "
                    + "amount NUMERIC(24,6) NOT NULL, price_version VARCHAR(255) NOT NULL DEFAULT '')");
        }
        BillingStore store = new BillingStore(dataSource, "yunxi_");
        UsageLedgerStore ledger = new UsageLedgerStore(dataSource, "yunxi_");
        PriceService prices = new PriceService(store);
        BillService bills = new BillService(store, ledger, prices);
        prices.write("t1", "", PriceMetric.CALLS, new BigDecimal("4"), FROM);
        ledger.append(new UsageRecord("t1", "", "orgA", "", "s1", "u1", "m-a", "", 0, 0, AT, "t1", "r1"));
        ledger.append(new UsageRecord("t1", "", "orgA", "", "s1", "u1", "m-a", "", 0, 0, AT, "t2", "r2"));
        ledger.append(new UsageRecord("t1", "", "orgA", "", "s1", "u1", "m-a", "", 0, 0, AT, "t3", "r3"));

        Bill bill = bills.generate("t1", "orgA", FROM, TO);

        assertThat(bill.totalAmount()).isEqualByComparingTo("0.012000");
        assertThat(bill.unpricedRows()).isZero();
        assertThat(bill.lines()).singleElement().satisfies(line -> {
            assertThat(line.callCount()).isEqualTo(3L);
            assertThat(line.amount()).isEqualByComparingTo("0.012000");
        });
        assertThat(bills.detail(bill.id()).lines().get(0).callCount()).isEqualTo(3L);
    }

    @Test
    void ledgerMiddlewareAppendsZeroTokenCall() {
        InvocationContext.attach(new InvocationContext("t1", TenantStatus.ACTIVE, "u1", "",
                "trace-z", java.util.Map.of()));
        UsageLedgerStore store = mock(UsageLedgerStore.class);
        UsageLedgerMiddleware middleware = new UsageLedgerMiddleware(store);
        ModelCallEndEvent end = new ModelCallEndEvent("r0", new ChatUsage(0, 0, 0.0));

        middleware.onAgent(mock(Agent.class), mock(RuntimeContext.class), mock(AgentInput.class),
                (Function<AgentInput, reactor.core.publisher.Flux<AgentEvent>>)
                        i -> reactor.core.publisher.Flux.just(end)).collectList().block();

        ArgumentCaptor<UsageRecord> captor = ArgumentCaptor.forClass(UsageRecord.class);
        verify(store).append(captor.capture());
        assertThat(captor.getValue().inputTokens()).isZero();
        assertThat(captor.getValue().outputTokens()).isZero();
    }

    @Test
    void adminControllerWritesAndListsCallsMetric() throws Exception {
        PriceService prices = mock(PriceService.class);
        BillService bills = mock(BillService.class);
        UsageLedgerStore ledger = mock(UsageLedgerStore.class);
        AdminAuditSink sink = mock(AdminAuditSink.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<AdminAuditSink> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(sink);
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(
                        new BillingAdminController(prices, bills, ledger, provider))
                .setMessageConverters(new JacksonJsonHttpMessageConverter()).build();

        mockMvc.perform(put("/v1/admin/prices/t1/CALLS")
                        .contentType("application/json")
                        .content("{\"modelId\": \"dashscope:qwen-plus\", \"pricePerUnit\": 4,"
                                + " \"validFrom\": \"2026-06-01T00:00:00Z\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.priceMetric").value("CALLS"))
                .andExpect(jsonPath("$.pricePerUnit").value(4))
                .andExpect(jsonPath("$.unitSize").value(1000));
        verify(prices).write(eq("t1"), eq("dashscope:qwen-plus"), eq(PriceMetric.CALLS),
                eq(new BigDecimal("4")), eq(FROM));
        verify(sink).emit(any());

        when(prices.history("t1", null, PriceMetric.CALLS)).thenReturn(List.of(
                new PriceVersion("t1", "", PriceMetric.CALLS, new BigDecimal("4"),
                        FROM, null, FROM)));
        mockMvc.perform(get("/v1/admin/prices/t1").param("priceMetric", "CALLS"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].priceMetric").value("CALLS"))
                .andExpect(jsonPath("$[0].pricePerUnit").value(4));
    }
}
