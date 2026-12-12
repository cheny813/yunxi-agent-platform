package io.yunxi.runtime;

import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.AgentSpec;
import io.yunxi.definition.AgentSpecValidator;
import io.yunxi.definition.CapabilityFragment;
import io.yunxi.definition.CapabilityFragmentRef;
import io.yunxi.definition.RuntimeAgentCompilation;
import io.yunxi.definition.RuntimeAgentDefinition;
import io.yunxi.definition.RuntimeAgentVersion;
import io.yunxi.observability.AuditEvent;
import io.yunxi.observability.AuditSink;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 在线创建 Agent 管线：模板派生 → 发布门禁 → 版本化 → 回滚 → 摘除。
 *
 * <p>定位（定义平面的运行期写入通道）：发布包定义（classpath 种子，经加载器「比对后覆盖」写入
 * 配置中心）是定义的主通道；本管线是在线创建的受控副通道，只服务「管理员从模板派生」场景。
 * 两通道在配置中心分属不同存储类别（发布包 {@code agent_spec} / 在线 {@code runtime_agent}），
 * 且在线 agentId 强制 {@code runtime:<tenantId>.<localName>} 命名空间——发布包加载器的覆盖
 * 语义物理上不可能触及在线定义，无需额外的来源判断兜底。</p>
 *
 * <p>安全不变量（任何派生与发布都必须满足，违反即 fail-closed 拒绝）：</p>
 * <ol>
 *   <li>权限模板继承：能力段（permission / toolkit / mcp / sandbox / state / subagents 等）
 *       全部原样继承模板，派生请求不接受能力段的任何 override——结构上不可扩权；</li>
 *   <li>技能子集仅可裁剪：仅当模板为 WHITELIST 模式时允许在模板集合内裁剪，越出即拒
 *       （黑名单 / 全开模式无法表达子集语义，裁剪请求一律拒绝）；</li>
 *   <li>MCP 订阅只引用已注册服务：派生期与发布门禁各查一次（服务可能在派生后被注销）；</li>
 *   <li>execute 放行须绑定真实沙箱：权限允许 execute 而无 sandbox 声明的派生被拒绝；</li>
 *   <li>管线启动须共享存储 + 审计齐备：本地 / 内存写入会跨实例分叉，缺一构造即 fail-fast。</li>
 * </ol>
 *
 * <p>版本化（轻量，不接灰度引擎）：发布固化一条不可变历史行（head + 历史分属不同存储类别）；
 * 回滚 = 把历史行的定义回写到 head 并广播失效，历史只追加、不改写。灰度分发复用
 * 租户 → Agent 分配（在线定义不进入分配即对租户不可见，进入即放量），不另造灰度名单。</p>
 */
public final class RuntimeAgentCatalog {

    /** 审计事件类型：在线定义派生（草稿创建）。 */
    public static final String AUDIT_CREATED = "runtime_agent.created";
    /** 审计事件类型：在线定义发布（门禁通过、版本固化）。 */
    public static final String AUDIT_PUBLISHED = "runtime_agent.published";
    /** 审计事件类型：在线定义回滚。 */
    public static final String AUDIT_ROLLED_BACK = "runtime_agent.rolled_back";
    /** 审计事件类型：在线定义摘除。 */
    public static final String AUDIT_REMOVED = "runtime_agent.removed";

    /** execute 放行校验使用的工具名。 */
    private static final String EXECUTE_TOOL = "execute";

    /**
     * 在线命名空间身份段的字符集约束：tenantId 不得含点（点为命名空间分隔符）；
     * localName 允许点但不得越出框架 AgentBase.normalizeAgentId 的字符集要求。
     * 满足两者即保证 {@code runtimeAgentId} 结果整体可充当框架 agentId。
     */
    private static final java.util.regex.Pattern TENANT_ID_PATTERN =
            java.util.regex.Pattern.compile("[A-Za-z0-9_-]+");
    private static final java.util.regex.Pattern LOCAL_NAME_PATTERN =
            java.util.regex.Pattern.compile("[A-Za-z0-9._-]+");

    /** 日志器，记录在线定义的派生/发布/回滚/摘除操作。 */
    private static final Logger log = LoggerFactory.getLogger(RuntimeAgentCatalog.class);

