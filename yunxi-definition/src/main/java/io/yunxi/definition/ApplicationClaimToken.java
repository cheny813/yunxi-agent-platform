package io.yunxi.definition;

import java.time.Instant;

/**
 * 已批准申请单的一次性领取令牌（仅存 SHA-256 hash，明文只在签发响应首返一次）。
 *
 * <p>令牌绑定单个申请单，短时有效且单次消费；消费后不可再领取，管理员可在未消费时重签。</p>
 */
public record ApplicationClaimToken(
        /** 关联申请单号。 */
        String requestId,
        /** 令牌 SHA-256 hash（Base64）。 */
        String tokenHash,
        /** 签发时间，ISO-8601。 */
        String issuedAt,
        /** 过期时间，ISO-8601。 */
        String expiresAt,
        /** 是否已消费。 */
        boolean consumed,
        /** 消费时间，ISO-8601；未消费为 null。 */
        String consumedAt) {

    /** 签发未消费令牌。 */
    public static ApplicationClaimToken issued(String requestId, String tokenHash, String expiresAt) {
        return new ApplicationClaimToken(requestId, tokenHash, Instant.now().toString(),
                expiresAt, false, null);
    }

    /** 标记令牌已消费；已消费时抛异常。 */
    public ApplicationClaimToken consume() {
        if (consumed) {
            throw new IllegalStateException("领取令牌已消费: " + requestId);
        }
        return new ApplicationClaimToken(requestId, tokenHash, issuedAt, expiresAt,
                true, Instant.now().toString());
    }

    /** 判断令牌在给定时刻是否已过期。 */
    public boolean isExpired(Instant now) {
        try {
            return now.isAfter(Instant.parse(expiresAt));
        } catch (RuntimeException e) {
            return true;
        }
    }
}
