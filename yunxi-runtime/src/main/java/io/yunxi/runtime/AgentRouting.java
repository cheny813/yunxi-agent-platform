package io.yunxi.runtime;

import java.util.Map;

/**
 * 运行时平面。入口解析出的路由决策，作为 {@link AgentCommand} 的一等字段承载。
 *
 * <p>取代此前散落在 {@code ConversationRequest.context} 中的 {@code yunxi.intent.*} 字符串键：
 * 路由元数据有类型、可编译期检查、无无消费者死字段。显式指定 agentId 的请求无路由决策时为 null。</p>
 *
 * @param targetAgentId 解析出的目标 Agent；null 表示未决策（由调用方指定的 agentId 生效）
 * @param label         业务意图标签（如 diet / nutrition / chat）
 * @param confidence    置信度 0~1
 * @param source        结果来源：LLM / KEYWORD / FALLBACK（字符串，避免 runtime 依赖 intelligence 枚举）
 * @param entities      规范化槽位键值；无实体时为空 Map
 */
public record AgentRouting(
        String targetAgentId,
        String label,
        double confidence,
        String source,
        Map<String, String> entities) {

    /** 构造期快照实体为不可变 Map，避免入口侧后续修改污染执行期路由。 */
    public AgentRouting {
        entities = entities == null ? Map.of() : Map.copyOf(entities);
    }
}
