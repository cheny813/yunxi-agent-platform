package io.yunxi.runtime;

/**
 * 运行时平面。协议信封：承载各协议特有的、不属于推理语义的最小元数据。
 *
 * <p>执行内核只消费 {@link #taskId()}（按 taskId 注册 / 取消运行中订阅），
 * {@link #protocol()} 作为命令来源标签随执行链传递供诊断。协议适配器把自己原生请求翻译为
 * {@link AgentCommand} + 本信封；内核不解析具体协议。</p>
 *
 * <p>实施收敛：初版曾声明 contextId / streaming / acceptedOutputs / metadata 四个字段，
 * 但框架协议入口（如 A2A {@code AgentRequestOptions}）并不暴露这些值，全部构造点只能传空值，
 * 内核也无消费点——属死字段，已删除，不为"未来可能接入"保留假设。</p>
 *
 * @param protocol 协议名（web / chat-completions / ag-ui / a2a / im / scheduler / system），命令来源标签
 * @param taskId   协议侧任务标识（A2A taskId），供内核 cancel 精确释放；无任务概念时为 null
 */
public record ProtocolEnvelope(String protocol, String taskId) {

    /** 无任务标识的系统级调用（调度器等）使用的最小信封。 */
    public static ProtocolEnvelope system() {
        return new ProtocolEnvelope("system", null);
    }
}
