package io.yunxi.app.config;

import io.yunxi.config.ConfigCenter;
import io.yunxi.config.ConfigFragment;
import io.yunxi.fabric.CrossInstanceEventBus;
import io.yunxi.fabric.CrossInstanceEventType;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 模型路由 defaults 快照：片段存在时片段是唯一真相（缺失回落 yml 装配默认），构造期装载 +
 * 订阅既有失效广播重载（整体替换，原子可见）；重载失败 WARN 沿用当前值（fail-open）。
 *
 * <p>片段内容 {@code {defaults: {llm|decision|embedding: 逻辑名}}}：给出的键覆盖 yml 对应分类，
 * 未给出的键沿用 yml 值。{@code auto.fine-ranking} 段是启动期 bean 结构选择（精排器构造期持有
 * 判定客户端 / 模型实例），不经本快照热改。
 */
public class ModelRoutingSnapshot {

    /** 路由片段的唯一 id（ConfigFragment.id）。 */
    public static final String FRAGMENT_ID = "model_routing";
    /** 路由片段的语义 kind（ConfigFragment.kind）。 */
    public static final String FRAGMENT_KIND = "model_routing";

    /** 装载降级告警的日志入口。 */
    private static final Logger log = LoggerFactory.getLogger(ModelRoutingSnapshot.class);

    /** 配置中心：路由片段的唯一读取来源（仅构造期与失效广播时触达）。 */
    private final ConfigCenter configCenter;
    /** yml 装配默认提供者：片段缺失或片段未覆盖的分类回落此处。 */
    private final Supplier<Map<String, String>> ymlFallback;

    /** 当前生效 defaults：分类 → 逻辑名（整体替换，原子可见）。 */
    private volatile Map<String, String> defaults;

    /** 构造并立即装载；总线非 null 时订阅失效广播。 */
    public ModelRoutingSnapshot(ConfigCenter configCenter, CrossInstanceEventBus eventBus,
            Supplier<Map<String, String>> ymlFallback) {
        this.configCenter = Objects.requireNonNull(configCenter, "configCenter");
        this.ymlFallback = Objects.requireNonNull(ymlFallback, "ymlFallback");
        this.defaults = Map.copyOf(ymlFallback.get());
        if (eventBus != null) {
            eventBus.subscribe(CrossInstanceEventType.AGENT_DEF_CHANGED, event -> reload());
        }
        reload();
    }

    /** 当前生效 defaults（分类 → 逻辑名，不可变快照）。 */
    public Map<String, String> defaults() {
        return defaults;
    }

    /**
     * 片段当前配置的 defaults（仅片段给出的键，不与 yml 合并），供管理端展示「配置值 vs 生效值」；
     * 片段缺失或内容非法时返回 empty。
     */
    public java.util.Optional<Map<String, String>> configured() {
        try {
            return java.util.Optional.of(Map.copyOf(parse(configCenter.getFragment(FRAGMENT_ID))));
        } catch (RuntimeException absentOrMalformed) {
            return java.util.Optional.empty();
        }
    }

    /** 从片段重载；片段缺失回落 yml，内容非法沿用当前值。 */
    public void reload() {
        try {
            ConfigFragment fragment;
            try {
                fragment = configCenter.getFragment(FRAGMENT_ID);
            } catch (RuntimeException absent) {
                defaults = Map.copyOf(ymlFallback.get());
                return;
            }
            defaults = Map.copyOf(merged(parse(fragment)));
        } catch (RuntimeException malformed) {
            log.warn("[model-routing] 路由片段内容非法，沿用当前 defaults: {}", malformed.getMessage());
        }
    }

    /** 片段 defaults 与 yml 回落合并：片段给出的键覆盖，其余沿用 yml。 */
    private Map<String, String> merged(Map<String, String> fromFragment) {
        Map<String, String> merged = new LinkedHashMap<>(ymlFallback.get());
        merged.putAll(fromFragment);
        return merged;
    }

    /** 解析片段 defaults 段；结构非法抛异常，值须非空白。 */
    private Map<String, String> parse(ConfigFragment fragment) {
        Object raw = fragment.content() == null ? null : fragment.content().get("defaults");
        if (!(raw instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("model_routing 缺少 defaults 映射段");
        }
        Map<String, String> result = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (!(entry.getKey() instanceof String category) || !(entry.getValue() instanceof String value)
                    || value.isBlank()) {
                throw new IllegalArgumentException(
                        "model_routing defaults 段条目非法: " + entry.getKey() + "=" + entry.getValue());
            }
            result.put(category, value);
        }
        return result;
    }
}
