package io.yunxi.app.admin;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.yunxi.app.AdminIdentityResolver;
import io.yunxi.app.billing.AiBudgetExceededException;
import io.yunxi.app.billing.PriceService;
import io.yunxi.app.billing.UsageLedgerStore;
import io.yunxi.app.billing.UsageQueryFilter;
import io.yunxi.config.InMemoryConfigCenter;
import io.yunxi.definition.ActorType;
import io.yunxi.definition.AiScenes;
import io.yunxi.definition.ChargeMode;
import io.yunxi.definition.CostBearerType;
import io.yunxi.definition.UsageRecord;
import io.yunxi.observability.AdminAuditSink;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 平台 AI 成本汇总与场景预算/策略管理端权限、审计与查询过滤测试。 */
class AiCostAdminControllerTest {

    private UsageLedgerStore ledger;
    private PriceService prices;
    private InMemoryConfigCenter configCenter;
    private AdminIdentityResolver identityResolver;
    private AdminAuditSink auditSink;
    private io.yunxi.definition.AdminCredential currentCredential;
    private MockMvc mockMvc;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        ledger = mock(UsageLedgerStore.class);
        prices = mock(PriceService.class);
        configCenter = new InMemoryConfigCenter();
        identityResolver = mock(AdminIdentityResolver.class);
        auditSink = mock(AdminAuditSink.class);
        ObjectProvider<AdminAuditSink> auditProvider = mock(ObjectProvider.class);
        when(auditProvider.getIfAvailable()).thenReturn(auditSink);
        when(identityResolver.current()).thenAnswer(inv -> currentCredential);
        currentCredential = new io.yunxi.definition.AdminCredential("root", "", "",
                io.yunxi.definition.AdminAccountStatus.ACTIVE, List.of("*"),
                io.yunxi.definition.AdminTenantScope.ALL, List.of());

