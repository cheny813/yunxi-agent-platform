package io.yunxi.runtime;

import io.agentscope.core.message.Msg;
import io.yunxi.runtime.tenant.InvocationContext;
import java.util.List;
import java.util.Map;

/**
 * 运行时平面。唯一的、协议无关的执行请求。每个入口适配器（web / A2A / AG-UI / Chat Completions / IM）
 * 在抵达 {@link AgentExecutor} 之前，必须把它原生的请求翻译为这一类型；传输侧不承载任何推理语义。
 * 协议特有元数据（taskId / contextId / 流式 / 取消）由 {@link ProtocolEnvelope} 承载，不在此重复声明。
 */
public record AgentCommand(
        /** Agent 唯一标识，指向已装配的 Agent。 */
        String agentId,
        /** 会话标识，用于同一对话的多轮串联。 */
        String conversationId,
        /** 发起请求的终端用户标识。 */
        String userId,
        /** 会话轮次标识，参与网关线程键派生，用于同会话串行化。 */
        String sessionId,
        /** 本轮请求携带的消息列表，元素为框架消息对象 {@link Msg}。 */
        List<Msg> messages,
        /** 用户画像属性，key 为属性名、value 为属性值。 */
        Map<String, Object> profile,
        /** 执行上下文数据，key 为上下文键、value 为上下文值。 */
        Map<String, Object> contextData,
        /** HITL 确认结果，key 为确认项标识、value 为对应的确认结果对象。 */
        Map<String, Object> confirmResults,
        /** 结构化输出配置（JSON 字符串），为 null 表示不启用结构化输出。 */
        String structuredOutput,
        /** 入口解析出的意图标签，为 null 表示无意图信号。 */
        String intent,
        /** 结构化的入口路由决策（目标 Agent / 标签 / 置信度 / 来源 / 实体），未路由时为 null。 */
        AgentRouting routing,
        /**
         * 入站身份事实（租户 / 状态 / 用户 / 应用 / 追踪 / 认证声明），由 Filter 唯一产出并随命令透传。
         * 内核执行入口据此把完整身份写入订阅链，协议侧不再各自绑定 TenantContext；
         * 为 null 时内核透传不绑定，Middleware 按 fail-open 处理（多租户关闭 / 未治理渠道）。
         */
        InvocationContext invocation,
        /** W3C Trace Context 的 traceparent 头，用于分布式链路追踪。 */
        String traceparent,
        /** 协议信封：承载协议标识与 taskId（取消用），不承载推理语义。 */
        ProtocolEnvelope envelope) {
}
