package io.yunxi.app.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.yunxi.config.ConfigCenter;
import io.yunxi.config.ConfigFragment;
import io.yunxi.observability.AdminAuditSink;
import io.yunxi.runtime.middleware.ResilienceThresholds;
import io.yunxi.runtime.middleware.ResilienceThresholdsHolder;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * resilience 阈值管理端契约：GET 返回配置值 / 生效值 / 来源；PUT 校验后落片段（广播生效）+
 * 本实例即时应用 + 审计；非法参数 400 不落库。
 */
class ResilienceAdminControllerTest {

    private ResilienceThresholdsManager manager;
    private ConfigCenter configCenter;
    private AdminAuditSink adminAuditSink;
    private ResilienceThresholdsHolder holder;
    private MockMvc mockMvc;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        manager = mock(ResilienceThresholdsManager.class);
        configCenter = mock(ConfigCenter.class);
        adminAuditSink = mock(AdminAuditSink.class);
        ObjectProvider<AdminAuditSink> auditProvider = mock(ObjectProvider.class);
        when(auditProvider.getIfAvailable()).thenReturn(adminAuditSink);
        holder = new ResilienceThresholdsHolder(ResilienceThresholds.defaults());
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new ResilienceAdminController(manager, configCenter, holder, auditProvider))
                .setMessageConverters(new MappingJackson2HttpMessageConverter())
                .build();
    }

    @Test
    void get_returnsConfiguredEffectiveAndSource() throws Exception {
        ResilienceThresholds stored = new ResilienceThresholds(20, 70, 300, 3, 50);
        when(manager.configured()).thenReturn(Optional.of(stored));

        mockMvc.perform(get("/v1/admin/resilience"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.configured.slidingWindowSize").value(20))
                .andExpect(jsonPath("$.effective.limitForPeriod").value(100))
                .andExpect(jsonPath("$.source").value("fragment"));
    }

    @Test
    void get_withoutFragment_reportsFallbackSource() throws Exception {
        when(manager.configured()).thenReturn(Optional.empty());
        when(manager.fallbackThresholds()).thenReturn(ResilienceThresholds.defaults());

        mockMvc.perform(get("/v1/admin/resilience"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.configured").doesNotExist())
                .andExpect(jsonPath("$.source").value("fallback"))
                .andExpect(jsonPath("$.effective.limitForPeriod").value(100));
    }

    @Test
    void put_validatesAndPersistsFragmentAppliesAndAudits() throws Exception {
        mockMvc.perform(put("/v1/admin/resilience")
                        .contentType("application/json")
                        .content("""
                                {"slidingWindowSize": 20, "failureRateThreshold": 70,
                                 "limitForPeriod": 300, "limitRefreshSeconds": 3, "waitOpenSeconds": 50}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.limitForPeriod").value(300));

        ArgumentCaptor<ConfigFragment> captor = ArgumentCaptor.forClass(ConfigFragment.class);
        verify(configCenter).registerFragment(captor.capture());
        ConfigFragment fragment = captor.getValue();
        assertThat(fragment.id()).isEqualTo(ResilienceThresholdsManager.FRAGMENT_ID);
        assertThat(fragment.kind()).isEqualTo(ResilienceThresholdsManager.FRAGMENT_KIND);
        assertThat(ResilienceThresholdsManager.validate(fragment.content()))
                .isEqualTo(new ResilienceThresholds(20, 70, 300, 3, 50));
        assertThat(holder.get().limitForPeriod()).isEqualTo(300);
        verify(adminAuditSink).emit(any());
    }

    @Test
    void put_invalidParams_rejectedWithoutPersisting() throws Exception {
        mockMvc.perform(put("/v1/admin/resilience")
                        .contentType("application/json")
                        .content("""
                                {"slidingWindowSize": 0, "failureRateThreshold": 50,
                                 "limitForPeriod": 100, "limitRefreshSeconds": 1, "waitOpenSeconds": 30}
                                """))
                .andExpect(status().isBadRequest());
        mockMvc.perform(put("/v1/admin/resilience")
                        .contentType("application/json")
                        .content("""
                                {"slidingWindowSize": 10, "failureRateThreshold": 101,
                                 "limitForPeriod": 100, "limitRefreshSeconds": 1, "waitOpenSeconds": 30}
                                """))
                .andExpect(status().isBadRequest());
        mockMvc.perform(put("/v1/admin/resilience")
                        .contentType("application/json")
                        .content("""
                                {"slidingWindowSize": 10, "failureRateThreshold": 50, "limitForPeriod": 100}
                                """))
                .andExpect(status().isBadRequest());
        verify(configCenter, never()).registerFragment(any());
        verify(adminAuditSink, never()).emit(any());
    }

    /** 占位引用管理器校验入口，保证片段内容与请求体走同一校验（防止分叉）。 */
    @Test
    void requestBodyAndFragmentShareValidation() {
        Map<String, Object> content = ResilienceThresholdsManager.toContent(
                new ResilienceThresholds(15, 55, 150, 2, 35));
        assertThat(ResilienceThresholdsManager.validate(content))
                .isEqualTo(new ResilienceThresholds(15, 55, 150, 2, 35));
    }
}
