package io.yunxi.app.admin;

import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.OrgQuotaConfig;
import io.yunxi.definition.TenantQuotaConfig;
import io.yunxi.definition.UserQuotaConfig;
import io.yunxi.observability.AdminAuditEvent;
import io.yunxi.observability.AdminAuditSink;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 配额管理面（管理员职责）：租户与用户两级配额覆盖的读写，唯一真相源是 {@link ConfigCenter}
 * （PostgreSQL 持久化 + 跨实例失效广播），运行时 {@code TenantQuotaMiddleware} 直接消费。
 * 未设置即不限额（fail-open）；删除覆盖等价于回到不限额。
 *
 * <p>认证由既有 {@code SecurityConfig} 全局拦截（未认证 → 401）。每次变更落管理审计
 * （{@code quota.change}，operator=admin，payload 携带生效限额），供 {@code /v1/admin/audit} 追溯。
 */
@RestController
@RequestMapping("/v1/admin/quota")
public class TenantQuotaAdminController {

    /** 管理审计事件类型：配额覆盖变更。 */
    public static final String AUDIT_QUOTA_CHANGE = "quota.change";

    /** 共享配置中心：配额覆盖的唯一真相源。 */
    private final ConfigCenter configCenter;
    /** 管理审计出口提供者：可选，缺失时变更不留管理审计（不阻断主链路）。 */
    private final ObjectProvider<AdminAuditSink> auditSinkProvider;

    /** 注入配置中心与管理审计出口提供者。 */
    public TenantQuotaAdminController(ConfigCenter configCenter,
            ObjectProvider<AdminAuditSink> auditSinkProvider) {
        this.configCenter = configCenter;
        this.auditSinkProvider = auditSinkProvider;
    }

    /** 租户配额覆盖请求体；字段可空（未设置的维度不限额），全空视为非法（请用 DELETE 回到不限额）。 */
    public record TenantQuotaRequest(
            Long dailyRequestLimit,
            Long concurrentSessionLimit,
            Long storageBytesLimit,
            Long dailyTokenLimit,
            Long dailyCostLimit,
            Long dailyCostReserve) {
    }

    /** 用户配额覆盖请求体；token 与金额限额至少一项必填（清限额用 DELETE）。 */
    public record UserQuotaRequest(Long dailyTokenLimit, Long dailyCostLimit) {
    }

    /** 机构聚合配额请求体；字段可空（未设置维度不限额），全空拒绝（请用 DELETE 清除）。 */
    public record OrgQuotaRequest(Long dailyRequestLimit, Long dailyTokenLimit, Long dailyCostLimit) {
    }

    /** 列出全部租户配额覆盖。 */
    @GetMapping("/tenants")
    public List<TenantQuotaConfig> listTenantQuotas() {
        return configCenter.listTenantQuotaConfigs();
    }