    /** 配置中心，作为定义与版本的存储真相源。 */
    private final ConfigCenter configCenter;
    /** AgentSpec 校验器，在安全不变量校验中执行结构校验。 */
    private final AgentSpecValidator validator;
    /** 已注册 MCP 服务名供给器，动态求值以供发布门禁取当时值。 */
    private final Supplier<Set<String>> registeredMcpServers;
    /** 审计事件接收器，记录在线定义各操作痕迹。 */
    private final AuditSink auditSink;
    /** 确定性能力编译器：纯函数，管线内共用单一实例。 */
    private final CapabilityFragmentCompiler compiler = new CapabilityFragmentCompiler();

    /**
     * 构造管线。共享存储与审计缺一即抛 {@link IllegalStateException}（不变量 5，fail-fast）。
     *
     * @param registeredMcpServers 已注册 MCP 服务名供给器（动态求值，发布门禁取当时值）
     */
    public RuntimeAgentCatalog(
            ConfigCenter configCenter,
            AgentSpecValidator validator,
            Supplier<Set<String>> registeredMcpServers,
            AuditSink auditSink) {
        if (configCenter == null || validator == null || registeredMcpServers == null) {
            throw new IllegalArgumentException("configCenter / validator / mcpServers 供给器均不得为 null");
        }
        if (!configCenter.isSharedAcrossInstances()) {
            throw new IllegalStateException(
                    "在线创建 Agent 管线要求共享存储后端（isSharedAcrossInstances()=true），"
                            + "本地写入会跨实例分叉");
        }
        if (auditSink == null) {
            throw new IllegalStateException("在线创建 Agent 管线要求审计 Sink，缺一不得启动");
        }
        this.configCenter = configCenter;
        this.validator = validator;
        this.registeredMcpServers = registeredMcpServers;
        this.auditSink = auditSink;
    }

    /** 模板派生请求。能力段不在其中（全部继承模板）；skills 为可选的技能白名单裁剪。 */
    public record DeriveRequest(
            /** 作为来源的发布包模板 agentId，必须为发布包定义而非在线定义。 */
            String templateAgentId,
            /** 目标租户标识，参与生成 runtime 命名空间下的 agentId。 */
            String tenantId,
            /** 租户内唯一名称，与 tenantId 共同确定 agentId。 */
            String localName,
            /** 覆盖模板的展示名，为空白时继承模板原名。 */
            String displayName,
            /** 覆盖模板的职责描述，为空白时继承模板原描述。 */
            String description,
            /** 可选的技能白名单裁剪列表，仅允许在模板白名单内取值；null 表示不裁剪。 */
            List<String> skills,
            /** 已审核能力片段引用；编译器按模板 + 片段 + 技能裁剪生成最终定义。 */
            List<CapabilityFragmentRef> fragmentRefs,
            /** 创建者标识，写入定义与审计痕迹。 */
            String createdBy) {
    }

    /**
     * 从发布包模板派生一条在线定义（DRAFT）。
     *
     * <p>身份段（展示名 / 职责描述 / agentId 命名空间）取请求值，能力段全部原样继承模板；
     * 技能裁剪仅接受模板白名单内的子集。违反任何安全不变量即拒绝，不产生任何写入。</p>
     */
    public RuntimeAgentDefinition derive(DeriveRequest request) {
        Objects.requireNonNull(request, "request");
        String agentId = RuntimeAgentDefinition.runtimeAgentId(request.tenantId(), request.localName());
        if (request.templateAgentId() == null || request.templateAgentId().isBlank()
                || request.tenantId() == null || request.tenantId().isBlank()
                || request.localName() == null || request.localName().isBlank()
                || request.createdBy() == null || request.createdBy().isBlank()) {
            throw new IllegalArgumentException("派生请求的模板 / 租户 / localName / 创建者均不得为空白");
        }
        if (!TENANT_ID_PATTERN.matcher(request.tenantId()).matches()) {
            throw new IllegalArgumentException(
                    "tenantId 仅允许字母/数字/下划线/连字符（不得含命名空间分隔符点）: " + request.tenantId());
        }
        if (!LOCAL_NAME_PATTERN.matcher(request.localName()).matches()) {
            throw new IllegalArgumentException(
                    "localName 仅允许字母/数字/点/下划线/连字符: " + request.localName());
        }
        if (RuntimeAgentDefinition.isRuntimeAgentId(request.templateAgentId())) {
            throw new IllegalArgumentException("模板必须是发布包定义，不得以在线定义为模板: "
                    + request.templateAgentId());
        }
        if (configCenter.findRuntimeAgent(agentId).isPresent()) {
            throw new IllegalArgumentException("在线定义已存在，同租户 localName 不得重复: " + agentId);
        }

        CompilationResult compiled = compile(request.templateAgentId(), agentId, request.tenantId(),
                request.displayName(), request.description(), request.skills(), request.fragmentRefs());

        checkInvariants(compiled.spec(), "派生");
        RuntimeAgentDefinition draft = new RuntimeAgentDefinition(
                agentId,
                compiled.spec(),
                RuntimeAgentDefinition.Status.DRAFT,
                RuntimeAgentDefinition.Source.ONLINE_CREATED,
                request.createdBy(),
                request.tenantId(),
                0,
                Instant.now().toString(),
                Instant.now().toString(),
                compiled.metadata());
        configCenter.registerRuntimeAgent(draft);
        audit(request.createdBy(), AUDIT_CREATED, agentId, Map.ofEntries(
                Map.entry("templateAgentId", request.templateAgentId()),
                Map.entry("tenantId", request.tenantId())));
        log.info("[在线定义] 已从模板派生草稿: agentId={} template={}",
                agentId, request.templateAgentId());
        return draft;
    }

