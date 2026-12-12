package io.yunxi.example.nutritionist.bff;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/**
 * 按平台约定的规范串签发终端用户断言头。
 */
@Component
public class EndUserAssertionIssuer {

    private static final int TTL_SECONDS = 240;

    private final BffProperties properties;

    public EndUserAssertionIssuer(BffProperties properties) {
        this.properties = properties;
    }

    /**
     * 生成 X-Yunxi-End-User 的值：规范串后面附加以应用 secret 计算的 HMAC-SHA256 签名。
     *
     * @param userId 终端用户标识
     * @return 断言头值
     */
    public String issue(String userId) {
        long exp = Instant.now().getEpochSecond() + TTL_SECONDS;
        String canonical = "appId=" + properties.getAppId()
                + "&userId=" + userId
                + "&exp=" + exp;
        return canonical + "&sig=" + sign(canonical);
    }

    private String sign(String canonical) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(properties.getSecret().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Unable to initialize HMAC-SHA256", e);
        }
    }
}
