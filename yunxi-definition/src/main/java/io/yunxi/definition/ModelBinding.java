package io.yunxi.definition;

/**
 * 租户级模型绑定（管理端可写的治理配置，ConfigCenter 持久化）。
 *
 * <p>租户 → 模型目录逻辑名的默认绑定：Web 管理端经 {@code /v1/admin/model-bindings/**} 写入，
 * 经 ConfigCenter 落 PostgreSQL 并跨实例失效广播。逐调用路由在既有决策点解析绑定，绑定优先于
 * 平台静态路由；未绑定租户与空租户回落既有语义，零行为变化。
 */
public record ModelBinding(
        /** 归属租户。 */
        String tenantId,
        /** 绑定的模型目录逻辑名（须存在于 model_catalog）。 */
        String modelLogicalName) {

    /** 构造校验：租户与模型逻辑名必填。 */
    public ModelBinding {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("tenantId must not be blank");
        }
        if (modelLogicalName == null || modelLogicalName.isBlank()) {
            throw new IllegalArgumentException("modelLogicalName must not be blank");
        }
    }

    /** ConfigCenter 条目键（租户 ID，每租户一条绑定）。 */
    public String itemId() {
        return tenantId;
    }
}
