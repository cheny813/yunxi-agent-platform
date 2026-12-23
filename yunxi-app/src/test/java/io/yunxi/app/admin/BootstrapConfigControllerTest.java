package io.yunxi.app.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.yunxi.runtime.tenant.TenantConfig;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 部署配置只读端点契约：按组返回当前生效的 bootstrap 配置与来源标注；敏感值一律掩码，
 * 不回显明文；端点无写路径（连接参数是 ConfigCenter 自身依赖，不存在存库热改形态）。
 */
class BootstrapConfigControllerTest {

    private MockEnvironment environment;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        environment = new MockEnvironment();
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new BootstrapConfigController(environment, TenantConfig.DISABLED))
                .setMessageConverters(new MappingJackson2HttpMessageConverter())
                .build();
    }

    @Test
    void get_returnsGroupedReadOnlyConfig() throws Exception {
        environment.setProperty("yunxi.identity.mode", "jwt");
        environment.setProperty("spring.data.redis.host", "redis.internal");

        mockMvc.perform(get("/v1/admin/bootstrap-config"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.groups").isArray())
                .andExpect(jsonPath("$.note").isNotEmpty())
                .andExpect(jsonPath("$.groups[?(@.title == 'PostgreSQL（ConfigCenter 真相源）')].items[?(@.key == 'POSTGRES_JDBC_URL')].value")
                        .value("jdbc:postgresql://localhost:5432/yunxi_agent_platform"))
                .andExpect(jsonPath("$.groups[?(@.title == '身份鉴权')].items[?(@.key == 'yunxi.identity.mode')].value")
                        .value("jwt"))
                .andExpect(jsonPath("$.groups[?(@.title == 'Redis 连接')].items[?(@.key == 'REDIS_HOST')].value")
                        .value("redis.internal"))
                .andExpect(jsonPath("$.defaultTenant").value("default"))
                .andExpect(jsonPath("$.tenantEnabled").value(false))
                .andExpect(jsonPath("$.groups[?(@.title == '租户归属')].items[?(@.key == 'yunxi.tenant.default-tenant')].value")
                        .value("default"));
    }

    @Test
    void get_exposesConfiguredDefaultTenantFromTenantConfig() throws Exception {
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new BootstrapConfigController(environment, new TenantConfig(true, "acme")))
                .setMessageConverters(new MappingJackson2HttpMessageConverter())
                .build();

        mockMvc.perform(get("/v1/admin/bootstrap-config"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.defaultTenant").value("acme"))
                .andExpect(jsonPath("$.tenantEnabled").value(true))
                .andExpect(jsonPath("$.groups[?(@.title == '租户归属')].items[?(@.key == 'yunxi.tenant.default-tenant')].value")
                        .value("acme"))
                .andExpect(jsonPath("$.groups[?(@.title == '租户归属')].items[?(@.key == 'yunxi.tenant.enabled')].value")
                        .value("true"));
    }

    @Test
    void get_masksSensitiveValues() throws Exception {
        String body = mockMvc.perform(get("/v1/admin/bootstrap-config"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        // 掩码条目：密码 / JWKS 凭证类值一律不回显明文（本进程无对应环境变量 → 未设置占位）
        assertThat(body).doesNotContain("redispass");
        assertThat(body).contains("（未设置）");
        assertThat(body).doesNotContain("YUNXI_SECURITY_USER_PASSWORD");
    }

    /** 掩码纯函数：有值即掩码，明文永不进入响应。 */
    @Test
    void maskOrUnsetMasksAnyPresentValue() {
        assertThat(BootstrapConfigController.maskOrUnset("super-secret")).isEqualTo("******");
        assertThat(BootstrapConfigController.maskOrUnset("")).isEqualTo("（未设置）");
        assertThat(BootstrapConfigController.maskOrUnset(null)).isEqualTo("（未设置）");
    }

    @Test
    void get_reportsEnvironmentSourceWhenEnvInjected() {
        // 来源推断是纯函数：环境变量存在 → environment，否则 default（片段默认值）。
        assertThat(BootstrapConfigController.sourceOf(key -> "v")).isEqualTo("environment");
        assertThat(BootstrapConfigController.sourceOf(key -> null)).isEqualTo("default");
        // 与真实环境变量读取等价
        assertThat(BootstrapConfigController.sourceOfReal("PATH")).isEqualTo("environment");
        assertThat(BootstrapConfigController.sourceOfReal("YUNXI_DEFINITELY_UNSET_VAR_XYZ")).isEqualTo("default");
    }

    /** 占位引用保证 groups 内条目形状固定（key/label/value/source/masked），前端契约不漂移。 */
    @Test
    void itemShapeIsStable() {
        Map<String, Object> item = BootstrapConfigController.item("K", "标签", "值", "default", false);
        assertThat(item.keySet()).containsExactlyInAnyOrder("key", "label", "value", "source", "masked");
    }
}
