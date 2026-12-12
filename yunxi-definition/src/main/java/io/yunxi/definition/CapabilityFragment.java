package io.yunxi.definition;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * 定义平面。在线 Agent 的可复用能力片段：按租户隔离、按版本不可变，一次只声明一种能力段。
 *
 * <p>片段不是完整 AgentSpec，也不能携带身份段。编译器从已审核片段版本中挑选能力段，
 * 在模板派生的 AgentSpec 上做确定性合并；片段写入配置中心后不得变更，升能力只能写新版本。</p>
 */
public record CapabilityFragment(
        /** 所属租户；编译器拒绝跨租户引用。 */
        String tenantId,
        /** 租户内稳定的片段标识。 */
        String fragmentId,
        /** 从 1 开始的版本号；同租户同标识同版本内容不可变。 */
        int version,
        /** 片段声明的能力类型，决定允许非空的能力段。 */
        Kind kind,
        /** 展示名称；缺省取 fragmentId。 */
        String displayName,
        /** 技能边界片段；仅 kind=SKILLS 时可非空。 */
        AgentSpec.SkillConfig skill,
        /** MCP 订阅片段；仅 kind=MCP 时可非空。 */
        AgentSpec.McpConfig mcp,
        /** 会话状态片段；仅 kind=STATE 时可非空。 */
        AgentSpec.StateConfig state,
        /** 工具权限片段；仅 kind=PERMISSION 时可非空。 */
        AgentSpec.PermissionConfig permission,
        /** 工具箱裁剪片段；仅 kind=TOOLKIT 时可非空。 */
        AgentSpec.ToolkitConfig toolkit,
        /** 子 Agent 片段；仅 kind=SUBAGENTS 时可非空。 */
        AgentSpec.SubagentsConfig subagents,
        /** 沙箱片段；仅 kind=SANDBOX 时可非空。 */
        AgentSpec.SandboxConfig sandbox,
        /** 调度片段；仅 kind=SCHEDULE 时可非空。 */
        AgentSpec.ScheduleConfig schedule,
        /** 任务清单片段；仅 kind=PLAN 时可非空。 */
        AgentSpec.PlanConfig plan,
        /** 意图短卡片片段；仅 kind=INTENT 时可非空。 */
        AgentSpec.IntentConfig intent,
        /** A2UI 开关片段；仅 kind=A2UI 时可非空。 */
        AgentSpec.A2uiConfig a2ui,
        /** 生成参数片段；仅 kind=GENERATE 时可非空。 */
        AgentSpec.GenerateConfig generate) {

    /** 租户与片段标识共用同一字符集，避免配置中心 itemId 分隔符歧义。 */
    private static final Pattern ID_PATTERN = Pattern.compile("[A-Za-z0-9_-]+");

    /** 片段能力类型；每种类型只承载一个 AgentSpec 能力段。 */
    public enum Kind {
        SKILLS,
        MCP,
        STATE,
        PERMISSION,
        TOOLKIT,
        SUBAGENTS,
        SANDBOX,
        SCHEDULE,
        PLAN,
        INTENT,
        A2UI,
        GENERATE
    }

    /** 校验身份与版本；展示名缺省回退为片段标识。 */
    public CapabilityFragment {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(fragmentId, "fragmentId");
        Objects.requireNonNull(kind, "kind");
        if (!ID_PATTERN.matcher(tenantId).matches()) {
            throw new IllegalArgumentException(" tenantId 仅允许字母/数字/下划线/连字符: " + tenantId);
        }
        if (!ID_PATTERN.matcher(fragmentId).matches()) {
            throw new IllegalArgumentException("fragmentId 仅允许字母/数字/下划线/连字符: " + fragmentId);
        }
        if (version < 1) {
            throw new IllegalArgumentException("version 必须从 1 开始: " + version);
        }
        displayName = displayName == null || displayName.isBlank() ? fragmentId : displayName;
    }

    /** 配置中心 itemId：租户 + 片段标识 + 版本，三者共同确定一条不可变记录。 */
    public String itemId() {
        return tenantId + ":" + fragmentId + ":v" + version;
    }

    /** 片段的稳定键（不含版本），用于列表聚合与最新版本查询。 */
    public String key() {
        return tenantId + ":" + fragmentId;
    }

    /** 创建技能边界片段。 */
    public static CapabilityFragment skills(String tenantId, String fragmentId, int version,
            AgentSpec.SkillConfig skill) {
        return new CapabilityFragment(tenantId, fragmentId, version, Kind.SKILLS, null,
                skill, null, null, null, null, null, null, null, null, null, null, null);
    }

    /** 创建 MCP 订阅片段。 */
    public static CapabilityFragment mcp(String tenantId, String fragmentId, int version,
            AgentSpec.McpConfig mcp) {
        return new CapabilityFragment(tenantId, fragmentId, version, Kind.MCP, null,
                null, mcp, null, null, null, null, null, null, null, null, null, null);
    }

    /** 创建会话状态片段。 */
    public static CapabilityFragment state(String tenantId, String fragmentId, int version,
            AgentSpec.StateConfig state) {
        return new CapabilityFragment(tenantId, fragmentId, version, Kind.STATE, null,
                null, null, state, null, null, null, null, null, null, null, null, null);
    }

    /** 创建工具权限片段。 */
    public static CapabilityFragment permission(String tenantId, String fragmentId, int version,
            AgentSpec.PermissionConfig permission) {
        return new CapabilityFragment(tenantId, fragmentId, version, Kind.PERMISSION, null,
                null, null, null, permission, null, null, null, null, null, null, null, null);
    }

    /** 创建工具箱裁剪片段。 */
    public static CapabilityFragment toolkit(String tenantId, String fragmentId, int version,
            AgentSpec.ToolkitConfig toolkit) {
        return new CapabilityFragment(tenantId, fragmentId, version, Kind.TOOLKIT, null,
                null, null, null, null, toolkit, null, null, null, null, null, null, null);
    }

    /** 创建子 Agent 片段。 */
    public static CapabilityFragment subagents(String tenantId, String fragmentId, int version,
            AgentSpec.SubagentsConfig subagents) {
        return new CapabilityFragment(tenantId, fragmentId, version, Kind.SUBAGENTS, null,
                null, null, null, null, null, subagents, null, null, null, null, null, null);
    }

    /** 创建沙箱片段。 */
    public static CapabilityFragment sandbox(String tenantId, String fragmentId, int version,
            AgentSpec.SandboxConfig sandbox) {
        return new CapabilityFragment(tenantId, fragmentId, version, Kind.SANDBOX, null,
                null, null, null, null, null, null, sandbox, null, null, null, null, null);
    }

    /** 创建调度片段。 */
    public static CapabilityFragment schedule(String tenantId, String fragmentId, int version,
            AgentSpec.ScheduleConfig schedule) {
        return new CapabilityFragment(tenantId, fragmentId, version, Kind.SCHEDULE, null,
                null, null, null, null, null, null, null, schedule, null, null, null, null);
    }

    /** 创建任务清单片段。 */
    public static CapabilityFragment plan(String tenantId, String fragmentId, int version,
            AgentSpec.PlanConfig plan) {
        return new CapabilityFragment(tenantId, fragmentId, version, Kind.PLAN, null,
                null, null, null, null, null, null, null, null, plan, null, null, null);
    }

    /** 创建意图短卡片片段。 */
    public static CapabilityFragment intent(String tenantId, String fragmentId, int version,
            AgentSpec.IntentConfig intent) {
        return new CapabilityFragment(tenantId, fragmentId, version, Kind.INTENT, null,
                null, null, null, null, null, null, null, null, null, intent, null, null);
    }

    /** 创建 A2UI 开关片段。 */
    public static CapabilityFragment a2ui(String tenantId, String fragmentId, int version,
            AgentSpec.A2uiConfig a2ui) {
        return new CapabilityFragment(tenantId, fragmentId, version, Kind.A2UI, null,
                null, null, null, null, null, null, null, null, null, null, a2ui, null);
    }

    /** 创建生成参数片段。 */
    public static CapabilityFragment generate(String tenantId, String fragmentId, int version,
            AgentSpec.GenerateConfig generate) {
        return new CapabilityFragment(tenantId, fragmentId, version, Kind.GENERATE, null,
                null, null, null, null, null, null, null, null, null, null, null, generate);
    }
}
