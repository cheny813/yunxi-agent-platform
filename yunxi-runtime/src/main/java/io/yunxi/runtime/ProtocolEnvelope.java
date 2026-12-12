package io.yunxi.runtime;

import java.util.UUID;

/**
 * 运行时平面。协议信封：承载各协议特有的、不属于推理语义的最小元数据。
 *
 * <p>执行内核消费 {@link #taskId()}（按 taskId 注册 / 取消运行中订阅）与
 * {@link #requestId()}（Durable turn 的稳定幂等键）；{@link #protocol()} 作为命令来源标签随执行链
 * 传递供诊断。协议适配器把自己原生请求翻译为 {@link AgentCommand} + 本信封；内核不解析具体协议。</p>
 *
 * <p>requestId 在入站构造命令时固定，重试与 Durable 恢复复用同一值；不得由消息内容推导，
 * 否则两条内容相同的合法消息会被误判为同一 turn。没有协议原生请求标识时，构造信封生成一次 UUID。</p>
 *
 * @param protocol  协议名（web / chat-completions / ag-ui / a2a / im / scheduler / system），命令来源标签
 * @param taskId    协议侧任务标识（A2A taskId），供内核 cancel 精确释放；无任务概念时为 null
 * @param requestId 本轮请求的稳定标识，供执行内核幂等准入
 */
public record ProtocolEnvelope(String protocol, String taskId, String requestId) {

    public ProtocolEnvelope {
        if (requestId == null || requestId.isBlank()) {
            requestId = UUID.randomUUID().toString();
        }
    }

    /** 无任务标识时使用；requestId 在信封构造时固定，后续重试复用。 */
    public ProtocolEnvelope(String protocol, String taskId) {
        this(protocol, taskId, UUID.randomUUID().toString());
    }

    /** 无任务标识的系统级调用（调度器等）使用的最小信封。 */
    public static ProtocolEnvelope system() {
        return new ProtocolEnvelope("system", null, UUID.randomUUID().toString());
    }
}
