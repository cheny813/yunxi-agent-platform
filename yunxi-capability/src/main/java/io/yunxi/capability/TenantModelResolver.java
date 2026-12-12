package io.yunxi.capability;

import java.util.Optional;

/**
 * 租户级模型绑定解析器（capability 层 SPI，实现在装配层）：在逐调用路由点
 * {@link ModelRoutingPolicy#route} 内解析当前调用租户的绑定模型。
 *
 * <p>实现方负责读取租户上下文与绑定快照，返回绑定目录条目对应的框架模型 id；
 * 无租户上下文 / 未绑定 / 绑定不可解析时返回 empty——路由策略据此回落既有静态路由语义
 * （零行为变化）。解析只读内存快照，禁止逐调用触达 ConfigCenter / DB。</p>
 */
@FunctionalInterface
public interface TenantModelResolver {

    /** 当前调用租户绑定的框架模型 id；无绑定 / 无租户 / 不可解析时返回 empty。 */
    Optional<String> resolveBoundModelId();
}
