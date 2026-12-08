package io.yunxi.intelligence;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 智能平面。关键词解析器（规则路径）。规则「意图标签 → 触发关键词列表」，可选
 * 「标签 → 目标 Agent」显式映射：命中且声明了目标时路由到该 Agent；未声明目标的标签
 * 命中后仍以默认 Agent 兜底。未命中任何规则返回 {@code null}，由引擎决定回落路径。
 */
public class KeywordIntentResolver implements IntentResolver {

    /** 关键词规则：意图标签 → 触发关键词列表。 */
    private final Map<String, List<String>> rules;
    /** 显式目标映射：意图标签 → 目标 Agent id。 */
    private final Map<String, String> targets;
    /** 未声明显式目标时的兜底 Agent id。 */
    private final String defaultAgentId;
    /** 文本归一化器，匹配前统一文本形态。 */
    private final IntentTextNormalizer normalizer;

    /** 构造解析器；rules / targets 为 null 时按空映射处理。 */
    public KeywordIntentResolver(Map<String, List<String>> rules,
            Map<String, String> targets,
            String defaultAgentId,
            IntentTextNormalizer normalizer) {
        this.rules = rules != null ? rules : Map.of();
        this.targets = targets != null ? targets : Map.of();
        this.defaultAgentId = defaultAgentId;
        this.normalizer = normalizer;
    }

    /** 逐规则逐关键词匹配（文本转小写），命中首个即返回；未命中任何规则返回 null。 */
    @Override
    public IntentResolution resolve(IntentRequest request) {
        String text = normalizer.normalize(request.text()).toLowerCase(Locale.ROOT);
        if (text.isEmpty()) {
            return null;
        }
        for (Map.Entry<String, List<String>> rule : rules.entrySet()) {
            if (rule.getValue() == null) {
                continue;
            }
            for (String keyword : rule.getValue()) {
                if (keyword == null || keyword.isBlank()) {
                    continue;
                }
                if (text.contains(normalizer.normalize(keyword).toLowerCase(Locale.ROOT))) {
                    String target = targets.getOrDefault(rule.getKey(), defaultAgentId);
                    return new IntentResolution(rule.getKey(), 1.0d, target, Map.of(), null, IntentResolution.Source.KEYWORD);
                }
            }
        }
        return null;
    }
}