    /**
     * 发布门禁 + 版本固化：DRAFT → PUBLISHED，版本号置 1，追加一条不可变历史行。
     *
     * <p>门禁在发布时重跑全部安全不变量（派生之后环境可能变化，如 MCP 服务被注销），
     * 拒绝不改变 head 状态。发布成功经配置中心广播失效，本实例的即时生效由管理端调用
     * 单 Agent 精确重建完成。</p>
     */
    public RuntimeAgentDefinition publish(String agentId, String operator, String note) {
        RuntimeAgentDefinition head = requireHead(agentId);
        if (head.status() != RuntimeAgentDefinition.Status.DRAFT) {
            throw new IllegalArgumentException("仅 DRAFT 状态可发布，当前状态: " + head.status());
        }
        verifyCompilation(agentId, head.tenantId(), head.spec(), head.compilation(), "发布门禁");

        RuntimeAgentDefinition published = new RuntimeAgentDefinition(
                head.agentId(),
                head.spec(),
                RuntimeAgentDefinition.Status.PUBLISHED,
                head.source(),
                head.createdBy(),
                head.tenantId(),
                1,
                head.createdAt(),
                Instant.now().toString(),
                head.compilation());
        configCenter.registerRuntimeAgentVersion(new RuntimeAgentVersion(
                agentId, 1, head.spec(), RuntimeAgentDefinition.Status.PUBLISHED,
                operator, Instant.now().toString(), note, head.compilation()));
        configCenter.registerRuntimeAgent(published);
        audit(operator, AUDIT_PUBLISHED, agentId, java.util.Map.of());
        log.info("[在线定义] 已发布: agentId={} version=1 operator={}", agentId, operator);
        return published;
    }

    /**
     * 回滚到指定历史版本：把历史行的定义回写到 head（版本号回写为该版本），历史行只追加不改写。
     */
    public RuntimeAgentDefinition rollback(String agentId, int version, String operator, String reason) {
        requireHead(agentId);
        RuntimeAgentVersion target = configCenter.listRuntimeAgentVersions(agentId).stream()
                .filter(v -> v.version() == version)
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException(
                        "回滚目标版本不存在: " + agentId + " v" + version));

        // 回滚与发布同门禁：定义发布后环境可能变化（如 MCP 服务注销），
        // 历史版本直接回写 head 不得绕过安全不变量。
        verifyCompilation(agentId, tenantIdOf(agentId), target.spec(), target.compilation(), "回滚门禁");

