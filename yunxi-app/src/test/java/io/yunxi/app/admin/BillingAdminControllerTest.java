package io.yunxi.app.admin;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.yunxi.app.billing.BillService;
import io.yunxi.app.billing.PriceService;
import io.yunxi.app.billing.UsageLedgerStore;
import io.yunxi.definition.Bill;
import io.yunxi.definition.BillLine;
import io.yunxi.definition.PriceMetric;
import io.yunxi.definition.PriceVersion;
import io.yunxi.definition.UsageRecord;
import io.yunxi.observability.AdminAuditSink;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 计费管理端契约：价目写入（含模型与指标维度）/历史、按账期生成账单/列表/详情、
 * 用量查询（含模型过滤）三组端点，全部经服务层落到各真相源；变更落管理审计。
 */
class BillingAdminControllerTest {

    private PriceService prices;
    private BillService bills;
    private UsageLedgerStore ledger;
    private AdminAuditSink auditSink;
    private MockMvc mockMvc;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        prices = mock(PriceService.class);
        bills = mock(BillService.class);
        ledger = mock(UsageLedgerStore.class);
        auditSink = mock(AdminAuditSink.class);
        ObjectProvider<AdminAuditSink> auditProvider = mock(ObjectProvider.class);
        when(auditProvider.getIfAvailable()).thenReturn(auditSink);
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new BillingAdminController(prices, bills, ledger, auditProvider))
                .setMessageConverters(new JacksonJsonHttpMessageConverter())
                .build();
    }

    @Test
    void putPrice_writesVersionWithModelAndEmitsAudit() throws Exception {
        mockMvc.perform(put("/v1/admin/prices/t1/INPUT_TOKENS")
                        .contentType("application/json")
                        .content("{\"modelId\": \"dashscope:qwen-plus\", \"pricePerUnit\": 2.50,"
                                + " \"validFrom\": \"2026-06-01T00:00:00Z\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenantId").value("t1"))
                .andExpect(jsonPath("$.modelId").value("dashscope:qwen-plus"))
                .andExpect(jsonPath("$.priceMetric").value("INPUT_TOKENS"))
                .andExpect(jsonPath("$.unitSize").value(1_000_000))
                .andExpect(jsonPath("$.pricePerUnit").value(2.50));

        verify(prices).write(eq("t1"), eq("dashscope:qwen-plus"), eq(PriceMetric.INPUT_TOKENS),
                eq(new BigDecimal("2.50")), eq("2026-06-01T00:00:00Z"));
        verify(auditSink).emit(any());
    }

    @Test
    void putPrice_blankModelIdMeansTenantDefaultPrice() throws Exception {
        mockMvc.perform(put("/v1/admin/prices/t1/INPUT_TOKENS")
                        .contentType("application/json")
                        .content("{\"pricePerUnit\": 2.50, \"validFrom\": \"2026-06-01T00:00:00Z\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.modelId").value(""));

        verify(prices).write(eq("t1"), eq(""), eq(PriceMetric.INPUT_TOKENS),
                eq(new BigDecimal("2.50")), eq("2026-06-01T00:00:00Z"));
    }

    @Test
    void putPrice_rejectsIllegalModelId() throws Exception {
        mockMvc.perform(put("/v1/admin/prices/t1/INPUT_TOKENS")
                        .contentType("application/json")
                        .content("{\"modelId\": \"bad model!\", \"pricePerUnit\": 2.50,"
                                + " \"validFrom\": \"2026-06-01T00:00:00Z\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void listPrices_returnsHistoryWithModelFilter() throws Exception {
        when(prices.history("t1", "m-a", PriceMetric.INPUT_TOKENS)).thenReturn(List.of(
                new PriceVersion("t1", "m-a", PriceMetric.INPUT_TOKENS, new BigDecimal("2"),
                        "2026-06-01T00:00:00Z", null, "2026-06-01T00:00:00Z")));

        mockMvc.perform(get("/v1/admin/prices/t1")
                        .param("modelId", "m-a").param("priceMetric", "INPUT_TOKENS"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].modelId").value("m-a"))
                .andExpect(jsonPath("$[0].priceMetric").value("INPUT_TOKENS"))
                .andExpect(jsonPath("$[0].pricePerUnit").value(2));
    }

    @Test
    void generateBill_returnsSnapshot() throws Exception {
        Bill bill = new Bill(1L, "t1", "orgA", "2026-06-01T00:00:00Z", "2026-07-01T00:00:00Z",
                "CNY", new BigDecimal("7.50"), 0, "2026-07-01T00:00:00Z", List.of());
        when(bills.generate("t1", "orgA", "2026-06-01T00:00:00Z", "2026-07-01T00:00:00Z")).thenReturn(bill);

        mockMvc.perform(post("/v1/admin/bills/t1/generate")
                        .param("orgId", "orgA")
                        .param("from", "2026-06-01T00:00:00Z")
                        .param("to", "2026-07-01T00:00:00Z"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orgId").value("orgA"))
                .andExpect(jsonPath("$.totalAmount").value(7.5));
        verify(auditSink).emit(any());
    }

    @Test
    void billDetail_returnsLinesWithModel() throws Exception {
        Bill bill = new Bill(7L, "t1", "orgA", "2026-06-01T00:00:00Z", "2026-07-01T00:00:00Z",
                "CNY", new BigDecimal("2"), 0, "2026-07-01T00:00:00Z",
                List.of(new BillLine(7L, "orgA", "s1", "u1", "m-a", 1000, 1000, 1,
                        new BigDecimal("2"), "INPUT_TOKENS@x")));
        when(bills.detail(7L)).thenReturn(bill);

        mockMvc.perform(get("/v1/admin/bills/t1/7"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lines[0].userId").value("u1"))
                .andExpect(jsonPath("$.lines[0].modelId").value("m-a"))
                .andExpect(jsonPath("$.lines[0].callCount").value(1))
                .andExpect(jsonPath("$.lines[0].amount").value(2));
    }

    @Test
    void queryUsage_returnsRowsWithModelAttribution() throws Exception {
        when(ledger.query("t1", "orgA", "m-a", "2026-06-01T00:00:00Z", "2026-07-01T00:00:00Z"))
                .thenReturn(List.of(new UsageRecord("t1", "app-1", "orgA", "s1", "u1", "m-a",
                        "帮我查一下今天的用量", 100, 50, "2026-06-15T10:00:00Z", "tr", "rp")));

        mockMvc.perform(get("/v1/admin/usage/t1")
                        .param("orgId", "orgA")
                        .param("modelId", "m-a")
                        .param("from", "2026-06-01T00:00:00Z")
                        .param("to", "2026-07-01T00:00:00Z"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].orgId").value("orgA"))
                .andExpect(jsonPath("$[0].modelId").value("m-a"))
                .andExpect(jsonPath("$[0].requestPreview").value("帮我查一下今天的用量"))
                .andExpect(jsonPath("$[0].inputTokens").value(100));
    }

    @Test
    void queryUsageForwardsDimensionFiltersWhenPresent() throws Exception {
        when(ledger.query(any(io.yunxi.app.billing.UsageQueryFilter.class))).thenReturn(List.of());
        mockMvc.perform(get("/v1/admin/usage/t1")
                        .param("chargeMode", "PLATFORM_ABSORBED")
                        .param("sceneCode", "OPS_DIAGNOSIS")
                        .param("costBearerType", "PLATFORM")
                        .param("from", "2026-06-01T00:00:00Z")
                        .param("to", "2026-07-01T00:00:00Z"))
                .andExpect(status().isOk());

        org.mockito.ArgumentCaptor<io.yunxi.app.billing.UsageQueryFilter> captor =
                org.mockito.ArgumentCaptor.forClass(io.yunxi.app.billing.UsageQueryFilter.class);
        verify(ledger).query(captor.capture());
        org.assertj.core.api.Assertions.assertThat(captor.getValue().chargeMode())
                .isEqualTo("PLATFORM_ABSORBED");
        org.assertj.core.api.Assertions.assertThat(captor.getValue().tenantId()).isEqualTo("t1");
    }
}
