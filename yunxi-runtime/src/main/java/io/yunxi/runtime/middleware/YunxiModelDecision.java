package io.yunxi.runtime.middleware;

import java.util.List;

/**
 * 请求级模型决策：由 yunxi 路由策略产生，存放在 RuntimeContext typed bag 中，
 * 供逐调用中间件替换模型。决策只描述“选哪个”，不持有 Model 实例。
 */
public record YunxiModelDecision(
        String primaryModelId,
        List<String> fallbackModelIds,
        String userIntent,
        String source) {

    public YunxiModelDecision {
        fallbackModelIds = fallbackModelIds == null ? List.of() : List.copyOf(fallbackModelIds);
    }
}
