package io.yunxi.capability;

import java.util.HashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 能力层。模型目录配置（外部化到 {@code application.yml}，不再硬编码于代码）。
 *
 * <p>三层结构：
 * <ul>
 *     <li>{@code catalog}：命名模型清单（provider / model / apiKeyEnv / baseUrlEnv / type）；</li>
 *     <li>{@code routing}：agentId → 主模型 + 兜底；</li>
 *     <li>{@code defaults}：各用途分类的默认模型（llm / decision / embedding）。</li>
 * </ul>
 * catalog 条目按 {@code type} 区分 llm / decision / embedding 用途，{@code defaults} 按用途给出默认模型逻辑名；
 * 新增模型只需在此配置，无需改代码。</p>
 */
@ConfigurationProperties(prefix = "yunxi.models")
public class ModelProperties {

    /** 命名模型清单：key=逻辑名，value=模型元数据（provider / model / apiKeyEnv / baseUrlEnv / type 等）。 */
    private Map<String, ModelEntry> catalog = new HashMap<>();

    /** 静态路由表：key=agentId，value=主模型 + 兜底序列。 */
    private Map<String, AgentRoute> routing = new HashMap<>();

    /** 各用途分类的默认模型：key=用途（llm / decision / embedding），value=catalog 中的逻辑名。 */
    private Map<String, String> defaults = new HashMap<>();

    /** 拓扑豁免开关（yunxi.models.allow-local-llm，默认 false）：允许本地 provider 承载 llm 类模型（仅限离线演示场景）。 */
    private boolean allowLocalLlm = false;

    /** 被判定为"本地族"的 provider 集合（默认仅 ollama，保持历史行为）；llm 类模型不得由这些 provider 承载。 */
    private java.util.Set<String> localProviders = new java.util.HashSet<>(java.util.Set.of("ollama"));

    /** 获取命名模型清单。 */
    public Map<String, ModelEntry> getCatalog() {
        return catalog;
    }

    /** 设置命名模型清单。 */
    public void setCatalog(Map<String, ModelEntry> catalog) {
        this.catalog = catalog;
    }

    /** 获取 agentId → 主模型 + 兜底的静态路由表。 */
    public Map<String, AgentRoute> getRouting() {
        return routing;
    }

    /** 设置静态路由表。 */
    public void setRouting(Map<String, AgentRoute> routing) {
        this.routing = routing;
    }

    /** 获取各用途分类的默认模型映射。 */
    public Map<String, String> getDefaults() {
        return defaults;
    }

    /** 设置各用途分类的默认模型映射。 */
    public void setDefaults(Map<String, String> defaults) {
        this.defaults = defaults;
    }

    /** 获取拓扑豁免开关：true 表示允许本地 provider 承载 llm 类模型。 */
    public boolean isAllowLocalLlm() {
        return allowLocalLlm;
    }

    /** 设置拓扑豁免开关（默认 false，仅离线演示场景开启）。 */
    public void setAllowLocalLlm(boolean allowLocalLlm) {
        this.allowLocalLlm = allowLocalLlm;
    }

    /** 返回本地 provider 族集合（默认仅 ollama）。 */
    public java.util.Set<String> getLocalProviders() {
        return localProviders;
    }

    /** 设置本地 provider 族集合；null 视为空集（不判定任何 provider 为本地族）。 */
    public void setLocalProviders(java.util.Set<String> localProviders) {
        this.localProviders = localProviders == null ? new java.util.HashSet<>() : new java.util.HashSet<>(localProviders);
    }
}
