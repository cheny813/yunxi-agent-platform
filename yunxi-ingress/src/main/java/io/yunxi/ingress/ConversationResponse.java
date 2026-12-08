package io.yunxi.ingress;

import io.yunxi.runtime.Settle;

/**
 * 入口织面。协议无关的会话响应。由运行时 {@link Settle} 与事件流最终文本组装而成，供各协议适配器回写为原生响应。
 */
public class ConversationResponse {

    /** 产生本响应的 Agent id。 */
    private String agentId;

    /** 会话 id。 */
    private String sessionId;

    /** 本轮助手回复文本（从事件流末端的 AgentResultEvent 提取）。 */
    private String text;

    /** 执行结算状态（OK / 各类异常）。 */
    private Settle.Status status;

    /** 结算错误码（状态非 OK 时携带，供调用方定位）。 */
    private String errorCode;

    /** 根因描述（状态非 OK 时携带，透传底层执行异常的根因消息，供调用方与排障定位）。 */
    private String description;

    /** 无参构造。 */
    public ConversationResponse() {
    }

    /** 构造不含根因描述的响应（description 为 null）。 */
    public ConversationResponse(String agentId, String sessionId, String text, Settle.Status status, String errorCode) {
        this(agentId, sessionId, text, status, errorCode, null);
    }

    /** 全参构造。 */
    public ConversationResponse(String agentId, String sessionId, String text, Settle.Status status,
            String errorCode, String description) {
        this.agentId = agentId;
        this.sessionId = sessionId;
        this.text = text;
        this.status = status;
        this.errorCode = errorCode;
        this.description = description;
    }

    /** 由结算终态构造协议响应：集中承载 status/errorCode/description 的映射，非流式与流式错误边界共用。 */
    public static ConversationResponse from(Settle settle, String text) {
        return new ConversationResponse(settle.agentId(), settle.sessionId(), text,
                settle.status(), settle.errorCode(), settle.description());
    }

    /** 返回产生响应的 Agent id。 */
    public String getAgentId() {
        return agentId;
    }

    /** 设置产生响应的 Agent id。 */
    public void setAgentId(String agentId) {
        this.agentId = agentId;
    }

    /** 返回会话 id。 */
    public String getSessionId() {
        return sessionId;
    }

    /** 设置会话 id。 */
    public void setSessionId(String sessionId) {
        this.sessionId = sessionId;
    }

    /** 返回助手回复文本。 */
    public String getText() {
        return text;
    }

    /** 设置助手回复文本。 */
    public void setText(String text) {
        this.text = text;
    }

    /** 返回执行结算状态。 */
    public Settle.Status getStatus() {
        return status;
    }

    /** 设置执行结算状态。 */
    public void setStatus(Settle.Status status) {
        this.status = status;
    }

    /** 返回结算错误码。 */
    public String getErrorCode() {
        return errorCode;
    }

    /** 设置结算错误码。 */
    public void setErrorCode(String errorCode) {
        this.errorCode = errorCode;
    }

    /** 返回根因描述。 */
    public String getDescription() {
        return description;
    }

    /** 设置根因描述。 */
    public void setDescription(String description) {
        this.description = description;
    }
}
