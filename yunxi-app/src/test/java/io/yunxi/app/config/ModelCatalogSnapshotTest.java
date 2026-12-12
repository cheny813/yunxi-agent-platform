package io.yunxi.app.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.ModelBinding;
import io.yunxi.definition.ModelCatalogEntry;
import io.yunxi.fabric.CrossInstanceEvent;
import io.yunxi.fabric.CrossInstanceEventBus;
import io.yunxi.fabric.CrossInstanceEventType;
import io.yunxi.fabric.InProcessMessageBus;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * 模型目录运行时快照契约：构造期从 ConfigCenter 装载一次，之后读路径零触达 ConfigCenter；
 * 失效广播（TENANT_CONFIG_CHANGED）驱动重载；重载失败 WARN 沿用上个快照继续服务。
 */
class ModelCatalogSnapshotTest {

    private static final ModelCatalogEntry FLASH = new ModelCatalogEntry(
            "flash", "openai-compatible", "qwen3.8-flash",
            "https://example.com/v1", null, "sk-test-12345678", null, "llm", "cheap", 32768);

    private static final ModelBinding TENANT_A_BINDING =
            new ModelBinding("tenant-a", "flash");

    @Test
    void snapshotMirrorsConfigCenterOnConstruction() {
        ConfigCenter center = mock(ConfigCenter.class);
        when(center.listModelCatalogEntries()).thenReturn(List.of(FLASH));
        when(center.listModelBindings()).thenReturn(List.of(TENANT_A_BINDING));

        ModelCatalogSnapshot snapshot = new ModelCatalogSnapshot(center, null);

        assertEquals(Optional.of(FLASH), snapshot.catalogEntry("flash"));
        assertEquals(List.of(FLASH), snapshot.catalogEntries());
        assertEquals(Optional.of(TENANT_A_BINDING), snapshot.binding("tenant-a"));
        assertTrue(snapshot.binding("tenant-b").isEmpty());
        assertTrue(snapshot.catalogEntry("missing").isEmpty());
    }

    @Test
    void invalidationBroadcastTriggersReload() {
        ConfigCenter center = mock(ConfigCenter.class);
        when(center.listModelCatalogEntries()).thenReturn(List.of(FLASH));
        when(center.listModelBindings()).thenReturn(List.of());
        CrossInstanceEventBus bus = new CrossInstanceEventBus(new InProcessMessageBus());
        ModelCatalogSnapshot snapshot = new ModelCatalogSnapshot(center, bus);
        assertTrue(snapshot.binding("tenant-a").isEmpty(), "构造期尚无绑定");

        ModelCatalogEntry newEntry = new ModelCatalogEntry(
                "premium", "openai-compatible", "qwen-max",
                "https://example.com/v1", null, "sk-premium-key-1234", null,
                "llm", "premium", 131072);
        when(center.listModelCatalogEntries()).thenReturn(List.of(FLASH, newEntry));
        when(center.listModelBindings()).thenReturn(List.of(TENANT_A_BINDING));
        bus.publish(CrossInstanceEvent.of(
                CrossInstanceEventType.TENANT_CONFIG_CHANGED, Map.of(), "test"));

        assertEquals(Optional.of(newEntry), snapshot.catalogEntry("premium"));
        assertEquals(Optional.of(TENANT_A_BINDING), snapshot.binding("tenant-a"));
    }

    @Test
    void reloadFailureKeepsPreviousSnapshot() {
        ConfigCenter center = mock(ConfigCenter.class);
        when(center.listModelCatalogEntries()).thenReturn(List.of(FLASH));
        when(center.listModelBindings()).thenReturn(List.of());
        CrossInstanceEventBus bus = new CrossInstanceEventBus(new InProcessMessageBus());
        ModelCatalogSnapshot snapshot = new ModelCatalogSnapshot(center, bus);

        // 广播到达时 ConfigCenter 读失败：快照不得抛出，也不得清空，沿用旧内容继续服务。
        when(center.listModelCatalogEntries()).thenThrow(new RuntimeException("db down"));
        assertDoesNotThrow(() -> bus.publish(CrossInstanceEvent.of(
                CrossInstanceEventType.TENANT_CONFIG_CHANGED, Map.of(), "test")));

        assertEquals(Optional.of(FLASH), snapshot.catalogEntry("flash"),
                "重载失败必须沿用上个快照继续服务");
        assertTrue(snapshot.catalogEntries().size() == 1);
    }

    @Test
    void readsDoNotTouchConfigCenter() {
        ConfigCenter center = mock(ConfigCenter.class);
        when(center.listModelCatalogEntries()).thenReturn(List.of(FLASH));
        when(center.listModelBindings()).thenReturn(List.of());

        ModelCatalogSnapshot snapshot = new ModelCatalogSnapshot(center, null);
        for (int i = 0; i < 100; i++) {
            snapshot.catalogEntry("flash");
            snapshot.catalogEntries();
            snapshot.binding("tenant-a");
            snapshot.bindings();
        }

        // 运行时热路径禁止逐调用读 ConfigCenter：装载仅发生在构造期。
        verify(center, times(1)).listModelCatalogEntries();
        verify(center, times(1)).listModelBindings();
        verify(center, times(0)).registerModelCatalogEntry(any());
    }
}
