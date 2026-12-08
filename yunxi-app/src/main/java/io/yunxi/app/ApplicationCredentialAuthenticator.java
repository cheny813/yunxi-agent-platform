package io.yunxi.app;

import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.ApplicationCredential;
import io.yunxi.definition.ApplicationCredentialStatus;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;

/**
 * 第三方应用凭证验签（纯函数服务）。
 *
 * <p>调用方自报 appId + keyId + secret，本服务从 ConfigCenter 内存镜像取凭证 hash，
 * 恒定时间比较。ACTIVE 与 GRACE 均通过——GRACE 即双密钥轮换的宽限期语义：新密钥 ACTIVE，
 * 旧密钥 GRACE 仍可验签，直到显式撤销。REVOKED 与不存在一律拒绝（fail-closed）。</p>
 */
public final class ApplicationCredentialAuthenticator {

    /** 共享配置中心：提供凭证 hash 的内存镜像；读路径自带版本栅栏，保证镜像不落后于共享存储。 */
    private final ConfigCenter configCenter;
    /** 可选度量注册表：验签成功记固定名计数器，null 时不记（no-op）。 */
    private final io.yunxi.observability.MetricRegistry metrics;

    /** 测试 / 无度量装配：用量指标走 no-op，不影响验签核心。 */
    public ApplicationCredentialAuthenticator(ConfigCenter configCenter) {
        this(configCenter, null);
    }

    /** 生产装配：验签成功记固定名计数器 credential.verify.success（不按 appId 建无限 counters）。 */
    public ApplicationCredentialAuthenticator(ConfigCenter configCenter,
            io.yunxi.observability.MetricRegistry metrics) {
        this.configCenter = java.util.Objects.requireNonNull(configCenter, "configCenter");
        this.metrics = metrics;
    }

    /** 验签：凭证状态走真相源直读（镜像落后期间撤销也必须立即生效），本服务只做纯判定。 */
    public boolean authenticate(String appId, String keyId, String secret) {
        if (appId == null || keyId == null || secret == null) {
            return false;
        }
        ApplicationCredential credential = configCenter.getCredentialDirect(appId, keyId).orElse(null);
        // 真相源直读为空即拒绝：不回落镜像，避免已删除凭证被镜像"复活"造成认证旁路。
        if (credential == null || credential.status() == ApplicationCredentialStatus.REVOKED) {
            return false;
        }
        if (credential.expiresAt() != null && !credential.expiresAt().isBlank()) {
            try {
                if (java.time.Instant.now().isAfter(java.time.Instant.parse(credential.expiresAt()))) {
                    return false;
                }
            } catch (RuntimeException e) {
                return false;
            }
        }
        boolean valid = MessageDigest.isEqual(
                sha256(secret).getBytes(StandardCharsets.UTF_8),
                credential.secretHash().getBytes(StandardCharsets.UTF_8));
        if (valid && metrics != null) {
            // 固定名避免高基数（appId 维度交给 Micrometer bridge 的 tag，最小度量面不建无限 counters）。
            metrics.incrementCounter("credential.verify.success");
        }
        return valid;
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