        AiCostAdminController controller = new AiCostAdminController(ledger, prices, configCenter,
                identityResolver, auditProvider, "yunxi-platform");
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setMessageConverters(new JacksonJsonHttpMessageConverter())
                .build();
    }

    private void asLimitedTenant(String tenant) {
        currentCredential = new io.yunxi.definition.AdminCredential("limited", "", "",
                io.yunxi.definition.AdminAccountStatus.ACTIVE, List.of("*"),
                io.yunxi.definition.AdminTenantScope.LIST, List.of(tenant));
    }

    @Test
    void summaryAllowsAllScopeCrossTenantAggregateAndSeparatesSelfCost() throws Exception {
        when(ledger.queryForSummary(any(UsageQueryFilter.class))).thenReturn(List.of(
                new UsageRecord("t1", "", "", "", "", "u1", "m-a", "", 100, 20,
                        "2026-06-10T00:00:00Z", "tr1", "",
                        ActorType.END_USER, AiScenes.AGENT_CHAT, CostBearerType.TENANT, "t1",
                        ChargeMode.CUSTOMER_BILLABLE),
                new UsageRecord("t1", "", "", "", "", "admin", "m-a", "", 30, 10,
                        "2026-06-10T00:00:00Z", "tr2", "",
                        ActorType.STAFF, AiScenes.OPS_DIAGNOSIS, CostBearerType.PLATFORM, "platform",
                        ChargeMode.PLATFORM_ABSORBED)));
        when(prices.resolveCostMicros(anyString(), anyString(), anyLong(), anyLong(), anyString()))
                .thenAnswer(inv -> {
                    String tenant = inv.getArgument(0);
                    long sum = ((Number) inv.getArgument(2)).longValue() + ((Number) inv.getArgument(3)).longValue();
                    return tenant.equals("yunxi-platform") ? sum * 2L : sum * 10L;
                });

        mockMvc.perform(get("/v1/admin/ai-cost/summary")
                        .param("from", "2026-06-01T00:00:00Z").param("to", "2026-07-01T00:00:00Z"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customerBillableTokens").value(120))
                .andExpect(jsonPath("$.customerBillableCostMicros").value(1200))
                .andExpect(jsonPath("$.platformAbsorbedTokens").value(40))
                .andExpect(jsonPath("$.platformAbsorbedCostMicros").value(80));
    }

    @Test
    void summaryRejectsNonAllScopeForCrossTenantAndForeignTenant() throws Exception {
        asLimitedTenant("t1");
        mockMvc.perform(get("/v1/admin/ai-cost/summary")
                        .param("from", "2026-06-01T00:00:00Z").param("to", "2026-07-01T00:00:00Z"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/v1/admin/ai-cost/summary")
                        .param("tenantId", "t2")
                        .param("from", "2026-06-01T00:00:00Z").param("to", "2026-07-01T00:00:00Z"))
                .andExpect(status().isForbidden());
        verify(ledger, never()).queryForSummary(any());
    }

    @Test
    void budgetAndPolicyWritesRequireAllScopeValidateCanonicalKeyAndAudit() throws Exception {
        String budgetJson = "{\"budgetKey\":\"OPS_DIAGNOSIS:PLATFORM:platform\","
                + "\"sceneCode\":\"OPS_DIAGNOSIS\",\"costBearerType\":\"PLATFORM\","
                + "\"tenantId\":\"yunxi-platform\",\"costBearerId\":\"platform\","
                + "\"dailyTokenLimit\":1000,\"dailyCostLimitMicros\":5000000,\"dailyCostReserveMicros\":100000}";

        asLimitedTenant("t1");
        mockMvc.perform(put("/v1/admin/ai-budgets").contentType("application/json").content(budgetJson))
                .andExpect(status().isForbidden());

        currentCredential = io.yunxi.definition.AdminCredential.fullAccess("root", "");
        mockMvc.perform(put("/v1/admin/ai-budgets").contentType("application/json").content(budgetJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.budgetKey").value("OPS_DIAGNOSIS:PLATFORM:platform"));
        org.assertj.core.api.Assertions.assertThat(
                configCenter.getAiBudgetConfig("OPS_DIAGNOSIS:PLATFORM:platform")).isPresent();
        verify(auditSink, org.mockito.Mockito.atLeastOnce()).emit(any());

        String wrongKeyJson = budgetJson.replace("OPS_DIAGNOSIS:PLATFORM:platform", "wrong-key");
        mockMvc.perform(put("/v1/admin/ai-budgets").contentType("application/json").content(wrongKeyJson))
                .andExpect(status().isBadRequest());

        mockMvc.perform(delete("/v1/admin/ai-budgets/{key}", "OPS_DIAGNOSIS:PLATFORM:platform"))
                .andExpect(status().isOk());
        org.assertj.core.api.Assertions.assertThat(
                configCenter.getAiBudgetConfig("OPS_DIAGNOSIS:PLATFORM:platform")).isEmpty();

        String policyJson = "{\"sceneCode\":\"RECIPE_COPILOT\",\"costBearerType\":\"ORG\","
                + "\"chargeMode\":\"CUSTOMER_BILLABLE\"}";
        mockMvc.perform(put("/v1/admin/ai-scene-policies").contentType("application/json").content(policyJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.costBearerType").value("ORG"));
        mockMvc.perform(get("/v1/admin/ai-scene-policies")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].sceneCode").value("RECIPE_COPILOT"));
    }

    @Test
    void policyAndDeleteEndpointsRejectNonAllScopeAndFilterBudgetList() throws Exception {
        asLimitedTenant("t1");
        mockMvc.perform(put("/v1/admin/ai-scene-policies").contentType("application/json")
                        .content("{\"sceneCode\":\"RECIPE_COPILOT\",\"costBearerType\":\"TENANT\",\"chargeMode\":\"CUSTOMER_BILLABLE\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete("/v1/admin/ai-scene-policies/{code}", "RECIPE_COPILOT"))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete("/v1/admin/ai-budgets/{key}", "OPS_DIAGNOSIS:PLATFORM:platform"))
                .andExpect(status().isForbidden());

        configCenter.registerAiBudgetConfig(new io.yunxi.definition.AiBudgetConfig(
                "BUDGET:TENANT:t1", "BUDGET", CostBearerType.TENANT, "t1", "t1", 10L, null, null));
        configCenter.registerAiBudgetConfig(new io.yunxi.definition.AiBudgetConfig(
                "BUDGET:TENANT:t2", "BUDGET", CostBearerType.TENANT, "t2", "t2", 10L, null, null));
        mockMvc.perform(get("/v1/admin/ai-budgets"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].tenantId").value("t1"));
    }
}
