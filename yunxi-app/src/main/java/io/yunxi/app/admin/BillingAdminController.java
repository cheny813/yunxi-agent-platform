package io.yunxi.app.admin;

import io.yunxi.app.billing.BillService;
import io.yunxi.app.billing.PriceService;
import io.yunxi.app.billing.UsageLedgerStore;
import io.yunxi.definition.Bill;
import io.yunxi.definition.TokenClass;
import io.yunxi.definition.TokenPrice;
import io.yunxi.definition.UsageRecord;
import io.yunxi.observability.AdminAuditEvent;
import io.yunxi.observability.AdminAuditSink;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 计费管理面（管理员职责）：价目维护、按账期生成账单、用量对账三组端点。
 *
 * <p>价目经 {@link PriceService} 写 DB 版本表；账本/账单经 {@link BillService} / {@link UsageLedgerStore} 读真相源。
 * 认证由全局 SecurityConfig 拦截；价目写入与账单生成落管理审计，供 /v1/admin/audit 追溯。
 */
@RestController
@RequestMapping("/v1/admin")
public class BillingAdminController {

    /** 管理审计事件类型：价目变更。 */
    public static final String AUDIT_PRICE_CHANGE = "billing.price.change";
    /** 管理审计事件类型：账单生成。 */
    public static final String AUDIT_BILL_GENERATE = "billing.bill.generate";

    /** 模型目录逻辑名字符集（provider 前缀 + 冒号 + 模型名，如 dashscope:qwen-plus）。 */
    private static final java.util.regex.Pattern MODEL_ID_PATTERN =
            java.util.regex.Pattern.compile("[A-Za-z0-9][A-Za-z0-9:._-]*");

    /** 价目服务。 */
    private final PriceService prices;
    /** 账单服务。 */
    private final BillService bills;
    /** 用量账本读取出口。 */
    private final UsageLedgerStore ledger;
    /** 管理审计出口提供者（缺失时跳过审计，不阻断主链路）。 */
    private final ObjectProvider<AdminAuditSink> auditSinkProvider;

    /** 注入服务与审计出口构造控制器。 */
    public BillingAdminController(PriceService prices, BillService bills, UsageLedgerStore ledger,
            ObjectProvider<AdminAuditSink> auditSinkProvider) {
        this.prices = prices;
        this.bills = bills;
        this.ledger = ledger;
        this.auditSinkProvider = auditSinkProvider;
    }

    /** 价目写入请求体（modelId 为模型目录逻辑名，空表示租户默认兜底价）。 */
    public record PriceRequest(String modelId, BigDecimal pricePerMillion, String validFrom) {
    }

    /** 写入一条价目版本：关闭同键旧版本 + 插入新版本；参数非法返回 400。 */
    @PutMapping("/prices/{tenantId}/{tokenClass}")
    public ResponseEntity<Object> putPrice(@PathVariable String tenantId,
            @PathVariable String tokenClass, @RequestBody PriceRequest request) {
        TokenClass parsed;
        try {
            parsed = TokenClass.valueOf(tokenClass.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(Map.of("error", "invalid_token_class"));
        }
        if (request == null || request.pricePerMillion() == null
                || request.pricePerMillion().signum() < 0
                || request.validFrom() == null || request.validFrom().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "invalid_request",
                    "message", "pricePerMillion（非负）与 validFrom 必填"));
        }
        String modelId = request.modelId() == null ? "" : request.modelId().trim();
        if (!modelId.isEmpty() && !MODEL_ID_PATTERN.matcher(modelId).matches()) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "invalid_request", "message", "modelId 含非法字符"));
        }
        try {
            prices.write(tenantId, modelId, parsed, request.pricePerMillion(), request.validFrom());
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", "invalid_request", "message", e.getMessage()));
        }
        emitAudit(AUDIT_PRICE_CHANGE, tenantId, Map.of(
                "tenantId", tenantId, "modelId", modelId, "tokenClass", parsed.name(),
                "pricePerMillion", request.pricePerMillion(), "validFrom", request.validFrom()));
        return ResponseEntity.ok(Map.of(
                "tenantId", tenantId, "modelId", modelId, "tokenClass", parsed.name(),
                "pricePerMillion", request.pricePerMillion(), "validFrom", request.validFrom()));
    }

    /** 列出价目历史；modelId / tokenClass 均可选过滤。 */
    @GetMapping("/prices/{tenantId}")
    public List<TokenPrice> listPrices(@PathVariable String tenantId,
            @RequestParam(required = false) String modelId,
            @RequestParam(required = false) String tokenClass) {
        TokenClass parsed = tokenClass == null || tokenClass.isBlank()
                ? null : TokenClass.valueOf(tokenClass.trim().toUpperCase(java.util.Locale.ROOT));
        String model = modelId == null ? null : modelId.trim();
        return prices.history(tenantId, model, parsed);
    }

    /** 按账期 + scope 生成账单；账期非法返回 400。 */
    @PostMapping("/bills/{tenantId}/generate")
    public ResponseEntity<Object> generateBill(@PathVariable String tenantId,
            @RequestParam(required = false, defaultValue = "") String orgId,
            @RequestParam String from,
            @RequestParam String to) {
        try {
            Bill bill = bills.generate(tenantId, orgId, from, to);
            emitAudit(AUDIT_BILL_GENERATE, tenantId, Map.of(
                    "tenantId", tenantId, "orgId", orgId, "from", from, "to", to,
                    "totalAmount", bill.totalAmount(), "unpricedRows", bill.unpricedRows()));
            return ResponseEntity.ok(bill);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", "invalid_request", "message", e.getMessage()));
        }
    }

    /** 列出某租户的账单；orgId 可选。 */
    @GetMapping("/bills/{tenantId}")
    public List<Bill> listBills(@PathVariable String tenantId,
            @RequestParam(required = false, defaultValue = "") String orgId) {
        return bills.list(tenantId, orgId);
    }

    /** 按 id 查账单详情（含明细）；不存在返回 404。 */
    @GetMapping("/bills/{tenantId}/{billId}")
    public ResponseEntity<Bill> billDetail(@PathVariable String tenantId, @PathVariable long billId) {
        Bill bill = bills.detail(billId);
        if (bill == null || !tenantId.equals(bill.tenantId())) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(bill);
    }

    /** 按账期 + scope + 模型查询用量对账；缺账期参数返回 400。 */
    @GetMapping("/usage/{tenantId}")
    public ResponseEntity<Object> queryUsage(@PathVariable String tenantId,
            @RequestParam(required = false, defaultValue = "") String orgId,
            @RequestParam(required = false, defaultValue = "") String modelId,
            @RequestParam String from,
            @RequestParam String to) {
        if (from.isBlank() || to.isBlank() || from.compareTo(to) >= 0) {
            return ResponseEntity.badRequest().body(Map.of("error", "invalid_request",
                    "message", "账期 from 须早于 to（定宽 ISO-8601）"));
        }
        List<UsageRecord> rows = ledger.query(tenantId, orgId, modelId.trim(), from, to);
        return ResponseEntity.ok(rows);
    }

    /** 计费变更的管理审计。 */
    private void emitAudit(String action, String tenantId, Map<String, Object> payload) {
        AdminAuditSink sink = auditSinkProvider.getIfAvailable();
        if (sink != null) {
            Map<String, Object> full = new LinkedHashMap<>(payload);
            full.put("operator", "admin");
            sink.emit(new AdminAuditEvent(Instant.now(), "admin", tenantId,
                    action, tenantId, "SUCCESS", Map.copyOf(full)));
        }
    }
}
