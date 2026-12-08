package io.yunxi.ingress;

import io.yunxi.runtime.AgentCommand;
import io.yunxi.runtime.ProtocolEnvelope;
import io.yunxi.runtime.Settle;
import java.util.List;
import java.util.Map;

/**
 * 入口织面。协议适配器的公共基类。提供协议无关的 {@link AgentCommand} 组装逻辑，
 * 子类只需声明自身协议标识与少量差异字段。
 */
public abstract class AbstractProtocolAdapter implements ProtocolAdapter {

    /** 按协议标识大小写不敏感判断是否支持该协议。 */
    @Override
    public boolean supports(String protocol) {
        return protocol() != null && protocol().equalsIgnoreCase(protocol);
    }

    /** 把协议请求组装为运行时命令：文本转单条用户消息，身份/上下文/结构化路由透传。 */
    @Override
    public AgentCommand toCommand(ConversationRequest request) {
        // 入口织面只拼装协议无关的执行请求：文本转为单条用户消息，身份与业务上下文透传；
        // 路由决策（网关解析后写入 request.routing）以结构化字段透传，不再用字符串 context 键。
        io.yunxi.runtime.AgentRouting routing = request.getRouting();
        return new AgentCommand(
                request.getAgentId(),
                request.getSessionId(),
                request.getUserId(),
                request.getSessionId(),
                List.of(new io.agentscope.core.message.UserMessage(request.getText())),
                Map.of(),
                request.getContext(),
                Map.of(),
                null,
                routing == null ? null : routing.label(),
                routing,
                request.getInvocation(),
                null,
                new ProtocolEnvelope("web", null));
    }

    /** 由运行时结算结果与回复文本构造协议响应。 */
    @Override
    public ConversationResponse toResponse(Settle settle, String text) {
        return ConversationResponse.from(settle, text);
    }
}
