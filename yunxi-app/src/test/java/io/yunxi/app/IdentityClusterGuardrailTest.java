package io.yunxi.app;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.yunxi.app.config.IdentityProperties;
import io.yunxi.runtime.tenant.HeaderIdentityResolver;
import io.yunxi.runtime.tenant.TenantIdentityResolver;
import org.junit.jupiter.api.Test;

/**
 * 集群形态 + dev 身份的组合守卫：cluster 多实例生产部署绝不允许裸头身份（每实例自行信任裸头
 * 即可被任意内网调用方伪造身份跨实例越权），启动期直接拒绝。standalone 下 dev 合法（本地开发）。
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
                () -> configuration.tenantIdentityResolver(devIdentity(), "cluster"));
        assertTrue(ex.getMessage().contains("yunxi.identity.mode=dev"),
                "拒绝信息必须指明 dev 身份与 cluster 形态不兼容");
    }

    @Test
    void standaloneMode_withDevIdentity_returnsHeaderResolver() {
        TenantIdentityResolver resolver = configuration.tenantIdentityResolver(devIdentity(), "standalone");
        assertInstanceOf(HeaderIdentityResolver.class, resolver, "单机形态 dev 身份合法");
    }

    @Test
    void clusterMode_withDevIdentity_failsFast() {
        // 集群 + dev 裸头身份在多实例下可被伪造跨实例越权，装配期必须拒绝。
        assertThrows(IllegalStateException.class,
                () -> configuration.tenantIdentityResolver(devIdentity(), "cluster"));
    }
}
