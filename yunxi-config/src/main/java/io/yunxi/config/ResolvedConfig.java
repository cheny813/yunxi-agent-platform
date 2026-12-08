package io.yunxi.config;

import java.util.List;
import java.util.Map;

/**
 * 配置平面。由配置中心产出的 {@link io.yunxi.definition.AgentSpec} 完全解析视图。运行时平面只消费此类型，从不读取原始片段。
 */
/**
 * @param primaryModel   主模型标识；当前解析路径恒为 null（模型统一由 ModelRoutingPolicy 按 agentId 路由，不在此视图填充）
 * @param fallbackModels 备用模型列表；当前解析路径恒为空列表
 * @param maxIters       ReAct 最大迭代次数覆盖值；当前解析路径恒为 null（未从此视图提供）
 * @param state          状态存储配置，键为 {@code store} / {@code persist}，取自 AgentSpec.state；未声明时为空 Map
 */
public record ResolvedConfig(
        String primaryModel,
        List<String> fallbackModels,
        Integer maxIters,
        Map<String, Object> state) {
}
