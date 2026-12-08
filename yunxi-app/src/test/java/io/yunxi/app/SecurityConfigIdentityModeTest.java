package io.yunxi.app;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import io.yunxi.app.config.IdentityProperties;
import io.yunxi.runtime.ProtocolUserIdResolver;
import io.yunxi.runtime.tenant.HeaderIdentityResolver;
import io.yunxi.runtime.tenant.TenantIdentityResolver;
import org.junit.jupiter.api.Test;

/**
 * 身份 SPI 接入守卫：dev 模式必须保持「认证主体名优先」的传统语义，只有 jwt 模式才让
 * UserIdCaptureFilter 走验签 SPI。
 */
class SecurityConfigIdentityModeTest {

    private final TenantIdentityResolver spi = new HeaderIdentityResolver();

    private SecurityConfig config(String mode) {
        IdentityProperties identity = new IdentityProperties();
        identity.setMode(mode);
        return new SecurityConfig(new SecurityProperties(), new ProtocolUserIdResolver(), spi, identity, null,
                null, null);
    }

    @Test
    void devMode_doesNotAttachSpi() {
        assertNull(config("dev").activeIdentityResolver(),
                "dev 模式必须回退传统解析，避免裸头覆盖 Basic 主体");
    }

    @Test
    void jwtMode_attachesSpi() {
        assertSame(spi, config("jwt").activeIdentityResolver());
    }

    @Test
    void uppercaseJwtMode_attachesSpi() {
        assertSame(spi, config(" JWT ").activeIdentityResolver());
    }
}
