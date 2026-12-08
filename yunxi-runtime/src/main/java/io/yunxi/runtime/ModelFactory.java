package io.yunxi.runtime;

import io.agentscope.core.model.Model;

/**
 * 运行时平面。把一个模型 id（来自 {@link io.yunxi.capability.RoutedModel}）解析为存活的框架 {@link Model}。
 * 实现可由配置、模型注册表或远程模型网关支撑。当 id 未知时返回 {@code null}。
 */
public interface ModelFactory {

    /** 按 provider:model 形式的模型 id 解析出框架 {@link Model} 实例；id 未知时返回 {@code null}。 */
    Model create(String modelId);
}
