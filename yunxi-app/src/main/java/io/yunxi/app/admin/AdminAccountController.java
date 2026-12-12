package io.yunxi.app.admin;

import io.yunxi.app.AdminAccountService;
import io.yunxi.observability.AdminAuditEvent;
import io.yunxi.observability.AdminAuditSink;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 平台管理员账号端点：修改口令（路由受 /v1/admin/** 的 PLATFORM_ADMIN 角色门保护）。
 *
 * <p>口令真相源在配置中心共享后端：修改成功后所有实例的认证即时生效（认证路径直读），
 * Basic 凭据无服务端会话，调用方须立即以新口令重试。变更记管理审计（只记事件不记明文）。</p>
 */
@RestController
@RequestMapping("/v1/admin/account")
public class AdminAccountController {

    /** 管理员账号服务：校验与落库的唯一入口。 */
    private final AdminAccountService adminAccountService;
    /** 管理审计出口：可选依赖，缺省时跳过审计不影响变更。 */
    private final ObjectProvider<AdminAuditSink> adminAuditSinkProvider;

    /** 注入账号服务与管理审计出口。 */
    public AdminAccountController(AdminAccountService adminAccountService,
            ObjectProvider<AdminAuditSink> adminAuditSinkProvider) {
        this.adminAccountService = Objects.requireNonNull(adminAccountService, "adminAccountService");
        this.adminAuditSinkProvider = Objects.requireNonNull(adminAuditSinkProvider, "adminAuditSinkProvider");
    }

    /** 修改当前管理员口令：当前口令错误或新口令不合规返回 400；成功后旧口令立即失效。 */
    @PostMapping("/password")
    public ResponseEntity<?> changePassword(@RequestBody ChangePasswordRequest request,
            java.security.Principal principal) {
        try {
            adminAccountService.changePassword(request.currentPassword(), request.newPassword());
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
        emitAudit(principal == null ? adminAccountService.username() : principal.getName());
        return ResponseEntity.ok(Map.of("changed", true));
    }

    /** 记 password.change 管理审计；payload 不携带任何口令内容。 */
    private void emitAudit(String operator) {
        AdminAuditSink sink = adminAuditSinkProvider.getIfAvailable();
        if (sink != null) {
            sink.emit(new AdminAuditEvent(Instant.now(), operator, "",
                    "password.change", adminAccountService.username(), "OK", Map.of()));
        }
    }

    /** 修改口令请求体。 */
    public record ChangePasswordRequest(String currentPassword, String newPassword) {
    }
}