        RuntimeAgentDefinition restored = new RuntimeAgentDefinition(
                target.agentId(),
                target.spec(),
                RuntimeAgentDefinition.Status.PUBLISHED,
                RuntimeAgentDefinition.Source.ONLINE_CREATED,
                target.createdBy(),
                tenantIdOf(agentId),
                target.version(),
                target.createdAt(),
                Instant.now().toString(),
                target.compilation());
        configCenter.registerRuntimeAgent(restored);
        audit(operator, AUDIT_ROLLED_BACK, agentId,
                java.util.Map.of("version", version, "reason", reason == null ? "" : reason));
        log.info("[在线定义] 已回滚: agentId={} -> v{} operator={}", agentId, version, operator);
        return restored;
    }

    /** 摘除在线定义（head 与全部版本历史一并删除）；定义退役的显式动作，留审计痕迹。 */
    public void remove(String agentId, String operator) {
        requireHead(agentId);
        configCenter.removeRuntimeAgent(agentId);
        audit(operator, AUDIT_REMOVED, agentId, java.util.Map.of());
        log.info("[在线定义] 已摘除: agentId={} operator={}", agentId, operator);
    }

    /** 全部在线定义 head 行（管理端列表视图）。 */
    public List<RuntimeAgentDefinition> list() {
        return configCenter.listRuntimeAgents();
    }

    /** 指定在线定义的全部版本历史行（管理端视图，按版本号升序）。 */
    public List<RuntimeAgentVersion> listVersions(String agentId) {
        requireHead(agentId);
        return configCenter.listRuntimeAgentVersions(agentId);
    }

    // ---------------------------------------------------------------- 内部实现

    /** 编译结果：最终定义本体与随定义持久化的编译元数据。 */
    private record CompilationResult(AgentSpec spec, RuntimeAgentCompilation metadata) {
    }

    /** 从模板 + 片段引用 + 技能裁剪编译定义，并生成可复核的哈希与差异。 */
    private CompilationResult compile(String templateAgentId, String agentId, String tenantId,
            String displayName, String description, List<String> skills,
            List<CapabilityFragmentRef> fragmentRefs) {
        AgentSpec template = configCenter.getAgentSpec(templateAgentId);
        if (template == null) {
            throw new IllegalArgumentException("派生模板不存在: " + templateAgentId);
        }
        AgentSpec base = baseSpec(agentId, template, displayName, description);
        List<CapabilityFragment> fragments = resolveFragments(tenantId, fragmentRefs);
        CapabilityFragmentCompiler.CompiledAgentSpec compiled =
                compiler.compile(tenantId, base, fragments, skills);
        RuntimeAgentCompilation metadata = new RuntimeAgentCompilation(
                templateAgentId,
                fragmentRefs == null ? List.of() : List.copyOf(fragmentRefs),
                skills == null ? List.of() : List.copyOf(skills),
                compiled.capabilityHash(),
                compiled.capabilityDiff());
        return new CompilationResult(compiled.spec(), metadata);
    }

    /** 构建编译输入：身份段取请求值，能力段来自发布包模板。 */
    private static AgentSpec baseSpec(String agentId, AgentSpec template,
            String displayName, String description) {
        String name = blankToNull(displayName) == null ? template.identity().name() : displayName;
        String detail = blankToNull(description) == null
                ? template.identity().description() : description;
        return new AgentSpec(
                new AgentSpec.Identity(agentId, name, detail),
                template.skill(),
                template.mcp(),
                template.state(),
                template.permission(),
                template.toolkit(),
                template.subagents(),
                template.sandbox(),
                template.schedule(),
                template.plan(),
                template.intent(),
                template.a2ui(),
                template.generate());
    }

    /** 解析片段引用；引用只保存键，片段内容始终从配置中心的不可变版本中读取。 */
    private List<CapabilityFragment> resolveFragments(String tenantId,
            List<CapabilityFragmentRef> refs) {
        if (refs == null || refs.isEmpty()) {
            return List.of();
        }
        List<CapabilityFragment> resolved = new ArrayList<>();
        for (CapabilityFragmentRef ref : refs) {
            if (ref == null) {
                throw new IllegalArgumentException("能力片段引用不得为 null");
            }
            resolved.add(configCenter.findCapabilityFragment(tenantId, ref.fragmentId(), ref.version())
                    .orElseThrow(() -> new IllegalArgumentException("能力片段版本不存在: "
                            + tenantId + ":" + ref.fragmentId() + ":v" + ref.version())));
        }
        return resolved;
    }

    /** 发布/回滚门禁：按元数据重编译、比对哈希与差异，再重跑全部安全不变量。 */
    private void verifyCompilation(String agentId, String tenantId, AgentSpec spec,
            RuntimeAgentCompilation metadata, String phase) {
        if (metadata == null) {
            throw new IllegalArgumentException(phase + "被拒绝（缺少能力编译元数据）: " + agentId);
        }
        CompilationResult result = compile(metadata.templateAgentId(), agentId, tenantId,
                spec.identity().name(), spec.identity().description(),
                metadata.skillWhitelist(), metadata.fragmentRefs());
        if (!metadata.capabilityHash().equals(result.metadata().capabilityHash())
                || !metadata.capabilityDiff().equals(result.metadata().capabilityDiff())
                || !spec.equals(result.spec())) {
            throw new IllegalArgumentException(phase + "被拒绝（能力编译产物哈希不一致）: " + agentId);
        }
        checkInvariants(result.spec(), phase);
    }

    /** 安全不变量全量校验（派生与发布门禁共用）；任何一条违反即抛 IllegalArgumentException。 */
    private void checkInvariants(AgentSpec spec, String phase) {
        List<String> errors = new ArrayList<>();
        if (spec.permission() == null) {
            errors.add("权限模板（permission）必须显式声明");
        } else {
            List<String> allowed = spec.permission().allowedTools() == null
                    ? List.of() : spec.permission().allowedTools();
            List<String> denied = spec.permission().deniedTools() == null
                    ? List.of() : spec.permission().deniedTools();
            for (String tool : allowed) {
                if (denied.contains(tool)) {
                    errors.add("工具既在白名单又在黑名单（交叉拒绝）: " + tool);
                }
            }
        }
        if (spec.mcp() != null && spec.mcp().servers() != null) {
            Set<String> registered = registeredMcpServers.get();
            for (String server : spec.mcp().servers()) {
                if (registered == null || !registered.contains(server)) {
                    errors.add("MCP 订阅引用未注册服务: " + server);
                }
            }
        }
        if (executesAllowed(spec) && spec.sandbox() == null) {
            errors.add("execute 放行而未绑定真实沙箱（sandbox 缺失）");
        }
        AgentSpec.ValidationResult result = validator.validate(spec);
        if (!result.valid()) {
            errors.addAll(result.errors());
        }
        if (!errors.isEmpty()) {
            throw new IllegalArgumentException(phase + "被拒绝（安全不变量校验未通过）: "
                    + String.join("; ", errors));
        }
    }

    /** 判定该定义是否放行 execute：白名单含 execute，或未用白名单且黑名单 / 工具箱均未拒绝 execute。 */
    private boolean executesAllowed(AgentSpec spec) {
        if (spec.permission() == null) {
            return false;
        }
        boolean whitelisted = spec.permission().allowedTools() != null
                && !spec.permission().allowedTools().isEmpty();
        if (whitelisted) {
            return spec.permission().allowedTools().contains(EXECUTE_TOOL);
        }
        boolean deniedByPermission = spec.permission().deniedTools() != null
                && spec.permission().deniedTools().contains(EXECUTE_TOOL);
        boolean deniedByToolkit = spec.toolkit() != null
                && spec.toolkit().deniedToolNames() != null
                && spec.toolkit().deniedToolNames().contains(EXECUTE_TOOL);
        return !deniedByPermission && !deniedByToolkit;
    }

    /** 读取在线定义 head 行；不存在时抛 IllegalArgumentException。 */
    private RuntimeAgentDefinition requireHead(String agentId) {
        return configCenter.findRuntimeAgent(agentId)
                .orElseThrow(() -> new IllegalArgumentException("在线定义不存在: " + agentId));
    }

    /** 从 runtime 命名空间 agentId 中反解出租户标识（解析逻辑单一真相源在 RuntimeAgentDefinition）。 */
    private String tenantIdOf(String agentId) {
        return RuntimeAgentDefinition.tenantIdOf(agentId);
    }

    /** 发出一条审计事件：在额外属性基础上补入 agentId 后交给 AuditSink。 */
    private void audit(String operator, String type, String agentId, java.util.Map<String, Object> extra) {
        java.util.Map<String, Object> payload = new java.util.LinkedHashMap<>(extra);
        payload.put("agentId", agentId);
        auditSink.emit(new AuditEvent(type, operator, Instant.now(), payload));
    }

    /** 把 null 或空白字符串归一为 null，其余原样返回。 */
    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
