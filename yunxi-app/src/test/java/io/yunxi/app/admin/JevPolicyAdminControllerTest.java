package io.yunxi.app.admin;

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
import io.yunxi.runtime.jev.JevPolicy;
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
 * JEV 策略管理端契约：GET 返回片段内容（缺失回默认）与解析后的生效值；PUT 经 {@link JevPolicy#from}
 * 校验（阈值不一致 / hazard 格式非法 400），合法内容落既有 `jev_policy` 片段（消费方逐调用热读）+ 审计。
 */
class JevPolicyAdminControllerTest {

    private ConfigCenter configCenter;
    private AdminAuditSink adminAuditSink;
    private MockMvc mockMvc;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        configCenter = mock(ConfigCenter.class);
        adminAuditSink = mock(AdminAuditSink.class);
        ObjectProvider<AdminAuditSink> auditProvider = mock(ObjectProvider.class);
        when(auditProvider.getIfAvailable()).thenReturn(adminAuditSink);
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new JevPolicyAdminController(configCenter, auditProvider))
                .setMessageConverters(new MappingJackson2HttpMessageConverter())
                .build();
    }

    @Test
    void get_withoutFragment_reportsDefaultPolicy() throws Exception {
        when(configCenter.getFragment("jev_policy"))
                .thenThrow(new IllegalArgumentException("unknown fragment"));

        mockMvc.perform(get("/v1/admin/jev-policy"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.configured").doesNotExist())
                .andExpect(jsonPath("$.source").value("default"))
                .andExpect(jsonPath("$.effective.enabled").value(true))
                .andExpect(jsonPath("$.effective.reviewThreshold").value(0.35))
                .andExpect(jsonPath("$.effective.actionThreshold").value(0.7));
    }

    @Test
    void get_withFragment_returnsConfiguredContent() throws Exception {
        when(configCenter.getFragment("jev_policy")).thenReturn(new ConfigFragment(
                "jev_policy", "jev_policy",
                Map.of("enabled", false, "review-threshold", 0.2, "action-threshold", 0.6)));

        mockMvc.perform(get("/v1/admin/jev-policy"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.configured.enabled").value(false))
                .andExpect(jsonPath("$.source").value("fragment"))
                .andExpect(jsonPath("$.effective.enabled").value(false))
                .andExpect(jsonPath("$.effective.reviewThreshold").value(0.2));
    }

    @Test
    void put_validContent_persistsFragmentAndAudits() throws Exception {
        mockMvc.perform(put("/v1/admin/jev-policy")
                        .contentType("application/json")
                        .content("""
                                {"enabled": true, "check-input": true, "block-enabled": false,
                                 "review-threshold": 0.3, "action-threshold": 0.8,
                                 "severity-block-threshold": 2.5}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true));

        ArgumentCaptor<ConfigFragment> captor = ArgumentCaptor.forClass(ConfigFragment.class);
        verify(configCenter).registerFragment(captor.capture());
        ConfigFragment fragment = captor.getValue();
        assertThat(fragment.id()).isEqualTo("jev_policy");
        assertThat(JevPolicy.from(fragment.content()).reviewThreshold()).isEqualTo(0.3);
        verify(adminAuditSink).emit(any());
    }

    @Test
    void put_partialBody_fillsDefaultsForMissingKeys() throws Exception {
        mockMvc.perform(put("/v1/admin/jev-policy")
                        .contentType("application/json")
                        .content("""
                                {"block-enabled": true}
                                """))
                .andExpect(status().isOk());

        ArgumentCaptor<ConfigFragment> captor = ArgumentCaptor.forClass(ConfigFragment.class);
        verify(configCenter).registerFragment(captor.capture());
        JevPolicy parsed = JevPolicy.from(captor.getValue().content());
        assertThat(parsed.blockEnabled()).isTrue();
        assertThat(parsed.enabled()).isTrue();
    }

    @Test
    void put_invalidThresholds_rejectedWithoutPersisting() throws Exception {
        mockMvc.perform(put("/v1/admin/jev-policy")
                        .contentType("application/json")
                        .content("""
                                {"review-threshold": 0.8, "action-threshold": 0.6}
                                """))
                .andExpect(status().isBadRequest());
        mockMvc.perform(put("/v1/admin/jev-policy")
                        .contentType("application/json")
                        .content("""
                                {"severity-block-threshold": 9}
                                """))
                .andExpect(status().isBadRequest());
        verify(configCenter, never()).registerFragment(any());
        verify(adminAuditSink, never()).emit(any());
    }

    @Test
    void put_invalidHazard_rejected() throws Exception {
        mockMvc.perform(put("/v1/admin/jev-policy")
                        .contentType("application/json")
                        .content("""
                                {"hazards": [{"id": "severity", "question": "q", "action": "BLOCK"}]}
                                """))
                .andExpect(status().isBadRequest());
        verify(configCenter, never()).registerFragment(any());
    }
}
