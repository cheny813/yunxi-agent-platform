package io.yunxi.app.config;

import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.ModelBinding;
import io.yunxi.definition.ModelCatalogEntry;
import io.yunxi.fabric.CrossInstanceEventBus;
import io.yunxi.fabric.CrossInstanceEventType;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 模型目录运行时快照：构造期从 ConfigCenter 装载一次目录与绑定，之后读路径全部命中内存，
 * 不触达 ConfigCenter 读接口（后者每次读会走新鲜度栅栏，不得进入逐调用热路径）。
 *
 * <p>更新驱动是既有 ConfigCenter 失效广播（{@code TENANT_CONFIG_CHANGED}）：收到广播后从
 * ConfigCenter 重载并整体替换快照（原子可见）；重载失败打 WARN 并沿用上个快照继续服务，
 * 不抛出到调用链。广播总线为 null（裸上下文装配）时不订阅，快照保持构造期内容。</p>
 */
public class ModelCatalogSnapshot {

    /** 日志器，记录快照装载与重载失败（WARN 沿用旧快照）。 */
    private static final Logger log = LoggerFactory.getLogger(ModelCatalogSnapshot.class);

    /** 配置中心：快照装载与重载的唯一读取来源（仅构造期与失效广播时触达）。 */
    private final ConfigCenter configCenter;
    private final List<reactor.core.Disposable> invalidationHandles = new ArrayList<>();
    /** 重载成功后的监听器（快照消费方据此联动，如框架翻译层重注册）；整体替换后同步回调。 */
    private final List<Runnable> reloadListeners = new ArrayList<>();

    /** 目录镜像：逻辑名 → 条目（整体替换，原子可见）。 */
    private volatile Map<String, ModelCatalogEntry> catalog = Map.of();
    /** 绑定镜像：租户 → 绑定（整体替换，原子可见）。 */
    private volatile Map<String, ModelBinding> bindings = Map.of();

    /**
     * 构造快照并立即装载；总线非 null 时订阅租户配置失效广播。
     *
     * @param eventBus 失效广播总线；null 表示无广播环境（快照静态）
     */
    public ModelCatalogSnapshot(ConfigCenter configCenter, CrossInstanceEventBus eventBus) {
        this.configCenter = configCenter;
        reload();
        if (eventBus != null) {
            invalidationHandles.add(eventBus.subscribe(
                    CrossInstanceEventType.TENANT_CONFIG_CHANGED, e -> reload()));
            log.info("[模型目录快照] 已订阅租户配置失效广播，变更即重载");
        }
    }

    /** 注册重载成功监听器；每次快照装载（含构造期初始装载之后的注册不补回调）成功后同步回调。 */
    public void addReloadListener(Runnable listener) {
        reloadListeners.add(listener);
    }

    /** 按逻辑名读取目录条目；不存在时返回 empty。纯内存读，零 ConfigCenter 触达。 */
    public Optional<ModelCatalogEntry> catalogEntry(String logicalName) {
        return Optional.ofNullable(catalog.get(logicalName));
    }

    /** 全部目录条目（不可变快照）。 */
    public List<ModelCatalogEntry> catalogEntries() {
        return List.copyOf(catalog.values());
    }

    /** 按租户读取模型绑定；未绑定时返回 empty（调用方回落平台静态路由）。 */
    public Optional<ModelBinding> binding(String tenantId) {
        return Optional.ofNullable(bindings.get(tenantId));
    }

    /** 全部租户绑定（不可变快照）。 */
    public List<ModelBinding> bindings() {
        return List.copyOf(bindings.values());
    }

    /** 释放失效广播订阅。 */
    public void close() {
        invalidationHandles.forEach(reactor.core.Disposable::dispose);
        invalidationHandles.clear();
    }

    /**
     * 从 ConfigCenter 重载并整体替换快照；失败打 WARN 沿用旧快照继续服务，不向上抛出。
     */
    private void reload() {
        try {
            Map<String, ModelCatalogEntry> freshCatalog = index(
                    configCenter.listModelCatalogEntries(), ModelCatalogEntry::itemId);
            Map<String, ModelBinding> freshBindings = index(
                    configCenter.listModelBindings(), ModelBinding::itemId);
            catalog = freshCatalog;
            bindings = freshBindings;
            log.info("[模型目录快照] 已装载：目录 {} 条 / 绑定 {} 条", freshCatalog.size(), freshBindings.size());
            for (Runnable listener : reloadListeners) {
                listener.run();
            }
        } catch (RuntimeException e) {
            log.warn("[模型目录快照] 重载失败，沿用上个快照继续服务: {}", e.getMessage());
        }
    }

    /** 按条目键建索引（键冲突最新胜出）。 */
    private static <T> Map<String, T> index(List<T> items, Function<T, String> key) {
        Map<String, T> map = new java.util.LinkedHashMap<>();
        for (T item : items) {
            map.put(key.apply(item), item);
        }
        return Map.copyOf(map);
    }
}
