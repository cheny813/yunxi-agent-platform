package io.yunxi.app;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.yunxi.runtime.tenant.CallIdentity;
import io.yunxi.runtime.tenant.TenantIdentityResolver;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * JWT 模式租户隔离端到端验证：持验签身份的调用方伪造 {@code X-Tenant-Id} 裸头时，
 * 经过真实 Spring Security Filter 链 + MVC 参数绑定，下游读到的必须是验签后的租户。
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(JwtTenantHeaderE2eTest.TenantProbeController.class)
@TestPropertySource(properties = {
        "yunxi.security.user-name=admin",
        "yunxi.security.user-password=test-secret",
        "yunxi.security.reset-admin-credential=true",
        "yunxi.identity.mode=jwt"
})
class JwtTenantHeaderE2eTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private TenantIdentityResolver identityResolver;

    @Test
    void forgedTenantHeader_isOverriddenByVerifiedIdentity() throws Exception {
        when(identityResolver.resolve(any())).thenReturn(
                Optional.of(new CallIdentity("tenant-A-verified", "u-42", "app-1")));

        // 探针端点经真实 Filter 链 + MVC @RequestHeader 绑定，回显 controller 实际读到的租户头。
        mockMvc.perform(get("/__test__/observed-tenant")
                        .with(SecurityMockMvcRequestPostProcessors.httpBasic("admin", "test-secret"))
                        .header("X-Tenant-Id", "tenant-B-forged"))
                .andExpect(status().isOk())
                .andExpect(content().string("tenant-A-verified"));
    }

    @Test
    void noSpiResult_authenticatedRequestIsRejectedWith401() throws Exception {
        when(identityResolver.resolve(any())).thenReturn(Optional.empty());

        // jwt 模式 fail-closed：已通过平台认证的请求若身份验签失败，直接 401，
        // 绝不回退裸头（回退即"验签失败的身份伪造后门"，见模块设计-第三方对接触发制能力 §二）。
        mockMvc.perform(get("/__test__/observed-tenant")
                        .with(SecurityMockMvcRequestPostProcessors.httpBasic("admin", "test-secret"))
                        .header("X-Tenant-Id", "tenant-B-forged"))
                .andExpect(status().isUnauthorized());
    }

    /** 测试专用探针：模拟四协议 Controller 读租户头的方式（@RequestHeader Map + getHeader）。 */
    @RestController
    static class TenantProbeController {
        @GetMapping("/__test__/observed-tenant")
        String observed(@org.springframework.web.bind.annotation.RequestHeader Map<String, String> headers,
                HttpServletRequest request) {
            String fromMap = headers.get("x-tenant-id");
            String fromRequest = request.getHeader("X-Tenant-Id");
            return fromMap != null ? fromMap : fromRequest;
        }
    }
}
