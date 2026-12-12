package io.yunxi.app.admin;

import io.yunxi.app.ApplicationCredentialAuthenticator;
import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.ApplicationCredential;
import io.yunxi.definition.ApplicationCredentialStatus;
import io.yunxi.observability.AdminAuditEvent;
import io.yunxi.observability.AdminAuditSink;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 控制平面：第三方应用调用凭证管理（创建 / 列示 / 撤销）。
 *
 * <p>明文密钥仅在创建响应首返一次，ConfigCenter 只存 keyPrefix 与 SHA-256 hash——与框架
 * Vault（Agent 访问外部工具的凭据）语义不同，本端点管理的是应用调用平台的身份凭证。</p>
 */
@RestController
@RequestMapping("/v1/admin/application-credentials")
public class ApplicationCredentialAdminController {

    /** 创建响应：明文仅此一次返回，之后不可恢复。 */
    public record CreateResult(ApplicationCredential credential, String plaintext) {
    }

    /** 创建请求：keyId 由管理方指定，secret 服务端安全随机生成（不经 URL 传输）。 */
    public record CreateRequest(String appId, String keyId) {
    }

    /** 轮换时生成新 keyId 与明文 secret 的工厂（生产用安全随机，测试注入固定值）。 */
    public interface RotationKeyFactory {
        /** 生成新 keyId（生产安全随机，测试可注入固定值）。 */
        String newKeyId();
        /** 生成新明文 secret（生产安全随机，测试可注入固定值）。 */
        String newSecret();
    }

    /** 共享配置中心：凭证的原子写入与查询入口。 */
    private final ConfigCenter configCenter;
    /** 管理审计出口：记录凭证管理操作。 */
    private final AdminAuditSink auditSink;
    /** 凭证验签服务：供 verify 自检复用。 */
    private final ApplicationCredentialAuthenticator authenticator;
    /** 密钥生成工厂：创建与轮换时生成 keyId/secret。 */
    private final RotationKeyFactory keyFactory;
    /** 平台安全属性：读取凭证轮换 GRACE 宽限窗口（分钟）。 */
    private final io.yunxi.app.SecurityProperties securityProperties;

    /** 注入配置中心、审计出口、验签服务、密钥工厂与安全属性；版本递增由 ConfigCenter 写路径统一负责。 */
    public ApplicationCredentialAdminController(ConfigCenter configCenter, AdminAuditSink auditSink,
            ApplicationCredentialAuthenticator authenticator, RotationKeyFactory keyFactory,
            io.yunxi.app.SecurityProperties securityProperties) {
        this.configCenter = configCenter;
        this.auditSink = auditSink;
        this.authenticator = authenticator;
        this.keyFactory = keyFactory;
        this.securityProperties = securityProperties;
    }

