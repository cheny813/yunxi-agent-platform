package io.yunxi.runtime;

import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.AgentSpec;
import io.yunxi.definition.AgentSpecValidator;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.logging.Logger;
import jakarta.annotation.PostConstruct;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.core.io.support.ResourcePatternResolver;

/**
 * Agent 定义加载器（定义平面入口，启动期执行）。
 *
 * <p>扫描 classpath 下 agent-definitions 目录中的 *.yml 定义文件，经 {@link AgentSpecYamlReader}
 * 严格解析为 {@link AgentSpec}（定义平面唯一真相源），复用 {@link AgentSpecValidator} 做结构校验
 * （{@code identity.agentId} / {@code identity.name} 必填）。缺 {@code identity} 的游离文件
 * （多为临时/误放文件）跳过并记 WARN；其余解析或校验不通过的跳过并记严重日志，均不阻断其余定义加载。
 * 字段名拼错不再被静默忽略，而是解析失败并给出建议字段名（见 {@link AgentSpecYamlReader}）。
 *
 * <p><b>与配置中心的同步语义是「比对后覆盖」（compare-then-upsert），而非"已存在就跳过"</b>：
 * <ul>
 *   <li>发布包是这类定义（随发布包交付、含权限模板与工具白名单）的所有权方，代码是最终裁决方——
 *       内容不一致时必须覆盖，否则升级发布包后提示词 / 权限 / 工具边界的修改<b>静默不生效</b>
 *       （部署成功但行为没变，最难察觉的一类失效）；</li>
 *   <li>内容一致时零写入——多实例滚动重启若每个实例都发布一次全量快照，会反复触发配置中心监听与
 *       热加载，形成无意义的重建风暴。</li>
 * </ul>
 * 只在配置中心<b>缺失</b>该 agentId 时导入；存在但不属于发布包管辖的 agentId 一律不动
 * （自定义 Agent 走独立存储类别与 {@code custom.} 命名空间，发布包覆盖语义物理上触及不到）；
 * 同名冲突以发布包为准（见 {@code docs/guide/07-development.md}）。
 *
 * <p>加载后的定义存于 {@link ConfigCenter}（全平台统一 Agent 定义真相源，支持运行时热加载与多实例共享），
 * 由应用平面 {@code AgentProvisioner}（依赖本组件以确保先加载）在启动期桥接为运行时装配并注册进框架协议层 registry。</p>
 */
public class AgentDefinitionLoader {

    /** 日志器，记录定义扫描/解析成功与各类跳过原因。 */
    private static final Logger log = Logger.getLogger(AgentDefinitionLoader.class.getName());
    /** 定义文件扫描位置：classpath 下 agent-definitions 目录（含子目录）的全部 yml 文件。 */
    private static final String LOCATION = "classpath*:agent-definitions/**/*.yml";

    /** 配置中心，作为加载后定义的全平台真相源。 */
    private final ConfigCenter configCenter;
    /** AgentSpec 结构校验器，校验 identity.agentId / identity.name 必填。 */
    private final AgentSpecValidator specValidator;
    /** 定义解析/校验失败的处理口径：skip（默认，跳过并记严重日志）或 fail-fast（启动失败）。 */
    private final String parseFailureMode;
    /** 失败口径常量：跳过失败定义，平台照常启动。 */
    public static final String MODE_SKIP = "skip";
    /** 失败口径常量：任一解析/校验失败即阻断启动。 */
    public static final String MODE_FAIL_FAST = "fail-fast";

    /** 基于配置中心与定义校验器构造加载器，失败口径默认 skip（保持历史行为）。 */
    public AgentDefinitionLoader(ConfigCenter configCenter, AgentSpecValidator specValidator) {
        this(configCenter, specValidator, MODE_SKIP);
    }

    /** 注入失败口径构造加载器；非 skip / fail-fast 的取值按 fail-fast 处理（fail-closed）。 */
    public AgentDefinitionLoader(ConfigCenter configCenter, AgentSpecValidator specValidator, String parseFailureMode) {
        this.configCenter = configCenter;
        this.specValidator = specValidator;
        this.parseFailureMode = parseFailureMode == null ? MODE_SKIP : parseFailureMode;
    }

    /** 启动期入口：扫描定义文件、严格解析与校验、全局唯一性门禁后同步到配置中心。 */
    @PostConstruct
    public void load() {
        ResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
        Resource[] resources;
        try {
            resources = resolver.getResources(LOCATION);
        } catch (IOException e) {
            onParseFailure("扫描 AgentSpec", e.getMessage());
            return;
        }
        List<AgentSpec> loaded = new ArrayList<>();
        for (Resource resource : resources) {
            String label = safeName(resource);
            try {
                AgentSpec spec = AgentSpecYamlReader.read(resource.getInputStream());
                // 游离文件兜底：缺 identity 的 yml 不是合法 AgentSpec（多为临时/误放的游离文件），
                // 跳过并记 WARN，区别于真正的结构校验失败（仍记 severe 且不阻断其余加载）。
                if (spec.identity() == null) {
                    log.warning("跳过游离 AgentSpec（缺少 identity，疑似非 AgentSpec 文件）: " + label);
                    continue;
                }
                AgentSpec.ValidationResult result = specValidator.validate(spec);
                if (!result.valid()) {
                    onParseFailure("跳过 AgentSpec " + label, String.join("; ", result.errors()));
                    continue;
                }
                loaded.add(spec);
            } catch (Exception e) {
                onParseFailure("解析 AgentSpec 失败 " + label, e.getMessage());
            }
        }
        // 全局唯一性先于任何写入校验：避免"边加载边写"时校验失败导致配置中心被部分污染。
        assertGloballyUnique(loaded);
        for (AgentSpec spec : loaded) {
            syncToConfigCenter(spec);
        }
    }

