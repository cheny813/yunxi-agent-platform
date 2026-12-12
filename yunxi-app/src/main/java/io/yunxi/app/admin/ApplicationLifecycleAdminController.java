package io.yunxi.app.admin;

import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.ApplicationStatus;
import io.yunxi.definition.RegisteredApplication;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 控制平面：第三方应用生命周期管理（注册 / 停用 / 退役 / 列示）。
 *
 * <p>写入唯一入口是 {@link ConfigCenter#registerApplication}；状态落库后由 ConfigCenter 广播失效，
 * 各实例的 {@code TenantLifecycleService.admit(tenantId, appId)} 下一次请求读到新状态，
 * 实现「停用即时生效」。未注册应用按 fail-open（ACTIVE）处理，因此不注册就没有停用语义——
 * 本控制器补齐了这条写入路径。</p>
 *
 * <p>注册表是「停用开关」而非「身份白名单」：走凭证的应用在认证层已做 fail-closed 校验
 * （未注册 401），本表只决定「已识别的应用当前是否可服务」。appId 为空的内部调度 / 人工
 * Basic 用户不带应用身份，不受本表约束——这不是绕过注册，是这类请求本就没有应用维度。</p>
 */
@RestController
@RequestMapping("/v1/admin/applications")
public class ApplicationLifecycleAdminController {

    /** 共享配置中心：应用注册与状态写入的唯一入口。 */
    private final ConfigCenter configCenter;
    /** 管理审计出口：记录应用生命周期操作。 */
    private final io.yunxi.observability.AdminAuditSink auditSink;

    /** 注入配置中心与管理审计出口构造应用生命周期控制器。 */
    public ApplicationLifecycleAdminController(ConfigCenter configCenter,
            io.yunxi.observability.AdminAuditSink auditSink) {
        this.configCenter = configCenter;
        this.auditSink = auditSink;
    }

    /** 注册新应用（ACTIVE）；appId 已存在时返回 409，避免静默覆盖既有关联。 */
    @PutMapping
    public ResponseEntity<?> register(@RequestBody RegisterRequest request) {
        if (request == null || request.appId() == null || request.appId().isBlank()
                || request.tenantId() == null || request.tenantId().isBlank()) {
            return ResponseEntity.badRequest().body(error("appId 与 tenantId 不得为空"));
        }
        String tenantId = request.tenantId().trim();
        if (configCenter.getTenant(tenantId).isEmpty()) {
            return ResponseEntity.badRequest().body(error("tenant_not_registered", "租户未登记: " + tenantId));
        }
        if (configCenter.getApplication(request.appId()).isPresent()) {
            return ResponseEntity.status(409).body(error("应用已注册: " + request.appId()));
        }
        RegisteredApplication app = RegisteredApplication.active(
                request.appId(), tenantId,
                request.displayName() == null || request.displayName().isBlank()
                        ? request.appId() : request.displayName(),
                Boolean.TRUE.equals(request.endUserAssertionEnabled()));
        configCenter.registerApplication(app);
        auditSink.emit(new io.yunxi.observability.AdminAuditEvent(Instant.now(), "admin", tenantId,
                "application.register", request.appId(), "SUCCESS", java.util.Map.of()));
        return ResponseEntity.ok(app);
    }

    /** 状态迁移：ACTIVE → SUSPENDED / ARCHIVED（或恢复 ACTIVE）。未知应用 404，非法状态 400。 */
    @PatchMapping("/{appId}/status")
    public ResponseEntity<?> changeStatus(@PathVariable String appId, @RequestBody StatusRequest request) {
        ApplicationStatus target = parseStatus(request == null ? null : request.status());
        if (target == null) {
            return ResponseEntity.badRequest().body(error("status 必须是 ACTIVE / SUSPENDED / ARCHIVED"));
        }
        RegisteredApplication current = configCenter.getApplication(appId).orElse(null);
        if (current == null) {
            return ResponseEntity.notFound().build();
        }
        RegisteredApplication updated = current.withStatus(target);
        configCenter.registerApplication(updated);
        auditSink.emit(new io.yunxi.observability.AdminAuditEvent(Instant.now(), "admin", current.tenantId(),
                "application.status", appId, "SUCCESS",
                java.util.Map.of("from", current.status(), "to", target)));
        return ResponseEntity.ok(updated);
    }

    /** 终端用户断言能力开关：已注册应用可显式开启或关闭，未知应用 404，空请求 400。 */
    @PatchMapping("/{appId}/end-user-assertion")
    public ResponseEntity<?> changeEndUserAssertion(@PathVariable String appId,
            @RequestBody AssertionRequest request) {
        if (request == null || request.enabled() == null) {
            return ResponseEntity.badRequest().body(error("enabled 必须显式指定 true 或 false"));
        }
        RegisteredApplication current = configCenter.getApplication(appId).orElse(null);
        if (current == null) {
            return ResponseEntity.notFound().build();
        }
        RegisteredApplication updated = current.withEndUserAssertion(request.enabled());
        configCenter.registerApplication(updated);
        auditSink.emit(new io.yunxi.observability.AdminAuditEvent(Instant.now(), "admin", current.tenantId(),
                "application.end_user_assertion", appId, "SUCCESS",
                java.util.Map.of("from", current.endUserAssertionEnabled(), "to", request.enabled())));
        return ResponseEntity.ok(updated);
    }

    /** 列示全部已注册应用（来自配置中心）。 */
    @GetMapping
    public ResponseEntity<List<RegisteredApplication>> list() {
        return ResponseEntity.ok(configCenter.listApplications());
    }

    /** 大小写不敏感解析状态枚举；非法或空白返回 null。 */
    private static ApplicationStatus parseStatus(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return ApplicationStatus.valueOf(raw.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** 构造统一错误响应体（error=invalid_request + message）。 */
    private static java.util.Map<String, String> error(String message) {
        return error("invalid_request", message);
    }

    /** 构造带指定错误码的响应体。 */
    private static java.util.Map<String, String> error(String code, String message) {
        return java.util.Map.of("error", code, "message", message);
    }

    /** 注册请求：appId 与 tenantId 必填，displayName 可空，断言能力缺省关闭。 */
    public record RegisterRequest(String appId, String tenantId, String displayName,
                                  Boolean endUserAssertionEnabled) {}

    /** 状态迁移请求：status 取 ACTIVE / SUSPENDED / ARCHIVED。 */
    public record StatusRequest(String status) {}

    /** 终端用户断言能力更新请求：enabled 必须显式给出 true 或 false。 */
    public record AssertionRequest(Boolean enabled) {}
}
