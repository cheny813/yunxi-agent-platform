package io.yunxi.app.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.agentscope.core.model.Model;
import io.agentscope.core.model.ModelRegistry;
import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.ModelCatalogEntry;
import io.yunxi.fabric.CrossInstanceEvent;
import io.yunxi.fabric.CrossInstanceEventBus;
import io.yunxi.fabric.CrossInstanceEventType;
import io.yunxi.fabric.InProcessMessageBus;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * 模型目录 → 框架 ModelRegistry 翻译层契约：自定义条目（apiKey/baseUrl 非空）经
 * registerCreationContext 以组合身份 {@code yunxi-model:<逻辑名>@openai:<模型名>} 注册，
 * 配置变更重注册即换代热生效；env-based 条目保持 {@code provider:modelName} 直传（零变化）；
 * 条目摘除后组合身份不可解析。
 */
class ModelCatalogRegistryBridgeTest {

    private static final String CONTEXT_PREFIX = ModelCatalogRegistryBridge.CONTEXT_ID_PREFIX;

    private CrossInstanceEventBus bus;
    private ModelCatalogSnapshot snapshot;
    private ModelCatalogRegistryBridge bridge;

    @AfterEach
    void tearDown() {
        if (bridge != null) {
            bridge.close();
        }
        if (snapshot != null) {
            snapshot.close();
        }
        if (bus != null) {
            bus.close();
        }
        // 测试专用命名空间 contextId，摘除即可，不调用 ModelRegistry.reset() 以免影响同 JVM 其它测试。
        ModelRegistry.unregisterCreationContext(CONTEXT_PREFIX + "flash");
    }

    @Test
    void customEntryRegistered_compositeIdentityResolvable() {
        ModelCatalogEntry flash = customEntry("flash", "qwen3.8-flash", "sk-t4-12345678",
                "https://example.com/v1");
        setUpSnapshot(flash);

        Model model = ModelRegistry.resolve(CONTEXT_PREFIX + "flash@openai:qwen3.8-flash");
        assertNotNull(model);
        assertTrue(ModelRegistry.hasCreationContext(CONTEXT_PREFIX + "flash"));
    }

    @Test
    void envBasedEntry_staysPassthroughId() {
        ModelCatalogEntry envEntry = new ModelCatalogEntry(
                "flash", "openai", "qwen3.8-flash", null, null, null,
                "DASHSCOPE_API_KEY", "llm", "cheap", 32768);
        setUpSnapshot(envEntry);

        assertEquals("openai:qwen3.8-flash",
                ModelCatalogRegistryBridge.frameworkModelId(envEntry),
                "env-based 条目保持 provider:model 直传（现状零变化）");
        assertFalse(ModelRegistry.hasCreationContext(CONTEXT_PREFIX + "flash"),
                "env-based 条目不注册创建上下文");
    }

    @Test
    void configChange_reRegistersAndRotatesInstance() {
        ModelCatalogEntry flash = customEntry("flash", "qwen3.8-flash", "sk-t4-12345678",
                "https://example.com/v1");
        setUpSnapshot(flash);
        Model first = ModelRegistry.resolve(CONTEXT_PREFIX + "flash@openai:qwen3.8-flash");

        ModelCatalogEntry rotated = customEntry("flash", "qwen3.8-flash", "sk-t4-rotated-9999",
                "https://example.com/v1");
        when(configCenter.listModelCatalogEntries()).thenReturn(List.of(rotated));
        bus.publish(CrossInstanceEvent.of(
                CrossInstanceEventType.TENANT_CONFIG_CHANGED, Map.of(), "test"));

        Model second = ModelRegistry.resolve(CONTEXT_PREFIX + "flash@openai:qwen3.8-flash");
        assertNotSame(first, second, "配置变更重注册必须换代：同身份解析出新实例（热生效）");
    }

    @Test
    void removedEntry_becomesUnresolvable() {
        ModelCatalogEntry flash = customEntry("flash", "qwen3.8-flash", "sk-t4-12345678",
                "https://example.com/v1");
        setUpSnapshot(flash);

        when(configCenter.listModelCatalogEntries()).thenReturn(List.of());
        bus.publish(CrossInstanceEvent.of(
                CrossInstanceEventType.TENANT_CONFIG_CHANGED, Map.of(), "test"));

        assertThrows(IllegalArgumentException.class,
                () -> ModelRegistry.resolve(CONTEXT_PREFIX + "flash@openai:qwen3.8-flash"),
                "条目摘除后组合身份必须不可解析");
        assertFalse(ModelRegistry.hasCreationContext(CONTEXT_PREFIX + "flash"));
    }

    // ---------------------------------------------------------------- 夹具

    private ConfigCenter configCenter;

    private void setUpSnapshot(ModelCatalogEntry... entries) {
        configCenter = mock(ConfigCenter.class);
        when(configCenter.listModelCatalogEntries()).thenReturn(List.of(entries));
        when(configCenter.listModelBindings()).thenReturn(List.of());
        bus = new CrossInstanceEventBus(new InProcessMessageBus());
        snapshot = new ModelCatalogSnapshot(configCenter, bus);
        bridge = new ModelCatalogRegistryBridge(snapshot);
    }

    private static ModelCatalogEntry customEntry(String logicalName, String modelName,
            String apiKey, String baseUrl) {
        return new ModelCatalogEntry(logicalName, "openai-compatible", modelName,
                baseUrl, null, apiKey, null, "llm", "cheap", 32768);
    }
}