    /**
     * 按配置的失败口径处理解析/校验失败：skip 记严重日志并继续，fail-fast 抛异常阻断启动。
     * 未知口径按 fail-fast 处理（fail-closed），避免配置拼写错误静默降级为跳过。
     */
    private void onParseFailure(String label, String detail) {
        String message = label + ": " + detail;
        if (MODE_SKIP.equals(parseFailureMode)) {
            log.severe(message);
            return;
        }
        throw new IllegalStateException("AgentSpec 定义加载失败（parse-failure-mode=" + parseFailureMode + "）: " + message);
    }

    /**
     * 启动期全局唯一性门禁：agentId 与 agentName 都必须全平台唯一。
     *
     * <p>这是租户隔离链的前置契约——限流 key 用 agentName、调度 field 用 agentId、
     * 审计轨迹按 agentId 归属；若两者可重复，跨租户资源会互相覆盖或互扰。定义平面本就是全平台
     * 统一真相源（{@link ConfigCenter} 持有全量定义），故唯一性是平台级不变量，fail-closed。
     *
     * @throws IllegalStateException 存在重复 agentId 或 agentName 时
     */
    public static void assertGloballyUnique(Collection<AgentSpec> specs) {
        Set<String> ids = new HashSet<>();
        Set<String> names = new HashSet<>();
        for (AgentSpec spec : specs) {
            String id = spec.identity().agentId();
            String name = spec.identity().name();
            if (!ids.add(id)) {
                throw new IllegalStateException(
                        "重复的 agentId: " + id + "（全平台必须唯一，否则按 agentId 寻址的缓存/调度/审计会串写）");
            }
            if (!names.add(name)) {
                throw new IllegalStateException(
                        "重复的 agentName: " + name + "（全平台必须唯一，否则按 agentName 的限流/熔断会跨租户互扰）");
            }
        }
    }

    /**
     * 返回配置中心已登记的全部 AgentSpec（定义平面运行时真相源）。
     *
     * <p>两个来源合并：发布包定义（{@code agent_spec} 类别）与自定义 Agent（仅 PUBLISHED
     * 状态进入装配）。自定义定义读取失败时 fail-open：记 WARN 后只返回发布包部分——
     * 自定义定义不可用不得拖垮发布包 Agent 的装配。</p>
     */
    public Collection<AgentSpec> loadAllSpecs() {
        Collection<AgentSpec> published = configCenter.listAgentSpecs();
        List<AgentSpec> all = new ArrayList<>(published);
        try {
            for (io.yunxi.definition.Tenant tenant : configCenter.listTenants()) {
                for (io.yunxi.definition.CustomAgentDefinition custom
                        : configCenter.listCustomAgents(tenant.tenantId())) {
                    if (custom.status() == io.yunxi.definition.CustomAgentDefinition.Status.PUBLISHED) {
                        all.add(custom.spec());
                    }
                }
            }
        } catch (RuntimeException e) {
            log.warning("读取自定义 Agent 定义失败，fail-open 仅装配发布包定义: " + e.getMessage());
        }
        return List.copyOf(all);
    }

    /**
     * 按 agentId 精确读取单个 AgentSpec（定义平面运行时真相源）。
     * 供跨实例事件驱动的单 Agent 重建使用：只重布目标 Agent，不做全量 loadAllSpecs。
     * 先查发布包定义（裸名），再查自定义定义（{@code custom.} 命名空间，仅 PUBLISHED）。
     *
     * @return 存在的定义；不存在返回 Optional.empty()
     */
    public java.util.Optional<AgentSpec> loadSpec(String agentId) {
        if (agentId == null || agentId.isBlank()) {
            return java.util.Optional.empty();
        }
        if (configCenter.containsAgentSpec(agentId)) {
            return java.util.Optional.of(configCenter.getAgentSpec(agentId));
        }
        return configCenter.findCustomAgent(agentId)
                .filter(d -> d.status() == io.yunxi.definition.CustomAgentDefinition.Status.PUBLISHED)
                .map(io.yunxi.definition.CustomAgentDefinition::spec);
    }

    /**
     * 把一份发布时定义同步到配置中心：缺失则导入，内容有差异则覆盖，内容一致则零写入。
     *
     * <p>比对用 {@link AgentSpec} 的结构相等（全字段逐层值比较），只影响该 agentId，不做整表重写。
     * 覆盖属预期行为（发布包是所有权方），因此记 info 而非 warn；但措辞明确写出"代码为准"，
     * 运维若曾在配置中心手改过该定义，可从日志看出改动被回滚的原因。
     */
    private void syncToConfigCenter(AgentSpec spec) {
        String agentId = spec.identity().agentId();
        if (!configCenter.containsAgentSpec(agentId)) {
            configCenter.registerAgentSpec(spec);
            log.info("已导入发布时定义到配置中心: " + agentId);
            return;
        }
        if (spec.equals(configCenter.getAgentSpec(agentId))) {
            log.fine("发布时定义与配置中心内容一致，跳过写入: " + agentId);
            return;
        }
        configCenter.registerAgentSpec(spec);
        log.info("发布时定义已变更，按发布包覆盖配置中心同名定义（以代码为准）: " + agentId);
    }

    /** 取资源的安全显示名：优先文件名，取不到时退回资源描述，仅用于日志。 */
    private static String safeName(Resource resource) {
        try {
            String filename = resource.getFilename();
            return filename != null ? filename : resource.getDescription();
        } catch (Exception e) {
            return resource.getDescription();
        }
    }
}
