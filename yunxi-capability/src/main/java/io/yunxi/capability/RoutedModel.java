package io.yunxi.capability;

import java.util.List;

/**
 * 能力平面。路由决策的结果：主模型 id 加有序兜底列表。运行时平面通过配置的 ModelFactory 把这些 id 解析为存活的 {@code Model} 实例。
 */
/**
 * @param primaryModelId   主模型的框架 id（provider:model）
 * @param fallbackModelIds 兜底模型的框架 id 列表，按顺序尝试
 * @param auto             是否由自动选型产生：true=运行时按任务信号动态选择，false=构建期固定
 */
public record RoutedModel(String primaryModelId, List<String> fallbackModelIds, boolean auto) {

    /** 两参数便捷构造：委托三参数构造并固定 auto=false（构建期固定模型）。 */
    public RoutedModel(String primaryModelId, List<String> fallbackModelIds) {
        this(primaryModelId, fallbackModelIds, false);
    }
}
