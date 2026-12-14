package io.yunxi.app.database;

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
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 数据库管理端契约：stats 只读汇聚；池参数写入走 ConfigCenter 片段单一真相源（未知池名 / 非法参数 400，
 * 坏配置不落库）+ 本实例即时热应用（其它实例由广播驱动）+ 管理审计。
 */
class DatabaseAdminControllerTest {

    private DatabasePoolManager manager;
    private ConfigCenter configCenter;
    private AdminAuditSink adminAuditSink;
    private MockMvc mockMvc;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        manager = mock(DatabasePoolManager.class);
        configCenter = mock(ConfigCenter.class);
        adminAuditSink = mock(AdminAuditSink.class);
        ObjectProvider<AdminAuditSink> auditProvider = mock(ObjectProvider.class);
        when(auditProvider.getIfAvailable()).thenReturn(adminAuditSink);
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new DatabaseAdminController(manager, configCenter, auditProvider))
                .setMessageConverters(new MappingJackson2HttpMessageConverter())
                .build();
    }

    @Test
    void getStats_returnsManagerPayload() throws Exception {
        when(manager.stats()).thenReturn(Map.of(
                "pools", List.of(Map.of("poolName", "yunxi-config-center-pool")),
                "database", Map.of("maxConnections", 100)));

        mockMvc.perform(get("/v1/admin/database/stats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pools[0].poolName").value("yunxi-config-center-pool"))
                .andExpect(jsonPath("$.database.maxConnections").value(100));
    }

    @Test
    void getPools_returnsManagerPayload() throws Exception {
        when(manager.poolConfig()).thenReturn(Map.of(
                "pools", List.of(Map.of(
                        "poolName", "yunxi-config-center-pool",
                        "effectiveMaximumPoolSize", 4))));

        mockMvc.perform(get("/v1/admin/database/pools"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pools[0].effectiveMaximumPoolSize").value(4));
    }

    @Test
    void putPoolConfig_persistsFragmentAppliesLocallyAndAudits() throws Exception {
        when(manager.managedPoolNames()).thenReturn(List.of("yunxi-config-center-pool"));
        when(configCenter.getFragment(PoolTuning.FRAGMENT_ID))
                .thenThrow(new IllegalArgumentException("unknown fragment"));
        when(manager.stats()).thenReturn(Map.of());

        mockMvc.perform(put("/v1/admin/database/pools/yunxi-config-center-pool")
                        .contentType("application/json")
                        .content("""
                                {"maximumPoolSize": 6, "minimumIdle": 2}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.poolName").value("yunxi-config-center-pool"))
                .andExpect(jsonPath("$.maximumPoolSize").value(6))
                .andExpect(jsonPath("$.minimumIdle").value(2));

        ArgumentCaptor<ConfigFragment> captor = ArgumentCaptor.forClass(ConfigFragment.class);
        verify(configCenter).registerFragment(captor.capture());
        ConfigFragment fragment = captor.getValue();
        assertThat(fragment.id()).isEqualTo(PoolTuning.FRAGMENT_ID);
        assertThat(fragment.kind()).isEqualTo(PoolTuning.FRAGMENT_KIND);
        Map<String, PoolTuning> parsed = PoolTuning.fromFragment(fragment);
        assertThat(parsed.get("yunxi-config-center-pool"))
                .isEqualTo(new PoolTuning("yunxi-config-center-pool", 6, 2));

        verify(manager).applyTuning(Map.of(
                "yunxi-config-center-pool", new PoolTuning("yunxi-config-center-pool", 6, 2)));
        verify(adminAuditSink).emit(any());
    }

    @Test
    void putPoolConfig_mergesWithExistingEntries() throws Exception {
        when(manager.managedPoolNames()).thenReturn(
                List.of("yunxi-config-center-pool", "yunxi-skill-store"));
        when(configCenter.getFragment(PoolTuning.FRAGMENT_ID)).thenReturn(new ConfigFragment(
                PoolTuning.FRAGMENT_ID, PoolTuning.FRAGMENT_KIND,
                PoolTuning.toContent(List.of(new PoolTuning("yunxi-skill-store", 20, 4)))));

        mockMvc.perform(put("/v1/admin/database/pools/yunxi-config-center-pool")
                        .contentType("application/json")
                        .content("""
                                {"maximumPoolSize": 8, "minimumIdle": 2}
                                """))
                .andExpect(status().isOk());

        ArgumentCaptor<ConfigFragment> captor = ArgumentCaptor.forClass(ConfigFragment.class);
        verify(configCenter).registerFragment(captor.capture());
        Map<String, PoolTuning> parsed = PoolTuning.fromFragment(captor.getValue());
        assertThat(parsed).containsKeys("yunxi-skill-store", "yunxi-config-center-pool");
        assertThat(parsed.get("yunxi-skill-store"))
                .isEqualTo(new PoolTuning("yunxi-skill-store", 20, 4));
        assertThat(parsed.get("yunxi-config-center-pool"))
                .isEqualTo(new PoolTuning("yunxi-config-center-pool", 8, 2));
    }

    @Test
    void putPoolConfig_unknownPool_rejected() throws Exception {
        when(manager.managedPoolNames()).thenReturn(List.of("yunxi-config-center-pool"));

        mockMvc.perform(put("/v1/admin/database/pools/ghost-pool")
                        .contentType("application/json")
                        .content("""
                                {"maximumPoolSize": 6, "minimumIdle": 2}
                                """))
                .andExpect(status().isBadRequest());
        verify(configCenter, never()).registerFragment(any());
        verify(adminAuditSink, never()).emit(any());
    }

    @Test
    void putPoolConfig_invalidBody_rejected() throws Exception {
        when(manager.managedPoolNames()).thenReturn(List.of("yunxi-config-center-pool"));

        mockMvc.perform(put("/v1/admin/database/pools/yunxi-config-center-pool")
                        .contentType("application/json")
                        .content("""
                                {"maximumPoolSize": 0, "minimumIdle": 1}
                                """))
                .andExpect(status().isBadRequest());
        mockMvc.perform(put("/v1/admin/database/pools/yunxi-config-center-pool")
                        .contentType("application/json")
                        .content("""
                                {"maximumPoolSize": 4, "minimumIdle": 9}
                                """))
                .andExpect(status().isBadRequest());
        mockMvc.perform(put("/v1/admin/database/pools/yunxi-config-center-pool")
                        .contentType("application/json")
                        .content("""
                                {"minimumIdle": 2}
                                """))
                .andExpect(status().isBadRequest());
        verify(configCenter, never()).registerFragment(any());
        verify(adminAuditSink, never()).emit(any());
    }
}
