package io.yunxi.definition;

import java.time.Instant;

/**
 * 第三方应用调用凭证（app 轴的身份密钥，经 {@code ConfigCenter} 持久化）。
 *
 * <p>密钥明文只在创建 / 轮换响应首返一次，本 record 仅存前缀（供调用方自报 keyId 定位）
 * 与 SHA-256 hash（供验签恒定时间比较）。轮换采用双密钥 GRACE：新密钥 ACTIVE，
 * 旧密钥转 GRACE 仍可验签，直到显式撤销或过期转 REVOKED。</p>
 *
 * <p>状态机：ACTIVE → GRACE（被新密钥替代）→ REVOKED（撤销）。新密钥可直接 ACTIVE 创建，
 * 不经过 GRACE。{@code rotatedTo} 记录替代本密钥的新 keyId（血缘）。</p>
 */
public record ApplicationCredential(
        /** 关联应用（对齐 RegisteredApplication.appId）。 */
        String appId,
        /** 密钥唯一标识（调用方在 X-Yunxi-Key-Id 头自报，用于定位候选凭证）。 */
        String keyId,
        /** 密钥前缀（明文前 8 位，仅展示与定位，不参与验签）。 */
        String keyPrefix,
        /** 密钥 SHA-256 hash（Base64，恒定时间比较的真相源）。 */
        String secretHash,
        /** 当前状态。 */
        ApplicationCredentialStatus status,
        /** 替代本密钥的新 keyId（ACTIVE 时为 null；GRACE 时指向新密钥）。 */
        String rotatedTo,
        /** 创建时间，ISO-8601。 */
        String createdAt,
        /** 最近更新时间（状态变更时刷新），ISO-8601。 */
        String updatedAt,
        /** 过期时间，ISO-8601；null 表示不过期。 */
        String expiresAt) {

    /** 新建 ACTIVE 凭证；时间戳取当前时刻。 */
    public static ApplicationCredential active(String appId, String keyId, String keyPrefix, String secretHash) {
        String now = Instant.now().toString();
        return new ApplicationCredential(appId, keyId, keyPrefix, secretHash,
                ApplicationCredentialStatus.ACTIVE, null, now, now, null);
    }

    /** 状态变更：返回新实例（不可变 record 语义）并刷新 {@code updatedAt}，过期时间不变。 */
    public ApplicationCredential withStatus(ApplicationCredentialStatus next, String rotatedTo) {
        return new ApplicationCredential(appId, keyId, keyPrefix, secretHash, next, rotatedTo,
                createdAt, Instant.now().toString(), expiresAt);
    }

    /** 变更过期时间：返回新实例（不可变 record 语义）并刷新 {@code updatedAt}，其余字段不变。 */
    public ApplicationCredential withExpiry(String expiresAt) {
        return new ApplicationCredential(appId, keyId, keyPrefix, secretHash, status, rotatedTo,
                createdAt, Instant.now().toString(), expiresAt);
    }

    /** 存储键：{@code <appId>:<keyId>}。 */
    public String itemId() {
        return appId + ":" + keyId;
    }
}
