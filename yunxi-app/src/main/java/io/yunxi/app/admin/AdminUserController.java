package io.yunxi.app.admin;

import io.yunxi.app.AdminAccountService;
import io.yunxi.app.AdminAccountWriteGuard;
import io.yunxi.app.AdminIdentityResolver;
import io.yunxi.definition.AdminAccountStatus;
import io.yunxi.definition.AdminCredential;
import io.yunxi.definition.AdminMenuCatalog;
import io.yunxi.definition.AdminTenantScope;
import io.yunxi.observability.AdminAuditEvent;
import io.yunxi.observability.AdminAuditSink;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 平台管理员账号全生命周期端点：列表、创建、状态、删除、授权与当前账号授权视图。 */
@RestController
@RequestMapping("/v1/admin/users")
public class AdminUserController {

    private final AdminAccountService adminAccountService;
    private final ObjectProvider<AdminAuditSink> adminAuditSinkProvider;
    private final AdminAccountWriteGuard writeGuard;
    private final AdminIdentityResolver identityResolver;

    public AdminUserController(AdminAccountService adminAccountService,
            ObjectProvider<AdminAuditSink> adminAuditSinkProvider,
            AdminAccountWriteGuard writeGuard,
            AdminIdentityResolver identityResolver) {
        this.adminAccountService = Objects.requireNonNull(adminAccountService, "adminAccountService");
        this.adminAuditSinkProvider = Objects.requireNonNull(adminAuditSinkProvider, "adminAuditSinkProvider");
        this.writeGuard = Objects.requireNonNull(writeGuard, "writeGuard");
        this.identityResolver = Objects.requireNonNull(identityResolver, "identityResolver");
    }

    /** 返回全部平台管理员账号（仅用户名、状态与更新时刻，不携带口令哈希）。 */
    @GetMapping
    public Map<String, Object> listUsers() {
        return Map.of("users", adminAccountService.listUsers());
    }

    /** 创建平台管理员账号：仅全权限管理员可操作，重名 409，非法输入 400。 */
    @PostMapping
    public ResponseEntity<?> createUser(@RequestBody CreateUserRequest request,
            java.security.Principal principal) {
        writeGuard.requireFullAccess();
        boolean created;
        try {
            created = adminAccountService.createUser(request.username(), request.password());
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
        if (!created) {
            return ResponseEntity.status(409).body(Map.of("error", "用户名已存在"));
        }
        emitAudit(operator(principal), request.username());
        return ResponseEntity.ok(Map.of("created", true));
    }

    /** 当前登录账号的授权信息：前端据此渲染菜单/按钮与收缩租户范围（不携带口令哈希）。 */
    @GetMapping("/me")
    public MeView me() {
        AdminCredential credential = identityResolver.current();
        return new MeView(credential.username(), credential.status(), credential.menuPermissions(),
                credential.tenantScope(), credential.allowedTenantIds());
    }

    /** 可授权的菜单码目录，前端表单与后端校验共用同一真相源。 */
    @GetMapping("/menu-catalog")
    public Map<String, Object> menuCatalog() {
        return Map.of("codes", AdminMenuCatalog.CODES);
    }

    /** 当前账号授权视图（不含口令哈希）。 */
    public record MeView(String username, AdminAccountStatus status, java.util.List<String> menuPermissions,
            AdminTenantScope tenantScope, java.util.List<String> allowedTenantIds) {
    }

    /** 停用 / 重新启用账号：仅全权限管理员可操作，最后一个全权限管理员不可停用。 */
    @PostMapping("/{username}/status")
    public ResponseEntity<?> changeStatus(@PathVariable String username,
            @RequestBody StatusRequest request, java.security.Principal principal) {
        writeGuard.requireFullAccess();
        try {
            if (request.status() == AdminAccountStatus.DISABLED) {
                adminAccountService.disableUser(username);
            } else if (request.status() == AdminAccountStatus.ACTIVE) {
                adminAccountService.enableUser(username);
            } else {
                return ResponseEntity.badRequest().body(Map.of("error", "状态不合法"));
            }
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
        emitAudit(operator(principal), "user.status", username);
        return ResponseEntity.ok(Map.of("changed", true));
    }

    /** 删除账号：仅全权限管理员可操作，最后一个全权限管理员不可删除。 */
    @DeleteMapping("/{username}")
    public ResponseEntity<?> deleteUser(@PathVariable String username,
            java.security.Principal principal) {
        writeGuard.requireFullAccess();
        try {
            if (!adminAccountService.deleteUser(username)) {
                return ResponseEntity.status(404).body(Map.of("error", "账号不存在"));
            }
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
        emitAudit(operator(principal), "user.delete", username);
        return ResponseEntity.ok(Map.of("deleted", true));
    }

    /** 授权：仅全权限管理员可操作，设置菜单权限码与租户数据域（全量替换）。 */
    @PutMapping("/{username}/grant")
    public ResponseEntity<?> grantUser(@PathVariable String username,
            @RequestBody GrantRequest request, java.security.Principal principal) {
        writeGuard.requireFullAccess();
        try {
            adminAccountService.grantUser(username, request.menuPermissions(),
                    request.tenantScope(), request.allowedTenantIds());
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
        emitAudit(operator(principal), "user.grant", username);
        return ResponseEntity.ok(Map.of("granted", true));
    }

    /** 审计操作者名：优先取认证主体，缺失时取统一身份解析结果。 */
    private String operator(java.security.Principal principal) {
        return principal == null ? identityResolver.current().username() : principal.getName();
    }

    /** 记管理审计；payload 不携带任何口令内容。 */
    private void emitAudit(String operator, String action, String target) {
        AdminAuditSink sink = adminAuditSinkProvider.getIfAvailable();
        if (sink != null) {
            sink.emit(new AdminAuditEvent(Instant.now(), operator, "", action, target, "OK", Map.of()));
        }
    }

    /** 记 user.create 管理审计；payload 不携带任何口令内容。 */
    private void emitAudit(String operator, String target) {
        emitAudit(operator, "user.create", target);
    }

    /** 创建用户请求体。 */
    public record CreateUserRequest(String username, String password) {
    }

    /** 状态变更请求体。 */
    public record StatusRequest(AdminAccountStatus status) {
    }

    /** 授权请求体：菜单权限码 + 租户数据域。 */
    public record GrantRequest(List<String> menuPermissions, AdminTenantScope tenantScope,
            List<String> allowedTenantIds) {
    }
}
