package io.yunxi.app.config;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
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
import io.yunxi.definition.ModelCatalogEntry;
import io.yunxi.fabric.CrossInstanceEventBus;
import io.yunxi.fabric.InProcessMessageBus;
import io.yunxi.observability.AdminAuditSink;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 模型路由 defaults 管理端契约：GET 返回生效 defaults / 片段配置 / 来源 / auto 段只读展示 / 目录清单；
 * PUT 校验（分类合法 + 目录存在 + type 一致）后落片段 + 本实例重载 + 审计；非法参数 400 不落库。
 */
class ModelRoutingAdminControllerTest {

    private ConfigCenter configCenter;
    private AdminAuditSink adminAuditSink;
    private final Map<String, ConfigFragment> fragments = new HashMap<>();

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        configCenter = mock(ConfigCenter.class);
        adminAuditSink = mock(AdminAuditSink.class);
        // ConfigCenter 片段语义存根：缺失抛异常，注册后可读。
        when(configCenter.getFragment(anyString())).thenAnswer(inv -> {
            ConfigFragment fragment = fragments.get(inv.getArgument(0, String.class));
            if (fragment == null) {
                throw new NoSuchElementException("fragment missing");
            }
            return fragment;
        });
        doAnswer(inv -> {
            ConfigFragment fragment = inv.getArgument(0);
            fragments.put(fragment.id(), fragment);
            return null;
        }).when(configCenter).registerFragment(any());
        when(configCenter.listModelCatalogEntries()).thenReturn(List.of(
                new ModelCatalogEntry("qwen-max", "openai-compatible", "qwen-max",
                        null, null, null, null, "llm", "premium", 32000),
                new ModelCatalogEntry("local-decision", "ollama", "tev1:0.8b",
                        null, null, null, null, "decision", "cheap", 0),
                new ModelCatalogEntry("local-embedding", "ollama", "bge-m3",
                        null, null, null, null, "embedding", "cheap", 0)));
    }

    @SuppressWarnings("unchecked")
    private ObjectProvider<AdminAuditSink> auditProvider() {
        ObjectProvider<AdminAuditSink> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(adminAuditSink);
        return provider;
    }

    private ModelRoutingSnapshot snapshot() {
        return new ModelRoutingSnapshot(configCenter,
                new CrossInstanceEventBus(new InProcessMessageBus()),
                () -> Map.of("llm", "qwen-max", "decision", "local-decision", "embedding", "local-embedding"));
    }

    private MockMvc mockMvc(ModelRoutingSnapshot snapshot) {
        return MockMvcBuilders.standaloneSetup(
                        new ModelRoutingAdminController(snapshot, configCenter,
                                true, "systemone", "ollama:tev1:0.8b", auditProvider()))
                .setMessageConverters(new MappingJackson2HttpMessageConverter())
                .build();
    }

    @Test
    void get_withoutFragment_reportsFallbackSourceWithAutoAndCatalog() throws Exception {
        mockMvc(snapshot()).perform(get("/v1/admin/model-routing"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.defaults.llm").value("qwen-max"))
                .andExpect(jsonPath("$.source").value("fallback"))
                .andExpect(jsonPath("$.configured").doesNotExist())
                .andExpect(jsonPath("$.auto.enabled").value(true))
                .andExpect(jsonPath("$.auto.impl").value("systemone"))
                .andExpect(jsonPath("$.auto.modelId").value("ollama:tev1:0.8b"))
                .andExpect(jsonPath("$.auto.readOnly").value(true))
                .andExpect(jsonPath("$.catalog[0].logicalName").value("qwen-max"))
                .andExpect(jsonPath("$.catalog[0].type").value("llm"));
    }

    @Test
    void get_withFragment_reportsConfiguredAndFragmentSource() throws Exception {
        fragments.put(ModelRoutingSnapshot.FRAGMENT_ID, new ConfigFragment(
                ModelRoutingSnapshot.FRAGMENT_ID, ModelRoutingSnapshot.FRAGMENT_KIND,
                Map.of("defaults", Map.of("llm", "qwen-max"))));
        mockMvc(snapshot()).perform(get("/v1/admin/model-routing"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.configured.llm").value("qwen-max"))
                .andExpect(jsonPath("$.source").value("fragment"));
    }

    @Test
    void put_validDefaults_persistsFragmentReloadsSnapshotAndAudits() throws Exception {
        mockMvc(snapshot()).perform(put("/v1/admin/model-routing")
                        .contentType("application/json")
                        .content("""
                                {"defaults": {"llm": "qwen-max", "decision": "local-decision"}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.defaults.llm").value("qwen-max"))
                .andExpect(jsonPath("$.defaults.decision").value("local-decision"))
                .andExpect(jsonPath("$.defaults.embedding").value("local-embedding"));

        ArgumentCaptor<ConfigFragment> captor = ArgumentCaptor.forClass(ConfigFragment.class);
        verify(configCenter).registerFragment(captor.capture());
        ConfigFragment fragment = captor.getValue();
        org.assertj.core.api.Assertions.assertThat(fragment.id()).isEqualTo(ModelRoutingSnapshot.FRAGMENT_ID);
        org.assertj.core.api.Assertions.assertThat(fragment.kind()).isEqualTo(ModelRoutingSnapshot.FRAGMENT_KIND);
        org.assertj.core.api.Assertions.assertThat(fragment.content())
                .containsEntry("defaults", Map.of("llm", "qwen-max", "decision", "local-decision"));
        verify(adminAuditSink).emit(any());
    }

    @Test
    void put_unknownCategory_rejectedWithoutPersisting() throws Exception {
        mockMvc(snapshot()).perform(put("/v1/admin/model-routing")
                        .contentType("application/json")
                        .content("""
                                {"defaults": {"video": "qwen-max"}}
                                """))
                .andExpect(status().isBadRequest());
        verify(configCenter, never()).registerFragment(any());
        verify(adminAuditSink, never()).emit(any());
    }

    @Test
    void put_unknownLogicalName_rejectedWithoutPersisting() throws Exception {
        mockMvc(snapshot()).perform(put("/v1/admin/model-routing")
                        .contentType("application/json")
                        .content("""
                                {"defaults": {"llm": "ghost-model"}}
                                """))
                .andExpect(status().isBadRequest());
        verify(configCenter, never()).registerFragment(any());
        verify(adminAuditSink, never()).emit(any());
    }

    @Test
    void put_typeMismatch_rejectedWithoutPersisting() throws Exception {
        mockMvc(snapshot()).perform(put("/v1/admin/model-routing")
                        .contentType("application/json")
                        .content("""
                                {"defaults": {"llm": "local-embedding"}}
                                """))
                .andExpect(status().isBadRequest());
        verify(configCenter, never()).registerFragment(any());
        verify(adminAuditSink, never()).emit(any());
    }

    @Test
    void put_emptyDefaults_rejectedWithoutPersisting() throws Exception {
        mockMvc(snapshot()).perform(put("/v1/admin/model-routing")
                        .contentType("application/json")
                        .content("""
                                {"defaults": {}}
                                """))
                .andExpect(status().isBadRequest());
        mockMvc(snapshot()).perform(put("/v1/admin/model-routing")
                        .contentType("application/json")
                        .content("{}"))
                .andExpect(status().isBadRequest());
        verify(configCenter, never()).registerFragment(any());
        verify(adminAuditSink, never()).emit(any());
    }
}
