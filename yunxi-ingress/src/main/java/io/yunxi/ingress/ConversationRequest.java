package io.yunxi.ingress;

import io.yunxi.runtime.AgentRouting;
import io.yunxi.runtime.tenant.InvocationContext;
import java.util.HashMap;
import java.util.Map;

/**
 * 入口织面。协议无关的会话请求。所有外部协议（web / A2A / AG-UI / Chat Completions）在进入运行时前，
 * 都必须先被翻译为这一类型；传输层不承载任何推理语义。
 */
public class ConversationRequest {

    /** 来源协议标识：web / a2a / agui / chat-completions。 */
    private String protocol;

    /** 目标 Agent 的唯一 id（缺省时由意图引擎推断回填）。 */
    private String agentId;

    /** 发起请求的用户 id（由上游身份解析归一后透传）。 */
    private String userId;

    /** 会话 id（同一会话内保持轮次上下文）。 */
    private String sessionId;

    /** 本轮用户输入文本。 */
    private String text;

    /** 解析后的租户 id（由入站适配器在 admit 段经 {@code TenantResolver} 解析并写入；未启用多租户时为 null）。 */
    private String tenantId;

    /** 入口意图引擎解析出的结构化路由决策；显式指定 agentId 或未启用路由时为 null。 */
    private AgentRouting routing;

    /** 入站身份事实（由 Filter 唯一产出的完整 InvocationContext），随请求载体透传到内核；未治理时为 null。 */
    private InvocationContext invocation;

    /** 协议附带的业务上下文（如 HITL 确认结果、结构化输出声明等）。 */
    private Map<String, Object> context = new HashMap<>();

    /** 无参构造。 */
    public ConversationRequest() {
    }

    /** 构造含基本五元信息（协议/Agent/用户/会话/文本）的请求。 */
    public ConversationRequest(String protocol, String agentId, String userId, String sessionId, String text) {
        this.protocol = protocol;
        this.agentId = agentId;
        this.userId = userId;
        this.sessionId = sessionId;
        this.text = text;
    }

    /** 返回来源协议标识。 */
    public String getProtocol() {
        return protocol;
    }

    /** 设置来源协议标识。 */
    public void setProtocol(String protocol) {
        this.protocol = protocol;
    }

    /** 返回目标 Agent id。 */
    public String getAgentId() {
        return agentId;
    }

    /** 设置目标 Agent id。 */
    public void setAgentId(String agentId) {
        this.agentId = agentId;
    }

    /** 返回用户 id。 */
    public String getUserId() {
        return userId;
    }

    /** 设置用户 id。 */
    public void setUserId(String userId) {
        this.userId = userId;
    }

    /** 返回会话 id。 */
    public String getSessionId() {
        return sessionId;
    }

    /** 设置会话 id。 */
    public void setSessionId(String sessionId) {
        this.sessionId = sessionId;
    }

    /** 返回本轮用户输入文本。 */
    public String getText() {
        return text;
    }

    /** 设置本轮用户输入文本。 */
    public void setText(String text) {
        this.text = text;
    }

    /** 返回租户 id。 */
    public String getTenantId() {
        return tenantId;
    }

    /** 设置租户 id。 */
    public void setTenantId(String tenantId) {
        this.tenantId = tenantId;
    }

    /** 返回结构化路由决策；未路由时为 null。 */
    public AgentRouting getRouting() {
        return routing;
    }

    /** 设置结构化路由决策。 */
    public void setRouting(AgentRouting routing) {
        this.routing = routing;
    }

    /** 返回入站完整身份；未治理渠道为 null。 */
    public InvocationContext getInvocation() {
        return invocation;
    }

    /** 设置入站完整身份，由适配层从 Filter 产物写入并随命令透传到内核。 */
    public void setInvocation(InvocationContext invocation) {
        this.invocation = invocation;
    }

    /** 返回业务上下文。 */
    public Map<String, Object> getContext() {
        return context;
    }

    /** 设置业务上下文；null 时归为空 Map。 */
    public void setContext(Map<String, Object> context) {
        this.context = context != null ? context : new HashMap<>();
    }
}
