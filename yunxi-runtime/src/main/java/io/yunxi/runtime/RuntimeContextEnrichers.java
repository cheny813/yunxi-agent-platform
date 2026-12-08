package io.yunxi.runtime;

import io.agentscope.core.agent.RuntimeContext;
import java.util.List;

/**
 * 运行时平面。{@link RuntimeContextEnricher} 的组合，按注册顺序依次应用。
 */
public class RuntimeContextEnrichers {

    /** 按注册顺序排列的富化器列表，元素为单个 {@link RuntimeContextEnricher}。 */
    private final List<RuntimeContextEnricher> enrichers;

    /** 基于富化器列表构造组合；传入 null 时按空列表处理。 */
    public RuntimeContextEnrichers(List<RuntimeContextEnricher> enrichers) {
        this.enrichers = enrichers != null ? enrichers : List.of();
    }

    /** 按注册顺序对每个富化器执行一次 enrich，就地累积到同一个构建器。 */
    public void enrich(RuntimeContext.Builder builder, AgentCommand command) {
        for (RuntimeContextEnricher enricher : enrichers) {
            enricher.enrich(builder, command);
        }
    }

    /** 返回本次组合持有的全部 {@link RuntimeContextEnricher}（供调试 / 扩展只读访问）。 */
    public List<RuntimeContextEnricher> all() {
        return enrichers;
    }
}
