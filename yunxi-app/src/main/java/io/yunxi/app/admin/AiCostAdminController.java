package io.yunxi.app.admin;

import io.yunxi.app.AdminDataScopeGuard;
import io.yunxi.app.AdminIdentityResolver;
import io.yunxi.app.billing.PriceService;
import io.yunxi.app.billing.UsageLedgerStore;
import io.yunxi.app.billing.UsageQueryFilter;
import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.AdminCredential;
import io.yunxi.definition.AdminTenantScope;
import io.yunxi.definition.AiBudgetConfig;
import io.yunxi.definition.AiScenePolicy;
import io.yunxi.definition.PriceMetric;
import io.yunxi.definition.PriceHit;
import io.yunxi.definition.UsageRecord;
import io.yunxi.observability.AdminAuditEvent;
import io.yunxi.observability.AdminAuditSink;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 平台 AI 成本与归因预算管理面：客户可计费与平台自耗分开汇总，预算与场景策略管理（平台级写权限 + 审计）。
 */
@RestController
@RequestMapping("/v1/admin")
public class AiCostAdminController {

    public static final String AUDIT_AI_BUDGET_CHANGE = "billing.ai-budget.change";
    public static final String AUDIT_AI_SCENE_POLICY_CHANGE = "billing.ai-scene-policy.change";

    private final UsageLedgerStore ledger;
    private final PriceService prices;
    private final ConfigCenter configCenter;
    private final AdminIdentityResolver identityResolver;
    private final ObjectProvider<AdminAuditSink> auditSinkProvider;
    private final String platformPriceTenantId;

    public AiCostAdminController(UsageLedgerStore ledger, PriceService prices, ConfigCenter configCenter,
            AdminIdentityResolver identityResolver, ObjectProvider<AdminAuditSink> auditSinkProvider,
            @org.springframework.beans.factory.annotation.Value(
                    "${yunxi.billing.platform-price-tenant-id:${yunxi.billing.platform-tenant-id:yunxi-platform}}")
            String platformPriceTenantId) {
        this.ledger = ledger;
        this.prices = prices;
        this.configCenter = configCenter;
        this.identityResolver = identityResolver;
        this.auditSinkProvider = auditSinkProvider;
        this.platformPriceTenantId = platformPriceTenantId;
    }

    /** AI 成本汇总：客户可计费与平台自耗分列，按场景和成本承担主体分组。 */
    @GetMapping("/ai-cost/summary")
    public AiCostSummaryResponse summary(@RequestParam(name = "tenantId", required = false) String tenantId,
            @RequestParam(required = false, defaultValue = "") String sceneCode,
            @RequestParam(required = false, defaultValue = "") String costBearerType,
            @RequestParam(required = false, defaultValue = "") String costBearerId,
            @RequestParam String from,
            @RequestParam String to) {
        validatePeriod(from, to);
        if (!costBearerType.isBlank()) {
            io.yunxi.definition.CostBearerType.valueOf(costBearerType.trim());
        }
        AdminCredential credential = identityResolver.current();
        boolean hasTenantFilter = tenantId != null && !tenantId.isBlank();
        if (hasTenantFilter) {
            if (!credential.canAccessTenant(tenantId.trim())) {
                throw new AccessDeniedException(AdminDataScopeGuard.deniedMessage(tenantId));
            }
        } else {
            requireAllScope(credential);
        }

        UsageQueryFilter filter = UsageQueryFilter
                .forTenant(hasTenantFilter ? tenantId.trim() : null, "", "", from, to)
                .withChargeMode("")
                .withDimensions(sceneCode.trim(), costBearerType.trim(), costBearerId.trim());
        List<UsageRecord> rows = ledger.queryForSummary(filter);

        long billableTokens = 0L;
        long billableCost = 0L;
        long selfTokens = 0L;
        long selfCost = 0L;
        long totalTokens = 0L;
        int unpriced = 0;
        Map<String, long[]> sceneAcc = new LinkedHashMap<>();
        Map<String, String[]> bearerKeys = new LinkedHashMap<>();
        Map<String, long[]> bearerAcc = new LinkedHashMap<>();

        for (UsageRecord row : rows) {
            boolean billable = row.chargeMode() == io.yunxi.definition.ChargeMode.CUSTOMER_BILLABLE;
            String priceTenant = billable ? row.tenantId() : platformPriceTenantId;
            long tokens = row.billableTokens();
            long cost = prices.resolveCostMicros(priceTenant, row.modelId(),
                    row.inputTokens(), row.outputTokens(), row.occurredAt());
            totalTokens += tokens;
            if (billable) {
                billableTokens += tokens;
                billableCost += cost;
            } else {
                selfTokens += tokens;
                selfCost += cost;
            }
            if (isUnpriced(row, priceTenant)) {
                unpriced++;
            }
            long[] sc = sceneAcc.computeIfAbsent(row.sceneCode(), k -> new long[2]);
            sc[0] += tokens;
            sc[1] += cost;

            String bKey = row.costBearerType().name() + "|" + row.costBearerId();
            bearerKeys.putIfAbsent(bKey, new String[] {row.costBearerType().name(), row.costBearerId()});
            long[] bc = bearerAcc.computeIfAbsent(bKey, k -> new long[2]);
            bc[0] += tokens;
            bc[1] += cost;
        }

        List<AiCostSummaryResponse.SceneCost> byScene = new ArrayList<>();
        sceneAcc.forEach((scene, acc) -> byScene.add(new AiCostSummaryResponse.SceneCost(scene, acc[0], acc[1])));
        List<AiCostSummaryResponse.BearerCost> byBearer = new ArrayList<>();
        bearerAcc.forEach((key, acc) -> {
            String[] ids = bearerKeys.get(key);
            byBearer.add(new AiCostSummaryResponse.BearerCost(ids[0], ids[1], acc[0], acc[1]));
        });
        return new AiCostSummaryResponse(billableTokens, billableCost, selfTokens, selfCost,
                totalTokens, unpriced, byScene, byBearer);
    }