    /** 读取单条租户配额覆盖；未设置返回 404。 */
    @GetMapping("/tenants/{tenantId}")
    public ResponseEntity<TenantQuotaConfig> getTenantQuota(@PathVariable String tenantId) {
        return configCenter.getTenantQuotaConfig(tenantId)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /** 设置（或覆盖）租户配额覆盖；全空请求体拒绝（400）。 */
    @PutMapping("/tenants/{tenantId}")
    public ResponseEntity<Object> putTenantQuota(@PathVariable String tenantId,
            @RequestBody TenantQuotaRequest request) {
        if (tenantId == null || tenantId.isBlank() || request == null
                || (request.dailyRequestLimit() == null && request.concurrentSessionLimit() == null
                && request.storageBytesLimit() == null && request.dailyTokenLimit() == null
                && request.dailyCostLimit() == null)) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "invalid_request",
                    "message", "至少设置一个限额维度；回到不限额请使用 DELETE"));
        }
        TenantQuotaConfig config = new TenantQuotaConfig(tenantId, request.dailyRequestLimit(),
                request.concurrentSessionLimit(), request.storageBytesLimit(), request.dailyTokenLimit(),
                request.dailyCostLimit(), request.dailyCostReserve());
        configCenter.registerTenantQuotaConfig(config);
        emitAudit("tenant", tenantId, auditPayload(config));
        return ResponseEntity.ok(config);
    }

    /** 删除租户配额覆盖，该租户回到不限额。 */
    @DeleteMapping("/tenants/{tenantId}")
    public ResponseEntity<Object> deleteTenantQuota(@PathVariable String tenantId) {
        configCenter.removeTenantQuotaConfig(tenantId);
        emitAudit("tenant", tenantId, Map.of("cleared", true));
        return ResponseEntity.ok(Map.of("removed", true));
    }

    /** 列出指定租户下的全部用户级配额覆盖。 */
    @GetMapping("/tenants/{tenantId}/users")
    public List<UserQuotaConfig> listUserQuotas(@PathVariable String tenantId) {
        return configCenter.listUserQuotaConfigs(tenantId);
    }

    /** 设置（或覆盖）用户级每日 token / 金额限额；两项均缺失拒绝（400）。 */
    @PutMapping("/tenants/{tenantId}/users/{userId}")
    public ResponseEntity<Object> putUserQuota(@PathVariable String tenantId,
            @PathVariable String userId, @RequestBody UserQuotaRequest request) {
        if (request == null || (request.dailyTokenLimit() == null && request.dailyCostLimit() == null)) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "invalid_request",
                    "message", "dailyTokenLimit 与 dailyCostLimit 至少一项必填；回到不限额请使用 DELETE"));
        }
        UserQuotaConfig config = new UserQuotaConfig(tenantId, userId,
                request.dailyTokenLimit(), request.dailyCostLimit());
        configCenter.registerUserQuotaConfig(config);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("tenantId", tenantId);
        payload.put("userId", userId);
        if (request.dailyTokenLimit() != null) {
            payload.put("dailyTokenLimit", request.dailyTokenLimit());
        }
        if (request.dailyCostLimit() != null) {
            payload.put("dailyCostLimit", request.dailyCostLimit());
        }
        emitAudit("user", tenantId + "/" + userId, payload);
        return ResponseEntity.ok(config);
    }

    /** 删除用户级配额覆盖，该用户回到不限额（仍受租户配额约束）。 */
    @DeleteMapping("/tenants/{tenantId}/users/{userId}")
    public ResponseEntity<Object> deleteUserQuota(@PathVariable String tenantId,
            @PathVariable String userId) {
        configCenter.removeUserQuotaConfig(tenantId, userId);
        emitAudit("user", tenantId + "/" + userId,
                Map.of("tenantId", tenantId, "userId", userId, "cleared", true));
        return ResponseEntity.ok(Map.of("removed", true));
    }

    /** 列出指定租户下的全部机构聚合配额覆盖。 */
    @GetMapping("/tenants/{tenantId}/orgs")
    public List<OrgQuotaConfig> listOrgQuotas(@PathVariable String tenantId) {
        return configCenter.listOrgQuotaConfigs(tenantId);
    }

    /** 读取单条机构聚合配额；未设置返回 404。 */
    @GetMapping("/tenants/{tenantId}/orgs/{orgId}")
    public ResponseEntity<OrgQuotaConfig> getOrgQuota(@PathVariable String tenantId,
            @PathVariable String orgId) {
        return configCenter.getOrgQuotaConfig(tenantId, orgId)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /** 设置（或覆盖）机构聚合配额；全空请求体拒绝（400）。 */
    @PutMapping("/tenants/{tenantId}/orgs/{orgId}")
    public ResponseEntity<Object> putOrgQuota(@PathVariable String tenantId,
            @PathVariable String orgId, @RequestBody OrgQuotaRequest request) {
        if (tenantId == null || tenantId.isBlank() || orgId == null || orgId.isBlank() || request == null
                || (request.dailyRequestLimit() == null && request.dailyTokenLimit() == null
                && request.dailyCostLimit() == null)) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "invalid_request",
                    "message", "至少设置一个限额维度；回到不限额请使用 DELETE"));
        }
        OrgQuotaConfig config = new OrgQuotaConfig(tenantId, orgId,
                request.dailyRequestLimit(), request.dailyTokenLimit(), request.dailyCostLimit());
        configCenter.registerOrgQuotaConfig(config);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("tenantId", tenantId);
        payload.put("orgId", orgId);
        if (request.dailyRequestLimit() != null) {
            payload.put("dailyRequestLimit", request.dailyRequestLimit());
        }
        if (request.dailyTokenLimit() != null) {
            payload.put("dailyTokenLimit", request.dailyTokenLimit());
        }
        if (request.dailyCostLimit() != null) {
            payload.put("dailyCostLimit", request.dailyCostLimit());
        }
        emitAudit("org", tenantId + "/" + orgId, payload);
        return ResponseEntity.ok(config);
    }

    /** 删除机构聚合配额，该机构回到不限额。 */
    @DeleteMapping("/tenants/{tenantId}/orgs/{orgId}")
    public ResponseEntity<Object> deleteOrgQuota(@PathVariable String tenantId,
            @PathVariable String orgId) {
        configCenter.removeOrgQuotaConfig(tenantId, orgId);
        emitAudit("org", tenantId + "/" + orgId,
                Map.of("tenantId", tenantId, "orgId", orgId, "cleared", true));
        return ResponseEntity.ok(Map.of("removed", true));
    }

    /** 配额变更的管理审计：生效限额进 payload，供 /v1/admin/audit 追溯。 */
    private void emitAudit(String scope, String target, Map<String, Object> payload) {
        AdminAuditSink sink = auditSinkProvider.getIfAvailable();
        if (sink != null) {
            Map<String, Object> full = new LinkedHashMap<>(payload);
            full.put("scope", scope);
            sink.emit(new AdminAuditEvent(Instant.now(), "admin", tenantIdOf(scope, target),
                    AUDIT_QUOTA_CHANGE, target, "SUCCESS", Map.copyOf(full)));
        }
    }

    /** 审计事件租户维度：tenant scope 直接取 target；user/org scope 取 target 首段。 */
    private static String tenantIdOf(String scope, String target) {
        return "tenant".equals(scope) ? target : target.split("/", 2)[0];
    }

    /** 租户配额的审计 payload（非空维度）。 */
    private static Map<String, Object> auditPayload(TenantQuotaConfig config) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("tenantId", config.tenantId());
        if (config.dailyRequestLimit() != null) {
            payload.put("dailyRequestLimit", config.dailyRequestLimit());
        }
        if (config.concurrentSessionLimit() != null) {
            payload.put("concurrentSessionLimit", config.concurrentSessionLimit());
        }
        if (config.storageBytesLimit() != null) {
            payload.put("storageBytesLimit", config.storageBytesLimit());
        }
        if (config.dailyTokenLimit() != null) {
            payload.put("dailyTokenLimit", config.dailyTokenLimit());
        }
        if (config.dailyCostLimit() != null) {
            payload.put("dailyCostLimit", config.dailyCostLimit());
        }
        if (config.dailyCostReserve() != null) {
            payload.put("dailyCostReserve", config.dailyCostReserve());
        }
        return payload;
    }
}
