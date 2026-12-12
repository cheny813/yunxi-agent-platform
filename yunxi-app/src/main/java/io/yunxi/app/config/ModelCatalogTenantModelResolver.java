package io.yunxi.app.config;

import io.yunxi.capability.TenantModelResolver;
import io.yunxi.definition.ModelCatalogEntry;
import io.yunxi.runtime.tenant.TenantContext;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 租户绑定解析器（capability 层 {@link TenantModelResolver} 的装配层实现）：
 * 读当前调用租户（{@link TenantContext}，Reactor 传播）→ 绑定快照 → 目录条目 →
 * 框架模型 id（复用翻译层单一映射 {@link ModelCatalogRegistryBridge#frameworkModelId}）。
 *
 * <p>只读内存快照，零 ConfigCenter / DB 触达；无租户 / 未绑定 / 条目缺失（正常被删除保护
 * 挡住，防御性兜底）一律返回 empty 回落静态路由。</p>
 */
public class ModelCatalogTenantModelResolver implements TenantModelResolver {

    /** 日志器，记录绑定引用缺失条目时的回落告警。 */
    private static final Logger log = LoggerFactory.getLogger(ModelCatalogTenantModelResolver.class);

    /** 目录快照：绑定与条目的只读来源。 */
    private final ModelCatalogSnapshot snapshot;

    /** 注入目录快照构造解析器。 */
    public ModelCatalogTenantModelResolver(ModelCatalogSnapshot snapshot) {
        this.snapshot = snapshot;
    }

    /** 当前租户绑定的框架模型 id；无租户 / 未绑定 / 条目缺失返回 empty（回落静态路由）。 */
    @Override
    public Optional<String> resolveBoundModelId() {
        String tenantId = TenantContext.current();
        if (tenantId == null || tenantId.isBlank()) {
            return Optional.empty();
        }
        return snapshot.binding(tenantId).flatMap(binding -> {
            Optional<ModelCatalogEntry> entry = snapshot.catalogEntry(binding.modelLogicalName());
            if (entry.isEmpty()) {
                log.warn("[租户模型绑定] 绑定引用的目录条目不存在，回落静态路由: tenant={} model={}",
                        tenantId, binding.modelLogicalName());
                return Optional.empty();
            }
            return Optional.of(ModelCatalogRegistryBridge.frameworkModelId(entry.get()));
        });
    }
}
