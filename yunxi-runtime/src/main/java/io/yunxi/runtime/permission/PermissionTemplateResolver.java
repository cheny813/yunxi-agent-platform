package io.yunxi.runtime.permission;

import io.agentscope.core.permission.PermissionBehavior;
import io.agentscope.core.permission.PermissionContextState;
import io.agentscope.core.permission.PermissionMode;
import io.agentscope.core.permission.PermissionRule;
import io.yunxi.definition.AgentPermissionRule;
import io.yunxi.definition.AgentPermissionRuleset;
import io.yunxi.definition.AgentSpec;
import io.yunxi.definition.PermissionRuleBehavior;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * HITL 权限配置 → AgentScope-Java {@link PermissionContextState} 的纯翻译映射器。
 *
 * <p>本类落在产品平面，是可独立测试的纯函数：输入是产品语义配置
 * {@link AgentSpec.PermissionConfig}，输出是框架原生的 {@code PermissionContextState} 构建期模板。
 * 它不持有任何横切状态、不读写运行时会话、不引入静态单例快照，唯一职责是
 * 把「配置即数据」翻译为「框架即真相」。</p>
 *
 * <p>设计要点（产品平面对权限的收敛）：</p>
 * <ul>
 *   <li>权限模式由 {@link #resolve(AgentSpec.PermissionConfig)} 依据配置自动派生，不直接暴露给 Agent 定义；</li>
 *   <li>平台治理工具（todo_write / MUSE 元工具 / 框架 tool_search）在任何模式均放行，避免把治理链路误判为需人工确认；</li>
 *   <li>无人值守黑名单（BYPASS 模式）自动并入 {@code DEFAULT_DENIED_BASELINE}，使宿主代码执行工具
 *       {@code execute} 始终被 DENY，按安全方向收敛（纵深防御；主路径真兜底来自 toolkit 层物理剔除）。</li>
 *   <li>无人值守白名单（DONT_ASK 模式）下未显式放行的工具一律拒绝，故 {@code allowedTools: []}
 *       即「除 MCP 订阅与平台治理工具外全部拒绝」；无法判定意图的空壳配置同样按失败封闭处理。</li>
 * </ul>
 *
 * <p>与框架权限判定的对齐（框架六段式：deny → ask → 工具自检 → allow → bypass 兜底 → 默认 ASK）：</p>
 * <ul>
 *   <li>{@code DEFAULT} 模式 + 无规则 → 六段式兜底 ASK（触发 HITL 挂起等用户），故有人值守分支走 DEFAULT；</li>
 *   <li>{@code DONT_ASK} 模式 + 无规则 → 降级为 DENY（失败封闭，非「跳过直接执行」），故无人值守分支凡未显式
 *       ALLOW 的工具一律 DENY；</li>
 *   <li>{@code BYPASS} 模式 → 规则命中 DENY 后直接 ALLOW 兜底，故黑名单分支仅把列出的工具 DENY、其余放行。</li>
 * </ul>
 *
 * <p>职责边界：本解析器产出「构建期模板」，并负责把 HITL 裁决沉淀的长期规则账本
 * （ConfigCenter kind {@code permission_rule}，按 agentId 一份 {@link AgentPermissionRuleset}）
 * 合并进模板。合并语义与框架权限判定顺序对齐：</p>
 * <ul>
 *   <li>账本 ALLOW 只在 {@code DEFAULT}（有人值守）模式注入：注入前先在模板构建期跳过被它覆盖的
 *       toolGate ASK 条目——框架判定顺序 ask 先于 allow，仅追加 ALLOW 无法消除挂起；</li>
 *   <li>账本 DENY 在所有模式注入（框架判定顺序 deny 最优先）；</li>
 *   <li>非 DEFAULT 模式（DONT_ASK 白名单 / BYPASS 黑名单）忽略账本 ALLOW：白名单是唯一授权权威，
 *       陈旧裁决沉淀不得静默放行白名单外的工具，按失败封闭处理；</li>
 *   <li>规则追加复用框架原生 {@code withAddedRules}（按行为路由 + 等价规则去重），不自写合并逻辑。</li>
 * </ul>
 *
 * <p>HITL 确认后的运行时 {@code addRule} 回流（单次会话内的即时放行）与账本的写入端
 * （裁决沉淀 → ConfigCenter 持久化 → 热重建）不在本映射器范围。</p>
 */
public class PermissionTemplateResolver {

    /** 规则来源标记，标识该规则由 yunxi 产品平面注入。 */
    private static final String RULE_SOURCE = "yunxi-hitl";

    /** 无人值守黑名单（BYPASS 模式）兜底也禁止的工具基线：宿主代码执行有副作用，必须 DENY。 */
    private static final List<String> DEFAULT_DENIED_BASELINE = List.of("execute");

    /** 平台任务编排治理工具，任何模式放行。 */
    private static final String TODO_WRITE_TOOL = "todo_write";

    /** MUSE 自进化元工具，任何模式放行（仅当 muse 启用时由 SPI 注册，放行无害）。 */
    private static final List<String> MUSE_META_TOOLS =
            List.of("muse_skill_eval", "muse_skill_evolve", "muse_skill_prune");

    /** 框架原生动态工具发现工具，只读、不执行业务工具；仅当开关开启时注册，放行未注册的名字无害。 */
    private static final String TOOL_SEARCH_TOOL = "tool_search";

    /**
     * 入口：依据产品语义配置派生 {@link PermissionMode} 并构建权限上下文模板。
     * null 配置视为「无人值守兜底」（DONT_ASK + 平台放行，其余工具一律拒绝）。
     */
    public PermissionContextState resolve(AgentSpec.PermissionConfig permission) {
        return resolve(permission, List.of());
    }

    /**
     * 带 MCP 工具名的入口：{@code mcpToolNames} 为本 Agent 实际订阅并装载的 MCP 工具，
     * 由 {@code mcp.servers} / 自动装载派生而来。订阅即授权——这些工具在所有权限模式下均注入 ALLOW，
     * 使 Agent 定义只需声明 MCP 订阅、无需在 allowedTools 里重复列 MCP 工具（装载与放行统一为单一来源）。
     *
     * <p>分支判定看的是字段<b>是否被声明</b>（非 null），而不是列表是否非空：{@code allowedTools: []}
     * 与「不写 allowedTools」是两种意图。前者表示「除 MCP 订阅与平台治理工具外一律拒绝」（纯 MCP 型 Agent
     * 的常态），后者表示「改用黑名单」。曾按 {@code !isEmpty()} 判定，使 {@code allowedTools: []}
     * 掉进黑名单分支，实际行为与写作者的意图正好相反。
     *
     * <p>三个清单都没声明（空壳）时按失败封闭处理：DONT_ASK 下未显式放行的工具一律拒绝，
     * 而不是退化成 BYPASS 的「只禁 execute、其余全放行」。定义期校验已拒绝该形态，此处是第二道防线。
     */
    /**
     * 带 MCP 工具名的入口：模式派生与规则注入的唯一分发逻辑在
     * {@link #resolve(AgentSpec.PermissionConfig, List, AgentPermissionRuleset)}，
     * 本入口委托三参入口传 null 规则集（无账本合并）——两份分发逻辑曾各自漂移的风险不再存在。
     */
    public PermissionContextState resolve(AgentSpec.PermissionConfig permission, List<String> mcpToolNames) {
        return resolve(permission, mcpToolNames, null);
    }

    /**
     * 带 MCP 工具名与长期规则账本的入口（模式派生的唯一分发点）。
     *
     * <p>分支判定看的是字段<b>是否被声明</b>（非 null），而不是列表是否非空：{@code allowedTools: []}
     * 与「不写 allowedTools」是两种意图。前者表示「除 MCP 订阅与平台治理工具外一律拒绝」（纯 MCP 型 Agent
     * 的常态），后者表示「改用黑名单」。曾按 {@code !isEmpty()} 判定，使 {@code allowedTools: []}
     * 掉进黑名单分支，实际行为与写作者的意图正好相反。三个清单都没声明（空壳）时按失败封闭处理：
     * DONT_ASK 下未显式放行的工具一律拒绝，而不是退化成 BYPASS 的「只禁 execute、其余全放行」；
     * 定义期校验已拒绝该形态，此处是第二道防线。</p>
     *
     * <p>合并语义见类 javadoc：账本 ALLOW 仅 DEFAULT 模式生效（且构建期抑制被覆盖的模板 ASK 条目），
     * 账本 DENY 全模式生效，非 DEFAULT 模式忽略账本 ALLOW（失败封闭）。
     * {@code ruleset} 为 null 或空集时账本合并为零操作，行为与不带账本完全一致。</p>
     */
    public PermissionContextState resolve(
            AgentSpec.PermissionConfig permission, List<String> mcpToolNames, AgentPermissionRuleset ruleset) {
        List<AgentPermissionRule> ledger = ruleset == null ? List.of() : ruleset.rules();
        if (permission == null) {
            return applyLedger(unattendedContext(mcpToolNames), ledger, false);
        }
        if (permission.hasAskTools()) {
            PermissionContextState template = build(
                    suppressAskCoveredByLedger(permission, ledgerAllowTools(ledger)),
                    PermissionMode.DEFAULT, mcpToolNames);
            return applyLedger(template, ledger, true);
        }
        if (permission.allowedTools() != null) {
            return applyLedger(unattendedContext(permission.allowedTools(), mcpToolNames), ledger, false);
        }
        if (permission.deniedTools() != null) {
            return applyLedger(blacklistContext(permission.deniedTools(), mcpToolNames), ledger, false);
        }
        return applyLedger(unattendedContext(mcpToolNames), ledger, false);
    }

    /** 账本中行为为 ALLOW 的工具名集合。 */
    private Set<String> ledgerAllowTools(List<AgentPermissionRule> ledger) {
        Set<String> tools = new HashSet<>();
        for (AgentPermissionRule rule : ledger) {
            if (rule.behavior() == PermissionRuleBehavior.ALLOW) {
                tools.add(rule.toolName());
            }
        }
        return tools;
    }

    /**
     * 返回 toolGate.tools 剔除账本 ALLOW 覆盖工具后的配置副本。
     * 框架判定顺序 ask 先于 allow，被账本放行的工具若保留模板 ASK 条目将永远挂起，
     * 故必须在模板构建期剔除；其余声明（reasoningReview / allowedTools / deniedTools）原样保留。
     */
    private AgentSpec.PermissionConfig suppressAskCoveredByLedger(
            AgentSpec.PermissionConfig permission, Set<String> ledgerAllowTools) {
        if (ledgerAllowTools.isEmpty()
                || permission.toolGate() == null
                || permission.toolGate().tools() == null) {
            return permission;
        }
        List<String> filtered = new ArrayList<>();
        for (String tool : permission.toolGate().tools()) {
            if (!ledgerAllowTools.contains(tool)) {
                filtered.add(tool);
            }
        }
        return new AgentSpec.PermissionConfig(
                new AgentSpec.PermissionConfig.ToolGate(permission.toolGate().enabled(), filtered),
                permission.reasoningReview(),
                permission.allowedTools(),
                permission.deniedTools());
    }

    /**
     * 把账本规则翻译为框架规则并经 {@code withAddedRules} 追加进模板。
     * {@code includeAllow} 仅在 DEFAULT 模式为 true；DENY 恒注入。
     */
    private PermissionContextState applyLedger(
            PermissionContextState template, List<AgentPermissionRule> ledger, boolean includeAllow) {
        List<PermissionRule> rules = new ArrayList<>();
        for (AgentPermissionRule entry : ledger) {
            if (entry.behavior() == PermissionRuleBehavior.ALLOW) {
                if (includeAllow) {
                    rules.add(allowRule(entry.toolName()));
                }
            } else {
                rules.add(denyRule(entry.toolName()));
            }
        }
        return template.withAddedRules(rules);
    }

    /** 无人值守兜底：DONT_ASK + 平台治理工具放行 + MCP 订阅工具放行。 */
    private PermissionContextState unattendedContext(List<String> mcpToolNames) {
        PermissionContextState.Builder builder = PermissionContextState.builder()
                .mode(PermissionMode.DONT_ASK);
        addPlatformToolAllowRules(builder);
        addMcpAllowRules(builder, mcpToolNames);
        return builder.build();
    }

    /** 无人值守白名单：DONT_ASK + 平台放行 + 每个 allowedTool 与 MCP 订阅工具注入 ALLOW。 */
    private PermissionContextState unattendedContext(List<String> allowedTools, List<String> mcpToolNames) {
        PermissionContextState.Builder builder = PermissionContextState.builder()
                .mode(PermissionMode.DONT_ASK);
        addPlatformToolAllowRules(builder);
        for (String tool : allowedTools) {
            builder.addAllowRule(tool, allowRule(tool));
        }
        addMcpAllowRules(builder, mcpToolNames);
        return builder.build();
    }

    /**
     * 默认有人值守：DEFAULT 模式 + 平台放行 + MCP 订阅工具放行 + 三类工具规则。
     *
     * <p>有人值守下 allowedTools / deniedTools / toolGate.tools 语义并不冲突，因此三者<b>都要注入</b>：
     * 允许的免确认、禁止的硬拒、门控的走确认、其余按 DEFAULT 兜底为确认。曾只注入 ASK 规则，
     * 另外两个列表被整段丢弃——作者写了「放行 / 禁止」却毫无效果。
     */
    private PermissionContextState build(AgentSpec.PermissionConfig hitl, PermissionMode mode, List<String> mcpToolNames) {
        PermissionContextState.Builder builder = PermissionContextState.builder()
                .mode(mode);
        addPlatformToolAllowRules(builder);
        addMcpAllowRules(builder, mcpToolNames);
        if (mode != PermissionMode.DONT_ASK) {
            addDenyRules(builder, hitl.deniedTools());
            addAllowRules(builder, hitl.allowedTools());
            addAskRules(builder, hitl);
        }
        return builder.build();
    }

    /** 注入 DENY 规则：DEFAULT 模式下判定顺序为 deny → ask → allow，故它优先于同名的 ASK / ALLOW。 */
    private void addDenyRules(PermissionContextState.Builder builder, List<String> deniedTools) {
        if (deniedTools == null) {
            return;
        }
        for (String tool : deniedTools) {
            builder.addDenyRule(tool, denyRule(tool));
        }
    }

    /** 注入 ALLOW 规则：DEFAULT 模式下让显式允许的工具免于逐次确认。 */
    private void addAllowRules(PermissionContextState.Builder builder, List<String> allowedTools) {
        if (allowedTools == null) {
            return;
        }
        for (String tool : allowedTools) {
            builder.addAllowRule(tool, allowRule(tool));
        }
    }

    /**
     * 无人值守黑名单：BYPASS + 平台放行 + todo_write 放行 +
     * 合并 deniedTools∪DEFAULT_DENIED_BASELINE 注入 DENY（判定优先级最高，execute 永远 DENY）。
     * MCP 订阅工具仍注入 ALLOW（订阅即授权，优先于黑名单的通用 DENY，但不优先于显式列出的 deniedTools）。
     */
    private PermissionContextState blacklistContext(List<String> deniedTools, List<String> mcpToolNames) {
        PermissionContextState.Builder builder = PermissionContextState.builder()
                .mode(PermissionMode.BYPASS);
        addPlatformToolAllowRules(builder);
        addMcpAllowRules(builder, mcpToolNames);
        List<String> allDenied = new ArrayList<>(DEFAULT_DENIED_BASELINE);
        if (deniedTools != null) {
            allDenied.addAll(deniedTools);
        }
        for (String tool : allDenied) {
            builder.addDenyRule(tool, denyRule(tool));
        }
        return builder.build();
    }

    /** MCP 订阅工具放行：订阅即授权，在所有权限模式下注入 ALLOW。 */
    private void addMcpAllowRules(PermissionContextState.Builder builder, List<String> mcpToolNames) {
        for (String tool : mcpToolNames) {
            builder.addAllowRule(tool, allowRule(tool));
        }
    }

    /** 平台治理工具（todo_write + MUSE 元工具 + 框架 tool_search）在任何模式均注入 ALLOW。 */
    private void addPlatformToolAllowRules(PermissionContextState.Builder builder) {
        builder.addAllowRule(TODO_WRITE_TOOL, allowRule(TODO_WRITE_TOOL));
        for (String museTool : MUSE_META_TOOLS) {
            builder.addAllowRule(museTool, allowRule(museTool));
        }
        builder.addAllowRule(TOOL_SEARCH_TOOL, allowRule(TOOL_SEARCH_TOOL));
    }

    /** 注入 ASK 规则：toolGate.tools 中列出的工具在调用前挂起向用户确认。 */
    private void addAskRules(PermissionContextState.Builder builder, AgentSpec.PermissionConfig hitl) {
        if (hitl.toolGate() != null && hitl.toolGate().tools() != null) {
            for (String tool : hitl.toolGate().tools()) {
                builder.addAskRule(tool, askRule(tool));
            }
        }
    }

    /** 构造一条 ALLOW 行为、来源标记为 yunxi-hitl 的权限规则。 */
    private PermissionRule allowRule(String tool) {
        return new PermissionRule(tool, null, PermissionBehavior.ALLOW, RULE_SOURCE);
    }

    /** 构造一条 DENY 行为、来源标记为 yunxi-hitl 的权限规则。 */
    private PermissionRule denyRule(String tool) {
        return new PermissionRule(tool, null, PermissionBehavior.DENY, RULE_SOURCE);
    }

    /** 构造一条 ASK 行为、来源标记为 yunxi-hitl 的权限规则。 */
    private PermissionRule askRule(String tool) {
        return new PermissionRule(tool, null, PermissionBehavior.ASK, RULE_SOURCE);
    }
}
