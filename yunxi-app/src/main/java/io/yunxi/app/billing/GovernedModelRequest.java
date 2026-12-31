package io.yunxi.app.billing;

import io.agentscope.core.message.Msg;
import io.agentscope.core.model.GenerateOptions;
import java.util.List;

/** 受治理模型直调请求：只声明场景码与模型标识，成本承担者由服务端策略裁定。 */
public record GovernedModelRequest(
        String modelId,
        List<Msg> messages,
        String sceneCode,
        GenerateOptions options,
        UsageAttributionResolver.ContextHints contextHints) {

    public GovernedModelRequest {
        if (modelId == null || modelId.isBlank()) {
            throw new IllegalArgumentException("modelId must not be blank");
        }
        if (messages == null || messages.isEmpty()) {
            throw new IllegalArgumentException("messages must not be empty");
        }
        messages = List.copyOf(messages);
    }
}
