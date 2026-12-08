package io.yunxi.runtime.tenant;

import io.agentscope.harness.agent.filesystem.remote.store.BaseStore;
import io.agentscope.harness.agent.filesystem.remote.store.StoreItem;
import io.yunxi.definition.TenantStorageMeter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 装饰 {@link BaseStore}：在 namespace 列表前置 {@code tenant:{tid}}，实现键空间隔离。
 *
 * <p>框架 {@code BaseStore} 以 {@code (List<String> namespace, key)} 为键，namespace 即分层路径，
 * 故租户隔离 = 在 namespace 列表头部插入 tenant 段。{@code enabled=false} 时 pass-through。
 *
 * <p>写 / 删路径透传 {@link TenantStorageMeter} 做近似存储计量（租户轴唯一键空间边界即计量挂钩点，单一真相源）。
 * meter 为 null（未接线）时静默跳过，fail-open。
 */
final class TenantAwareBaseStore implements BaseStore {

    /** 被装饰的底层共享存储。 */
    private final BaseStore delegate;
    /** 租户配置，决定是否启用隔离与默认租户。 */
    private final TenantConfig config;
    /** 存储计量钩子，可为 null（未接线时跳过计量）。 */
    private final TenantStorageMeter meter;

    /** 基于底层存储、租户配置与计量钩子构造装饰器。 */
    TenantAwareBaseStore(BaseStore delegate, TenantConfig config, TenantStorageMeter meter) {
        this.delegate = delegate;
        this.config = config;
        this.meter = meter;
    }

    /** 在 namespace 列表头部插入租户段；未启用隔离时原样返回。 */
    private List<String> scope(List<String> namespace) {
        String tid = currentTenant();
        if (tid == null) {
            return namespace;
        }
        List<String> scoped = new ArrayList<>(namespace.size() + 1);
        scoped.add(tid);
        scoped.addAll(namespace);
        return scoped;
    }

    /** 返回当前租户：未启用隔离时返回 null，否则取上下文租户、缺失时回退默认租户。 */
    private String currentTenant() {
        if (!config.enabled()) {
            return null;
        }
        String t = TenantContext.current();
        return t != null ? t : config.defaultTenant();
    }

    /** 计量一次写操作；meter 未接线或当前租户为空时静默跳过。 */
    private void recordWrite() {
        if (meter != null) {
            String t = currentTenant();
            if (t != null) {
                meter.recordWrite(t);
            }
        }
    }

    /** 计量一次删操作；meter 未接线或当前租户为空时静默跳过。 */
    private void recordDelete() {
        if (meter != null) {
            String t = currentTenant();
            if (t != null) {
                meter.recordDelete(t);
            }
        }
    }

    /** 读取命名空间下的单条记录：命名空间先加租户前缀，不产生计量。 */
    @Override
    public StoreItem get(List<String> namespace, String key) {
        return delegate.get(scope(namespace), key);
    }

    /** 写入单条记录：命名空间加租户前缀，成功后按当前租户记一次存储计量。 */
    @Override
    public void put(List<String> namespace, String key, Map<String, Object> value) {
        delegate.put(scope(namespace), key, value);
        recordWrite();
    }

    /** 按期望版本条件写入：仅实际写入成功时才计量。 */
    @Override
    public boolean putIfVersion(List<String> namespace, String key, Map<String, Object> value, long expectedVersion) {
        boolean written = delegate.putIfVersion(scope(namespace), key, value, expectedVersion);
        if (written) {
            recordWrite();
        }
        return written;
    }

    /** 分页搜索：命名空间加租户前缀后委托底层，limit 为条数上限、offset 为起始偏移。 */
    @Override
    public List<StoreItem> search(List<String> namespace, int limit, int offset) {
        return delegate.search(scope(namespace), limit, offset);
    }

    /** 删除单条记录：命名空间加租户前缀，成功后记一次删除计量。 */
    @Override
    public void delete(List<String> namespace, String key) {
        delegate.delete(scope(namespace), key);
        recordDelete();
    }
}