    @GetMapping("/ai-budgets")
    public List<AiBudgetConfig> listBudgets(@RequestParam(required = false, defaultValue = "") String sceneCode) {
        AdminCredential credential = identityResolver.current();
        return configCenter.listAiBudgetConfigs().stream()
                .filter(b -> sceneCode.isBlank() || sceneCode.equals(b.sceneCode()))
                .filter(b -> credential.canAccessTenant(b.tenantId()))
                .toList();
    }

    @PutMapping("/ai-budgets")
    public AiBudgetConfig putBudget(@RequestBody AiBudgetConfig config) {
        AdminCredential credential = identityResolver.current();
        requireAllScope(credential);
        String canonical = AiBudgetConfig.canonicalKey(config.sceneCode(), config.costBearerType(),
                config.tenantId(), config.costBearerId());
        if (!canonical.equals(config.budgetKey())) {
            throw new IllegalArgumentException("budgetKey must equal canonical key: " + canonical);
        }
        configCenter.registerAiBudgetConfig(config);
        emitAudit(AUDIT_AI_BUDGET_CHANGE, credential.username(), config.tenantId(), config.budgetKey(),
                Map.of("budgetKey", config.budgetKey(), "sceneCode", config.sceneCode()));
        return config;
    }

    @DeleteMapping("/ai-budgets/{budgetKey}")
    public ResponseEntity<Void> deleteBudget(@PathVariable String budgetKey) {
        AdminCredential credential = identityResolver.current();
        requireAllScope(credential);
        configCenter.removeAiBudgetConfig(budgetKey);
        emitAudit(AUDIT_AI_BUDGET_CHANGE, credential.username(), credential.canAccessTenant("yunxi-platform")
                ? "yunxi-platform" : credential.allowedTenantIds().stream().findFirst().orElse("yunxi-platform"),
                budgetKey, Map.of("budgetKey", budgetKey, "removed", true));
        return ResponseEntity.ok().build();
    }

    @GetMapping("/ai-scene-policies")
    public List<AiScenePolicy> listPolicies() {
        identityResolver.current();
        return configCenter.listAiScenePolicies();
    }

    @PutMapping("/ai-scene-policies")
    public AiScenePolicy putPolicy(@RequestBody AiScenePolicy policy) {
        AdminCredential credential = identityResolver.current();
        requireAllScope(credential);
        configCenter.registerAiScenePolicy(policy);
        emitAudit(AUDIT_AI_SCENE_POLICY_CHANGE, credential.username(), "platform", policy.sceneCode(),
                Map.of("sceneCode", policy.sceneCode(), "costBearerType", policy.costBearerType().name()));
        return policy;
    }

    @DeleteMapping("/ai-scene-policies/{sceneCode}")
    public ResponseEntity<Void> deletePolicy(@PathVariable String sceneCode) {
        AdminCredential credential = identityResolver.current();
        requireAllScope(credential);
        configCenter.removeAiScenePolicy(sceneCode);
        emitAudit(AUDIT_AI_SCENE_POLICY_CHANGE, credential.username(), "platform", sceneCode,
                Map.of("sceneCode", sceneCode, "removed", true));
        return ResponseEntity.ok().build();
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<Map<String, Object>> handleDenied(AccessDeniedException e) {
        return ResponseEntity.status(403).body(Map.of("error", "access_denied",
                "message", e.getMessage() == null ? "forbidden" : e.getMessage()));
    }

    @ExceptionHandler({IllegalArgumentException.class,
            org.springframework.http.converter.HttpMessageNotReadableException.class})
    public ResponseEntity<Map<String, Object>> handleBadRequest(Exception e) {
        String message = e.getMessage() == null ? "invalid request" : e.getMessage();
        if (message.length() > 200) {
            message = message.substring(0, 200);
        }
        return ResponseEntity.badRequest().body(Map.of("error", "invalid_request", "message", message));
    }

    private boolean isUnpriced(UsageRecord row, String priceTenant) {
        PriceHit in = row.inputTokens() > 0
                ? prices.resolve(priceTenant, row.modelId(), PriceMetric.INPUT_TOKENS, row.occurredAt()) : null;
        PriceHit out = row.outputTokens() > 0
                ? prices.resolve(priceTenant, row.modelId(), PriceMetric.OUTPUT_TOKENS, row.occurredAt()) : null;
        PriceHit call = prices.resolve(priceTenant, row.modelId(), PriceMetric.CALLS, row.occurredAt());
        return (row.inputTokens() > 0 && in == null) || (row.outputTokens() > 0 && out == null) || call == null;
    }

    private static void requireAllScope(AdminCredential credential) {
        if (credential == null || credential.tenantScope() != AdminTenantScope.ALL) {
            throw new AccessDeniedException("平台级成本/预算配置需要全租户范围权限");
        }
    }

    private static void validatePeriod(String from, String to) {
        if (from == null || to == null || from.isBlank() || to.isBlank() || from.compareTo(to) >= 0) {
            throw new IllegalArgumentException("账期 from 须早于 to（定宽 ISO-8601）");
        }
    }

    private void emitAudit(String action, String operator, String tenantId, String target,
            Map<String, Object> payload) {
        AdminAuditSink sink = auditSinkProvider.getIfAvailable();
        if (sink != null) {
            sink.emit(new AdminAuditEvent(Instant.now(), operator, tenantId, action, target,
                    "SUCCESS", payload));
        }
    }
}