    /** 创建凭证：secret 服务端安全随机生成，明文仅此一次返回；落库仅存前缀 + hash。 */
    @PostMapping
    public ResponseEntity<Object> create(@org.springframework.web.bind.annotation.RequestBody CreateRequest request) {
        if (request == null || request.appId() == null || request.appId().isBlank()
                || request.keyId() == null || request.keyId().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "invalid_request"));
        }
        String secret = keyFactory.newSecret();
        String prefix = secret.substring(0, Math.min(8, secret.length()));
        ApplicationCredential credential = ApplicationCredential.active(
                request.appId(), request.keyId(), prefix, sha256(secret));
        // 原子插入判重（保持并发 409 正确性，不用 check-then-act）
        if (!configCenter.registerCredentialIfAbsent(credential)) {
            return ResponseEntity.status(409).body(
                    Map.of("error", "credential_exists", "keyId", request.keyId()));
        }
        // 写入成功后由 ConfigCenter 递增版本；Redis 故障不阻断已落库的创建。
        audit("credential.create", request.keyId(), request.appId(), "SUCCESS");
        return ResponseEntity.ok(new CreateResult(credential, secret));
    }

    /**
     * 双密钥 GRACE 轮换：新密钥 ACTIVE，旧密钥转 GRACE（仍可验签）并记血缘，明文仅此一次返回。
     * 旧密钥按 {@code yunxi.security.credential-grace-minutes}（默认 1440）携带过期时间，到期由
     * 凭证过期扫描自动转 REVOKED；配置 <=0 时宽限期无界，仅可通过 DELETE 端点提前结束宽限期。
     */
    @PostMapping("/{appId}/{keyId}/rotate")
    public ResponseEntity<Object> rotate(@PathVariable String appId, @PathVariable String keyId) {
        ApplicationCredential old = configCenter.getCredential(appId, keyId).orElse(null);
        if (old == null) {
            return ResponseEntity.notFound().build();
        }
        if (old.status() != ApplicationCredentialStatus.ACTIVE) {
            return ResponseEntity.badRequest().body(Map.of("error", "credential_not_active", "keyId", keyId));
        }
        String newKeyId = keyFactory.newKeyId();
        String newSecret = keyFactory.newSecret();
        ApplicationCredential graced = old.withStatus(ApplicationCredentialStatus.GRACE, newKeyId);
        if (securityProperties.getCredentialGraceMinutes() > 0) {
            graced = graced.withExpiry(java.time.Instant.now()
                    .plusSeconds(securityProperties.getCredentialGraceMinutes() * 60L).toString());
        }
        ApplicationCredential fresh = ApplicationCredential.active(
                appId, newKeyId,
                newSecret.substring(0, Math.min(8, newSecret.length())),
                sha256(newSecret));
        // 每次写入由 ConfigCenter 递增租户配置族版本，其它实例下次读即追平。
        configCenter.registerCredential(graced);
        configCenter.registerCredential(fresh);
        audit("credential.rotate", keyId, appId, "SUCCESS");
        return ResponseEntity.ok(new CreateResult(fresh, newSecret));
    }

    /** 凭证验签自检：返回指定密钥当前是否可通过（GRACE 窗口内新旧均为 true），结果写审计。 */
    @PostMapping("/{appId}/{keyId}/verify")
    public ResponseEntity<Object> verify(@PathVariable String appId, @PathVariable String keyId,
            @org.springframework.web.bind.annotation.RequestBody VerifyRequest request) {
        boolean ok = request != null && authenticator.authenticate(appId, keyId, request.secret());
        audit("credential.verify", keyId, appId, ok ? "SUCCESS" : "DENIED");
        return ResponseEntity.ok(Map.of("authenticated", ok));
    }

    /** 验签自检请求体（secret 不经 URL 传输）。 */
    public record VerifyRequest(String secret) {
    }

    /** 列示某应用名下凭证（永不含明文），写审计。 */
    @GetMapping("/{appId}")
    public List<ApplicationCredential> list(@PathVariable String appId) {
        audit("credential.list", appId, appId, "SUCCESS");
        return configCenter.listCredentials(appId);
    }

    /** 撤销凭证（转 REVOKED，验签永久拒绝）。 */
    @DeleteMapping("/{appId}/{keyId}")
    public ResponseEntity<Object> revoke(@PathVariable String appId, @PathVariable String keyId) {
        ApplicationCredential current = configCenter.getCredential(appId, keyId).orElse(null);
        if (current == null) {
            return ResponseEntity.notFound().build();
        }
        // 连带撤销 GRACE 前驱；每次写入由 ConfigCenter 递增版本。
        java.util.List<ApplicationCredential> predecessors =
                configCenter.listCredentials(appId).stream()
                        .filter(c -> keyId.equals(c.rotatedTo())
                                && c.status() != ApplicationCredentialStatus.REVOKED)
                        .toList();
        configCenter.registerCredential(
                current.withStatus(ApplicationCredentialStatus.REVOKED, null));
        for (ApplicationCredential c : predecessors) {
            configCenter.registerCredential(
                    c.withStatus(ApplicationCredentialStatus.REVOKED, null));
        }
        audit("credential.revoke", keyId, appId, "SUCCESS");
        return ResponseEntity.ok(Map.of("revoked", keyId));
    }

    /** 统一审计写入：operator 取当前安全上下文主体，tenantId 由 appId 关联（管理操作不在租户上下文）。 */
    private void audit(String action, String target, String appId, String outcome) {
        String operator = "admin";
        try {
            var auth = org.springframework.security.core.context.SecurityContextHolder.getContext()
                    .getAuthentication();
            if (auth != null && auth.getName() != null && !auth.getName().isBlank()) {
                operator = auth.getName();
            }
        } catch (RuntimeException ignored) {
            // 无安全上下文（纯单元测试）时保留 "admin" 兜底。
        }
        auditSink.emit(new AdminAuditEvent(java.time.Instant.now(), operator, "",
                action, target, outcome, Map.of("appId", appId)));
    }

    /** 对明文做 SHA-256 并 Base64 编码；算法不可用时抛 IllegalStateException。 */
    private static String sha256(String value) {
        try {
            return Base64.getEncoder().encodeToString(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }
}
