package io.yunxi.intelligence.muse.tool;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import io.yunxi.intelligence.muse.engine.SelfEvolutionEngine;
import io.yunxi.intelligence.muse.prune.SkillPruner.PruneDecision;
import io.yunxi.intelligence.muse.prune.SkillPruner.SkillMeta;
import io.yunxi.intelligence.muse.prune.UsageProfileAggregator;
import io.yunxi.runtime.Json;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * MUSE 元工具：对技能库做剪枝/合并体检（低使用率归档 + 相似度合并）。
 *
 * <p>入参为 JSON 数组，每项含 name/usage_count/content。返回各项处置决策。</p>
 *
 * <p><b>使用数据来源</b>：聚合器可用（yunxi.muse.usage.enabled=true）时，使用次数与使用者画像
 * 一律以服务端事件表聚合结果覆盖，模型自报的 usage_count 不参与判定；
 * 聚合器不可用时直接使用模型自报的 usage_count。</p>
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "yunxi.muse.enabled", havingValue = "true", matchIfMissing = true)
public class SkillPruneTool {

    /** JSON 解析器，用于解析 skills_json 入参。 */
    private static final ObjectMapper MAPPER = Json.objectMapper();
    /** 自进化引擎，提供剪枝器。 */
    private final SelfEvolutionEngine engine;
    /** 画像聚合器提供者，可选；可用时用服务端事件覆盖模型自报的使用数据。 */
    private final ObjectProvider<UsageProfileAggregator> aggregator;

    /** 构造剪枝工具。 */
    public SkillPruneTool(SelfEvolutionEngine engine, ObjectProvider<UsageProfileAggregator> aggregator) {
        this.engine = engine;
        this.aggregator = aggregator;
    }

    /** 工具入口：解析技能元信息 JSON，做画像覆盖后执行剪枝体检并返回决策文本。 */
    @Tool(name = "muse_skill_prune",
            description = "对技能库做剪枝体检：返回每个技能的处置（保留/归档/合并/需泛化）。"
                    + "skills_json 为 JSON 数组，每项 {name, usage_count, content}。")
    public String prune(
            @ToolParam(name = "skills_json", description = "JSON 数组，每项 {name, usage_count, content}") String json) {
        try {
            List<SkillMeta> metas = MAPPER.readValue(json, new TypeReference<List<SkillMeta>>() {});
            UsageProfileAggregator profileAggregator = aggregator.getIfAvailable();
            if (profileAggregator != null) {
                profileAggregator.applyTo(metas);
            }
            List<PruneDecision> decisions = engine.getPruner().review(metas);
            StringBuilder sb = new StringBuilder("剪枝体检结果:\n");
            for (PruneDecision d : decisions) {
                sb.append("- ").append(d.getName()).append(" => ").append(d.getAction());
                if (d.getMergeWith() != null) sb.append(" -> ").append(d.getMergeWith());
                sb.append(" (").append(d.getReason()).append(")\n");
            }
            return sb.toString();
        } catch (Exception e) {
            return "解析 skills_json 失败: " + e.getMessage();
        }
    }
}
