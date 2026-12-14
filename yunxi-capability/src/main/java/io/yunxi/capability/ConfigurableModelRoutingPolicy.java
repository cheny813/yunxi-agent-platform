package io.yunxi.capability;

import io.agentscope.core.agent.RuntimeContext;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 基于配置（catalog / defaults / routing）的模型路由策略。
 *
 * <p>两条路径：
 * <ul>
 *   <li>固定路由：agent 的 routing.primary 指向某个 catalog 逻辑名，构建期解析为框架模型 id。</li>
     *   <li>自动选型：routing.primary = {@value #AUTO}，每次调用由 {@link #resolveAuto(String, TaskSignals)}
     *       按任务信号从候选池动态选最便宜且满足能力的模型。</li>
 * </ul>
 */
public class ConfigurableModelRoutingPolicy implements ModelRoutingPolicy {

    /** 路由主模型设为该哨兵值表示启用自动选型（每次调用按任务信号动态选模型）。 */
    public static final String AUTO = "auto";

    /** 长文本分支阈值（估算 token）；超过则要求候选上下文窗口 >= 估算 token × 安全系数。 */
    static final int LONG_TEXT_THRESHOLD = 8000;
    /** 长文本安全系数：要求候选上下文窗口至少为估算 token 的该倍数。 */
    static final double LONG_TEXT_SAFETY = 1.5;

    /** 模型目录配置（catalog / defaults / routing），由配置绑定注入。 */
    private final ModelProperties properties;
    /** 自动选型精排器：规则式粗筛后可对候选二次排序；不干预时沿用规则式结果。 */
    private final FineRankingScorer fineRankingScorer;
    /** 租户绑定解析器（可选）：非 null 时 route() 内绑定优先，未绑定回落静态路由（零行为变化）。 */
    private final TenantModelResolver tenantModelResolver;
    /** defaults 提供者：管理端快照热更新时经此读当前值；缺省回落绑定配置。 */
    private final java.util.function.Supplier<Map<String, String>> defaultsSupplier;

    /** 以默认规则式精排器构造策略。 */
    public ConfigurableModelRoutingPolicy(ModelProperties properties) {
        this(properties, new RuleBasedFineRankingScorer(), null);
    }

    /** 注入模型配置与精排器构造策略（无租户绑定解析：行为与历史版本一致）。 */
    public ConfigurableModelRoutingPolicy(ModelProperties properties, FineRankingScorer fineRankingScorer) {
        this(properties, fineRankingScorer, null);
    }

    /** 注入模型配置、精排器与租户绑定解析器，并在构造期做启动快速失败校验（defaults 类型一致 + Auto 候选池非空 + llm 远程拓扑）。 */
    public ConfigurableModelRoutingPolicy(ModelProperties properties, FineRankingScorer fineRankingScorer,
            TenantModelResolver tenantModelResolver) {
        this(properties, fineRankingScorer, tenantModelResolver, properties::getDefaults);
    }

    /**
     * 注入模型配置、精排器、租户绑定解析器与 defaults 提供者，并在构造期做启动快速失败校验
     * （defaults 类型一致 + Auto 候选池非空 + llm 远程拓扑）。defaults 提供者供管理端快照热更新：
     * {@link #resolveAuto} 的最终兜底读当前值而非构造期绑定。
     */
    public ConfigurableModelRoutingPolicy(ModelProperties properties, FineRankingScorer fineRankingScorer,
            TenantModelResolver tenantModelResolver,
            java.util.function.Supplier<Map<String, String>> defaultsSupplier) {
        this.properties = properties;
        this.fineRankingScorer = fineRankingScorer;
        this.tenantModelResolver = tenantModelResolver;
        this.defaultsSupplier = java.util.Objects.requireNonNull(defaultsSupplier, "defaultsSupplier");
        validateDefaultsTypeConsistency();
        validateAutoCandidatePool();
        validateLlmRemoteTopology();
    }

    /**
     * 启动期快速失败：defaults 指向的目录项必须存在且 type 一致。
     * 对话/推理主模型（defaults.llm）必须指向真正的对话模型，本地 decision/embedding 不得用作 llm 默认。
     */
    private void validateDefaultsTypeConsistency() {
        for (Map.Entry<String, String> entry : properties.getDefaults().entrySet()) {
            String category = entry.getKey();
            String logicalName = entry.getValue();
            ModelEntry modelEntry = properties.getCatalog().get(logicalName);
            if (modelEntry == null) {
                throw new IllegalStateException(
                        "模型默认分类[" + category + "] 指向未定义的目录项[" + logicalName
                                + "]，请在 yunxi.models.catalog 中声明。");
            }
            if (!category.equals(modelEntry.getType())) {
                throw new IllegalStateException(
                        "模型默认分类[" + category + "] 要求 type=" + category + "，但目录项[" + logicalName
                                + "] 的 type=" + modelEntry.getType() + "；对话/推理主模型（defaults.llm）"
                                + "必须指向真正的对话模型，本地决策/矢量模型不得用作 llm 默认。");
            }
        }
    }

    /** 启动期快速失败：Auto 选型至少需要一个 type=llm 的候选模型。 */
    private void validateAutoCandidatePool() {
        boolean hasLlm = properties.getCatalog().values().stream()
                .anyMatch(e -> "llm".equals(e.getType()));
        if (!hasLlm) {
            throw new IllegalStateException(
                    "Auto 模型选择需要至少一个 type=llm 的候选模型，请先在 yunxi.models.catalog 声明对话模型。");
        }
    }

    /**
     * 启动期快速失败：llm 类模型一律远程（provider 不得属于本地族），本地只承载 decision / embedding。
     * 本地 provider 族由 {@code yunxi.models.local-providers} 配置（默认仅 ollama，保持历史行为）；
     * 离线演示等确有理由的场景用 yunxi.models.allow-local-llm: true 显式豁免（护栏 fail-closed 口径）。
     */
    private void validateLlmRemoteTopology() {
        if (properties.isAllowLocalLlm()) {
            return;
        }
        java.util.Set<String> localProviders = properties.getLocalProviders();
        for (Map.Entry<String, ModelEntry> e : properties.getCatalog().entrySet()) {
            if ("llm".equals(e.getValue().getType()) && localProviders.contains(e.getValue().getProvider())) {
                throw new IllegalStateException("模型目录[" + e.getKey() + "] 为本地 provider(" + e.getValue().getProvider()
                        + ") 的 llm 类模型，违反拓扑约定：llm 一律远程，本地只承载 decision / embedding。"
                        + "确有离线场景请显式设置 yunxi.models.allow-local-llm: true 豁免；"
                        + "接入新的本地 provider 族请配置 yunxi.models.local-providers。");
            }
        }
    }

    /**
     * 按 agentId 解析路由：primary=auto 或未声明路由时返回 auto=true 的空主模型结果（由逐调用模型路由中间件动态选型）；
     * 否则把逻辑名（含兜底）解析为框架 id；primary 为空时抛 IllegalStateException（fail-fast）。
     */
    @Override
    public RoutedModel route(String agentId, String intent, RuntimeContext ctx) {
        // 租户绑定优先：绑定租户整路由采用绑定模型（含自动选型路由）；未绑定/空租户/解析器
        // 缺位时逐层回落到既有 yml 静态路由语义（零行为变化）。解析只读内存快照。
        if (tenantModelResolver != null) {
            java.util.Optional<String> bound = tenantModelResolver.resolveBoundModelId();
            if (bound.isPresent()) {
                return new RoutedModel(bound.get(), List.of());
            }
        }
        AgentRoute agentRoute = properties.getRouting().get(agentId);
        if (agentRoute != null) {
            String primaryName = agentRoute.getPrimary();
            if (AUTO.equals(primaryName)) {
                // 自动选型：模型在请求期由逐调用模型路由中间件按任务信号动态选择（见 resolveAuto）。
                // primaryModelId 留空，AgentConfigurer 读到 auto=true 后取一个稳定候选作为构建期兜底。
                return new RoutedModel(null, List.of(), true);
            }
            if (primaryName == null) {
                throw new IllegalStateException(
                        "agent[" + agentId + "] 路由 primary 为空，请在 application.yml 的 yunxi.models.routing 中声明。");
            }
            List<String> fallbackIds = new ArrayList<>();
            if (agentRoute.getFallbacks() != null) {
                for (String fallbackName : agentRoute.getFallbacks()) {
                    fallbackIds.add(toFrameworkId(fallbackName));
                }
            }
            return new RoutedModel(toFrameworkId(primaryName), fallbackIds);
        }
        // 未显式声明路由的 agent：系统默认自动选型（整个系统所有 agent 动态选模型）。
        // defaults.llm 仅保留给 resolveAuto 候选池耗尽时的最终兜底，不再作为主模型回退。
        return new RoutedModel(null, List.of(), true);
    }

    /**
     * 自动选型：按任务信号从候选池（catalog 中 type=llm 的全部项）选出「能力满足 + 成本最低」的模型，
     * 返回带候选序列的 {@link RoutedModel}（auto=false）。能力过滤后为空时放宽到全部 llm，保证总有候选；
     * 仍为空则回退到 defaults.llm。
     */
    public RoutedModel resolveAuto(String agentId, TaskSignals signals) {
        List<String> candidates = new ArrayList<>();
        for (Map.Entry<String, ModelEntry> e : properties.getCatalog().entrySet()) {
            if ("llm".equals(e.getValue().getType()) && matches(signals, e.getValue())) {
                candidates.add(e.getKey());
            }
        }
        if (candidates.isEmpty()) {
            // 媒体 / 编码 / 长文本约束在池中无对应项时放宽（回退到全部 llm），避免无候选导致请求失败。
            for (Map.Entry<String, ModelEntry> e : properties.getCatalog().entrySet()) {
                if ("llm".equals(e.getValue().getType())) {
                    candidates.add(e.getKey());
                }
            }
        }
        if (candidates.isEmpty()) {
            return new RoutedModel(toFrameworkId(defaultsSupplier.get().get("llm")), List.of(), false);
        }
        candidates.sort(this::compareByCost);
        // 精排层（可选）：规则式之上用本地决策模型对候选二次排序；未启用或失败时沿用规则式结果。
        List<String> ranked = fineRankingScorer.rank(agentId, signals, candidates);
        if (ranked != null && !ranked.isEmpty()) {
            candidates = ranked;
        }
        String primary = toFrameworkId(candidates.get(0));
        List<String> fallbacks = candidates.subList(1, candidates.size()).stream()
                .map(this::toFrameworkId)
                .toList();
        return new RoutedModel(primary, fallbacks, false);
    }

    /** 候选是否满足任务信号的能力约束（媒体 / 工具密集 / 长文本）。 */
    private boolean matches(TaskSignals signals, ModelEntry entry) {
        List<String> strengths = entry.getStrengths() != null ? entry.getStrengths() : List.of();
        if (signals.mediaType() == TaskSignals.MediaType.VIDEO && !strengths.contains("video")) {
            return false;
        }
        if ((signals.mediaType() == TaskSignals.MediaType.IMAGE
                || signals.mediaType() == TaskSignals.MediaType.IMAGE_TEXT)
                && !strengths.contains("vision")) {
            return false;
        }
        if (signals.mediaType() == TaskSignals.MediaType.AUDIO && !strengths.contains("audio")) {
            return false;
        }
        if (signals.toolHeavy() && !strengths.contains("coding")) {
            return false;
        }
        if (signals.estimatedTokens() > LONG_TEXT_THRESHOLD) {
            int window = entry.getContextWindow() != null ? entry.getContextWindow() : 0;
            if (window > 0 && window < signals.estimatedTokens() * LONG_TEXT_SAFETY) {
                return false;
            }
        }
        return true;
    }

    /** 成本档升序；同档按上下文窗口降序（窗口越大越能兜底长文本）。 */
    private int compareByCost(String a, String b) {
        ModelEntry ea = properties.getCatalog().get(a);
        ModelEntry eb = properties.getCatalog().get(b);
        int r = Integer.compare(costRank(ea), costRank(eb));
        if (r != 0) {
            return r;
        }
        int wa = ea.getContextWindow() != null ? ea.getContextWindow() : 0;
        int wb = eb.getContextWindow() != null ? eb.getContextWindow() : 0;
        return Integer.compare(wb, wa);
    }

    /** 成本档排序权重：cheap=0、standard=1、premium=2，null/未知档按 standard=1 处理。 */
    private int costRank(ModelEntry e) {
        String t = e.getCostTier() != null ? e.getCostTier() : "standard";
        return switch (t) {
            case "cheap" -> 0;
            case "standard" -> 1;
            case "premium" -> 2;
            default -> 1;
        };
    }

    /** 把目录中的逻辑模型名解析为框架模型 id（provider:model）。 */
    public String toFrameworkId(String logicalName) {
        ModelEntry entry = properties.getCatalog().get(logicalName);
        if (entry == null || entry.getProvider() == null || entry.getModel() == null) {
            throw new IllegalStateException(
                    "模型目录未定义逻辑模型[" + logicalName + "]，请在 yunxi.models.catalog 中声明其 provider 与 model。");
        }
        return entry.getProvider() + ":" + entry.getModel();
    }
}
