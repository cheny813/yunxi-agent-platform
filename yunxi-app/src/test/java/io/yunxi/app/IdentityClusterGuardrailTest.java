package io.yunxi.app;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.yunxi.app.config.IdentityProperties;
import io.yunxi.runtime.tenant.HeaderIdentityResolver;
import io.yunxi.runtime.tenant.TenantIdentityResolver;
import org.junit.jupiter.api.Test;

/**
 * 启动期身份守卫：裸头 dev 身份只允许本地开发；集群形态或生产 profile 下必须 fail-fast。
 */
class IdentityClusterGuardrailTest {

    private final RuntimeConfiguration configuration = new RuntimeConfiguration();

    private IdentityProperties devIdentity() {
        IdentityProperties properties = new IdentityProperties();
        properties.setMode("dev");
        return properties;
    }

    @Test
    void clusterMode_withDevIdentity_rejectsStartup() {
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> configuration.tenantIdentityResolver(devIdentity(), "cluster", ""));
        assertTrue(ex.getMessage().contains("yunxi.identity.mode=dev"),
                "拒绝信息必须指明 dev 身份与 cluster 形态不兼容");
    }

    @Test
    void productionProfile_withDevIdentity_rejectsStartup() {
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> configuration.tenantIdentityResolver(devIdentity(), "standalone", "prod"));
        assertTrue(ex.getMessage().contains("YUNXI_IDENTITY_MODE=jwt"),
                "拒绝信息必须给出可执行的改法");
    }

    @Test
    void upperCaseProductionProfile_withDevIdentity_rejectsStartup() {
        assertThrows(IllegalStateException.class,
                () -> configuration.tenantIdentityResolver(devIdentity(), "standalone", "PRODUCTION"));
    }

    @Test
    void mixedProfilesWithProduction_withDevIdentity_rejectsStartup() {
        assertThrows(IllegalStateException.class,
                () -> configuration.tenantIdentityResolver(devIdentity(), "standalone", "dev, prod "));
    }

    @Test
    void mixedProfilesWithoutProduction_withDevIdentity_returnsHeaderResolver() {
        TenantIdentityResolver resolver = configuration.tenantIdentityResolver(
                devIdentity(), "standalone", "dev, staging");
        assertInstanceOf(HeaderIdentityResolver.class, resolver, "非生产多 profile 下 dev 身份合法");
    }

    @Test
    void devProfile_withDevIdentity_returnsHeaderResolver() {
        TenantIdentityResolver resolver = configuration.tenantIdentityResolver(devIdentity(), "standalone", "dev");
        assertInstanceOf(HeaderIdentityResolver.class, resolver, "本地 profile 下 dev 身份合法");
    }

    @Test
    void blankProfiles_withDevIdentity_returnsHeaderResolver() {
        TenantIdentityResolver resolver = configuration.tenantIdentityResolver(devIdentity(), "standalone", "");
        assertInstanceOf(HeaderIdentityResolver.class, resolver, "未激活 profile 时保持既有 dev 行为");
    }
}
