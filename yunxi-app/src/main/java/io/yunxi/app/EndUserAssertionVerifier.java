package io.yunxi.app;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * 终端用户断言校验（纯函数，不访问注册表、不读配置）。
 *
 * <p>断言头格式：{@code appId=<A>&userId=<U>&exp=<unix秒>&sig=<base64url(HMAC-SHA256(规范串, secret))>}。
 * 规范串是去掉 {@code sig} 参数后的原样前缀 {@code appId=<A>&userId=<U>&exp=<E>}；验签密钥是入站请求头里
 * 已通过凭证验签的明文 secret——注册表只保存哈希，不提供明文，也不从注册表重算。</p>
 *
 * <p>本类只做纯校验，不持有应用授权状态；是否允许断言由调用方按应用注册记录判定。
 * TTL 上限 600 秒。校验失败只返回原因，由调用方拒绝请求，不回退为应用身份。</p>
 */
public final class EndUserAssertionVerifier {

    /** 终端用户断言头名。 */
    public static final String END_USER_HEADER = "X-Yunxi-End-User";
    /** 断言格式或签名不合法。 */
    public static final String REASON_INVALID = "end_user_assertion_invalid";
    /** 断言 appId 与已验凭证的 appId 不一致。 */
    public static final String REASON_APP_MISMATCH = "app_mismatch";
    /** 断言已过期或剩余有效期超出允许 TTL。 */
    public static final String REASON_EXPIRED = "expired";
    /** 应用注册记录未开启终端用户断言能力。 */
    public static final String REASON_FORBIDDEN = "forbidden";

    private static final String APP_PREFIX = "appId=";
    private static final String USER_PREFIX = "userId=";
    private static final String EXP_PREFIX = "exp=";
    private static final String SIG_PREFIX = "sig=";
    private static final long TTL_UPPER_BOUND_SECONDS = 600;

    /** 校验结果：{@code reason} 为 null 表示通过，否则是 401 响应原因。 */
    public record Result(String userId, String reason) {
        /** 通过结果。 */
        public static Result accepted(String userId) { return new Result(userId, null); }
        /** 拒绝结果。 */
        public static Result rejected(String reason) { return new Result(null, reason); }
    }

    /** 最大剩余有效期（秒），上限 600 秒。 */
    private final long maxTtlSeconds;

    /** 构造断言校验器。 */
    public EndUserAssertionVerifier(long maxTtlSeconds) {
        this.maxTtlSeconds = Math.max(0, Math.min(maxTtlSeconds, TTL_UPPER_BOUND_SECONDS));
    }

    /**
     * 按「格式 → appId 一致 → 有效期 → HMAC」的顺序校验断言。
     *
     * @param assertion 入站断言头原文
     * @param credentialAppId 已通过凭证验签的应用 ID
     * @param secret 入站已验凭证的明文密钥，仅用于计算 HMAC，不写入日志与审计
     * @param nowEpochSeconds 当前 Unix 秒
     * @return 通过时携带断言用户 ID，拒绝时携带原因
     */
    public Result verify(String assertion, String credentialAppId, String secret, long nowEpochSeconds) {
        if (assertion == null || assertion.isBlank()) {
            return Result.rejected(REASON_INVALID);
        }
        String[] parts = assertion.split("&", -1);
        if (parts.length != 4
                || !parts[0].startsWith(APP_PREFIX) || !parts[1].startsWith(USER_PREFIX)
                || !parts[2].startsWith(EXP_PREFIX) || !parts[3].startsWith(SIG_PREFIX)) {
            return Result.rejected(REASON_INVALID);
        }
        String assertedAppId = parts[0].substring(APP_PREFIX.length());
        String userId = parts[1].substring(USER_PREFIX.length());
        String expText = parts[2].substring(EXP_PREFIX.length());
        String signature = parts[3].substring(SIG_PREFIX.length());
        if (!isToken(assertedAppId) || !isToken(userId) || !isToken(expText)
                || !expText.chars().allMatch(c -> c >= '0' && c <= '9')
                || !signature.matches("[A-Za-z0-9_-]+")) {
            return Result.rejected(REASON_INVALID);
        }
        long exp;
        try {
            exp = Long.parseLong(expText);
        } catch (NumberFormatException e) {
            return Result.rejected(REASON_INVALID);
        }

        if (!assertedAppId.equals(credentialAppId)) {
            return Result.rejected(REASON_APP_MISMATCH);
        }
        long remaining = exp - nowEpochSeconds;
        if (remaining <= 0 || remaining > maxTtlSeconds) {
            return Result.rejected(REASON_EXPIRED);
        }

        String canonical = assertion.substring(0, assertion.lastIndexOf('&'));
        byte[] expected = hmac(canonical, secret);
        byte[] supplied;
        try {
            supplied = Base64.getUrlDecoder().decode(signature);
        } catch (IllegalArgumentException e) {
            return Result.rejected(REASON_INVALID);
        }
        if (!MessageDigest.isEqual(expected, supplied)) {
            return Result.rejected(REASON_INVALID);
        }
        return Result.accepted(userId);
    }

    /** 参数值不得为空、空白或含分隔符。 */
    private static boolean isToken(String value) {
        return value != null && value.matches("[^\\s=&]+");
    }

    /** 对规范串计算 HMAC-SHA256 原始字节。 */
    private static byte[] hmac(String canonical, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("HMAC-SHA256 不可用", e);
        }
    }
}
