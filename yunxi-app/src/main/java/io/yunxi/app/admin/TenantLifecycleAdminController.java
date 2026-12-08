package io.yunxi.app.admin;

import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.Tenant;
import io.yunxi.definition.TenantStatus;
import io.yunxi.observability.AdminAuditEvent;
import io.yunxi.observability.AdminAuditSink;
import io.yunxi.runtime.tenant.TenantLifecycleService;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 控制平面：租户生命周期管理（停用 / 退役 / 恢复）。
 *
 * <p>状态迁移经 {@link TenantLifecycleService} 写入 ConfigCenter，下一次请求即被准入闸门拒绝。
 * 本控制器补齐了 {@code markSuspended} / {@code markArchived} 的生产调用路径。</p>
 */
@RestController
@RequestMapping("/v1/admin/tenants")
public class TenantLifecycleAdminController {

    /** 租户生命周期服务：状态迁移的唯一写入口。 */
    private final TenantLifecycleService lifecycle;
    /** 共享配置中心：读取当前租户状态用于校验与响应。 */
    private final ConfigCenter configCenter;
    /** 管理审计出口：记录租户注册与状态迁移。 */
    private final AdminAuditSink auditSink;

    /** 注入租户生命周期服务、配置中心与管理审计出口构造管理端控制器。 */
    public TenantLifecycleAdminController(TenantLifecycleService lifecycle, ConfigCenter configCenter,
                                          AdminAuditSink auditSink) {
        this.lifecycle = lifecycle;
        this.configCenter = configCenter;
        this.auditSink = auditSink;
    }

    /** 列出全部租户及当前生命周期状态，供管理控制台渲染。 */
    @GetMapping
    public java.util.List<Tenant> list() {
        return configCenter.listTenants();
    }

    /** 注册新租户（ACTIVE）；tenantId 已存在时返回 409，不覆盖既有状态。 */
    @PostMapping
    public ResponseEntity<?> register(@RequestBody RegisterRequest request) {
        if (request == null || request.tenantId() == null || request.tenantId().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "invalid_request", "message", "tenantId 不得为空"));
        }
        String tenantId = request.tenantId().trim();
        String displayName = request.displayName() == null || request.displayName().isBlank()
                ? tenantId : request.displayName().trim();
        if (configCenter.getTenant(tenantId).isPresent()) {
            return ResponseEntity.status(409).body(Map.of(
                    "error", "tenant_exists", "message", "租户已存在: " + tenantId));
        }
        Tenant created = Tenant.active(tenantId, displayName);
        lifecycle.register(created);
        auditSink.emit(new AdminAuditEvent(Instant.now(), "admin", tenantId,
                "tenant.register", tenantId, "SUCCESS", Map.of()));
        return ResponseEntity.ok(created);
    }

    /** 状态迁移：ACTIVE / SUSPENDED / ARCHIVED。非法状态 400，未知租户 404。 */
    @PatchMapping("/{tenantId}/status")
    public ResponseEntity<?> changeStatus(@PathVariable String tenantId,
                                          @RequestBody StatusRequest request) {
        TenantStatus target = parseStatus(request == null ? null : request.status());
        if (target == null) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "invalid_request", "message", "status 必须是 ACTIVE / SUSPENDED / ARCHIVED"));
        }
        Tenant current = configCenter.getTenant(tenantId).orElse(null);
        if (current == null) {
            return ResponseEntity.notFound().build();
        }
        switch (target) {
            case ACTIVE -> lifecycle.restore(tenantId);
            case SUSPENDED -> lifecycle.markSuspended(tenantId);
            case ARCHIVED -> lifecycle.markArchived(tenantId);
        }
        auditSink.emit(new AdminAuditEvent(Instant.now(), "admin", tenantId,
                "tenant.status", tenantId, "SUCCESS", Map.of("from", current.status(), "to", target)));
        return ResponseEntity.ok(current.withStatus(target));
    }

    /** 大小写不敏感解析状态枚举；空白或非法值返回 null。 */
    private static TenantStatus parseStatus(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return TenantStatus.valueOf(raw.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** 注册请求体：tenantId 必填，displayName 可空（为空取 tenantId）。 */
    public record RegisterRequest(String tenantId, String displayName) {}

    /** 状态迁移请求体：status 取 ACTIVE / SUSPENDED / ARCHIVED。 */
    public record StatusRequest(String status) {}
}
