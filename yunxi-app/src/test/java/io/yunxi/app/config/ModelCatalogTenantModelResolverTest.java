package io.yunxi.app.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.ModelBinding;
import io.yunxi.definition.ModelCatalogEntry;
import io.yunxi.runtime.tenant.TenantContext;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * 租户绑定 → 框架模型 id 解析器契约：当前调用租户有绑定时返回绑定目录条目的框架模型 id
 * （自定义条目走组合身份，env-based 直传）；无租户 / 未绑定 / 条目缺失回落 empty（零行为变化）。
 */
class ModelCatalogTenantModelResolverTest {

    @AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    @Test
    void boundTenant_resolvesFrameworkModelId() {
        ModelCatalogEntry custom = new ModelCatalogEntry("flash", "openai-compatible",
                "qwen3.8-flash", "https://example.com/v1", null, "sk-t6-key-1234", null,
                "llm", "cheap", 32768);
        ModelCatalogSnapshot snapshot = snapshotOf(custom,
                new ModelBinding("tenant-a", "flash"));
        ModelCatalogTenantModelResolver resolver =
                new ModelCatalogTenantModelResolver(snapshot);

        TenantContext.set("tenant-a", io.yunxi.definition.TenantStatus.ACTIVE);
        assertEquals("yunxi-model:flash@openai:qwen3.8-flash", resolver.resolveBoundModelId().orElseThrow(),
                "自定义条目绑定解析为组合身份框架模型 id");
        snapshot.close();
    }

    @Test
    void noTenantOrUnbound_returnsEmpty() {
        ModelCatalogSnapshot snapshot = snapshotOf(
                new ModelCatalogEntry("flash", "openai-compatible", "qwen3.8-flash",
                        "https://example.com/v1", null, "sk-t6-key-1234", null,
                        "llm", "cheap", 32768),
                new ModelBinding("tenant-a", "flash"));
        ModelCatalogTenantModelResolver resolver =
                new ModelCatalogTenantModelResolver(snapshot);

        assertTrue(resolver.resolveBoundModelId().isEmpty(), "无租户上下文回落 empty");
        TenantContext.set("tenant-b", io.yunxi.definition.TenantStatus.ACTIVE);
        assertTrue(resolver.resolveBoundModelId().isEmpty(), "未绑定租户回落 empty");
        snapshot.close();
    }

    @Test
    void envBasedEntry_bindsToPassthroughId() {
        ModelCatalogSnapshot snapshot = snapshotOf(
                new ModelCatalogEntry("flash", "openai", "qwen3.8-flash", null, null, null,
                        "DASHSCOPE_API_KEY", "llm", "cheap", 32768),
                new ModelBinding("tenant-a", "flash"));
        ModelCatalogTenantModelResolver resolver =
                new ModelCatalogTenantModelResolver(snapshot);

        TenantContext.set("tenant-a", io.yunxi.definition.TenantStatus.ACTIVE);
        assertEquals("openai:qwen3.8-flash", resolver.resolveBoundModelId().orElseThrow(),
                "env-based 条目绑定直传 provider:model（现状语义一致）");
        snapshot.close();
    }

    private static ModelCatalogSnapshot snapshotOf(ModelCatalogEntry entry, ModelBinding binding) {
        ConfigCenter center = org.mockito.Mockito.mock(ConfigCenter.class);
        org.mockito.Mockito.when(center.listModelCatalogEntries()).thenReturn(List.of(entry));
        org.mockito.Mockito.when(center.listModelBindings()).thenReturn(List.of(binding));
        return new ModelCatalogSnapshot(center, null);
    }
}
