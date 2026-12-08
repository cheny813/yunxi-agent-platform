package io.yunxi.runtime.tenant;

import io.agentscope.core.state.AgentStateStore;
import io.agentscope.core.state.State;
import io.agentscope.core.state.VersionedState;
import io.yunxi.definition.TenantStorageMeter;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 装饰 {@link AgentStateStore}：在 userId 命名空间组件前置 {@code tenant:{tid}:}，实现键空间隔离。
 *
 * <p>框架 {@code AgentStateStore} 以 {@code (userId, sessionId, key)} 三元组为键，并明示
 * 「调用方不可手动拼接键，由实现自行组合命名空间」——故租户隔离 = 改写 userId 命名空间组件，
 * 而非触碰框架内部键结构。匿名会话（userId=null）归入 {@code tenant:{tid}:anon}，保持与框架语义一致。
 *
 * <p>{@code enabled=false} 时 pass-through（不改写 userId、不过滤）。
 *
 * <p>写 / 删路径透传 {@link TenantStorageMeter} 做近似存储计量（租户轴唯一键空间边界即计量挂钩点，单一真相源）。
 * meter 为 null（未接线）时静默跳过，fail-open。
 */
final class TenantAwareAgentStateStore implements AgentStateStore {

    /** 被装饰的底层状态存储。 */
    private final AgentStateStore delegate;
    /** 租户配置，决定是否启用隔离与默认租户。 */
    private final TenantConfig config;
    /** 存储计量钩子，可为 null（未接线时跳过计量）。 */
    private final TenantStorageMeter meter;

    /** 基于底层存储、租户配置与计量钩子构造装饰器。 */
    TenantAwareAgentStateStore(AgentStateStore delegate, TenantConfig config, TenantStorageMeter meter) {
        this.delegate = delegate;
        this.config = config;
        this.meter = meter;
    }

    /** 给 userId 前置租户命名空间；未启用隔离或匿名会话归入 tenant:{tid}:anon。 */
    private String scope(String userId) {
        String tid = currentTenant();
        if (tid == null) {
            return userId;
        }
        return tid + ":" + (userId == null ? "anon" : userId);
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

    /** 写入单条状态：userId 先加租户前缀，成功后按当前租户记一次存储计量。 */
    @Override
    public void save(String userId, String sessionId, String key, State value) {
        delegate.save(scope(userId), sessionId, key, value);
        recordWrite();
    }

    /** 读取带版本号的状态：userId 加租户前缀后委托底层，不产生计量。 */
    @Override
    public <T extends State> VersionedState<T> getVersioned(String userId, String sessionId, String key, Class<T> type) {
        return delegate.getVersioned(scope(userId), sessionId, key, type);
    }

    /** 按期望版本条件写入：仅实际写入成功（返回非 UNVERSIONED）时才计量。 */
    @Override
    public long saveIfVersion(String userId, String sessionId, String key, State value, long expectedVersion) {
        long result = delegate.saveIfVersion(scope(userId), sessionId, key, value, expectedVersion);
        if (result != AgentStateStore.UNVERSIONED) {
            recordWrite();
        }
        return result;
    }

    /** 写入一批状态：userId 加租户前缀，成功后记一次计量（按操作而非条目数）。 */
    @Override
    public void save(String userId, String sessionId, String key, List<? extends State> values) {
        delegate.save(scope(userId), sessionId, key, values);
        recordWrite();
    }

    /** 读取单条状态：userId 加租户前缀后委托底层。 */
    @Override
    public <T extends State> Optional<T> get(String userId, String sessionId, String key, Class<T> type) {
        return delegate.get(scope(userId), sessionId, key, type);
    }

    /** 读取状态列表：userId 加租户前缀后委托底层。 */
    @Override
    public <T extends State> List<T> getList(String userId, String sessionId, String key, Class<T> itemType) {
        return delegate.getList(scope(userId), sessionId, key, itemType);
    }

    /** 判断会话是否存在：userId 加租户前缀后委托底层。 */
    @Override
    public boolean exists(String userId, String sessionId) {
        return delegate.exists(scope(userId), sessionId);
    }

    /** 删除整个会话的状态：userId 加租户前缀，成功后记一次删除计量。 */
    @Override
    public void delete(String userId, String sessionId) {
        delegate.delete(scope(userId), sessionId);
        recordDelete();
    }

    /** 删除会话中指定 key 的状态：userId 加租户前缀，成功后记一次删除计量。 */
    @Override
    public void delete(String userId, String sessionId, String key) {
        delegate.delete(scope(userId), sessionId, key);
        recordDelete();
    }

    /** 列出该用户（已加租户前缀）的全部会话 id。 */
    @Override
    public Set<String> listSessionIds(String userId) {
        return delegate.listSessionIds(scope(userId));
    }

    /** 关闭底层存储；本装饰器不持有独立资源，直接透传关闭。 */
    @Override
    public void close() {
        delegate.close();
    }
}
