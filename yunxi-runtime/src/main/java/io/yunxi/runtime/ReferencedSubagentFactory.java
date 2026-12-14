package io.yunxi.runtime;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.harness.agent.subagent.SubagentFactory;
import io.yunxi.definition.AgentSpec;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * 引用子 Agent 的构建工厂：按 canonical agentId 回读被引用 Agent 的 PUBLISHED spec，
 * 经平台唯一装配路径构建全新子实例。父 spec 不持有被引用 Agent 的能力副本——能力真相只在被引用
 * Agent 自己的定义里，每次 spawn 都重新解析，故被引用 Agent 更新 / 回滚后下一次委派即生效。
 */
public final class ReferencedSubagentFactory implements SubagentFactory {

    private final String refAgentId;
    /** 父 Agent 内委派用名（覆盖被引用 Agent 的原名，便于父侧区分同一被引用 Agent 的多个角色）。 */
    @SuppressWarnings("unused")
    private final String delegateName;
    /** 按 agentId 回读 PUBLISHED spec；不存在返回 empty。 */
    private final Function<String, Optional<AgentSpec>> publishedSpecResolver;
    /** 平台唯一装配路径：把被引用 spec + 父上下文装配为一个全新 Agent 实例。 */
    private final BiFunction<AgentSpec, RuntimeContext, Agent> agentFactory;
    /** 父 Agent 的有效 deny 工具集；子 Agent 不得越过它。 */
    private final List<String> parentEffectiveDeny;

    public ReferencedSubagentFactory(
            String refAgentId,
            String delegateName,
            Function<String, Optional<AgentSpec>> publishedSpecResolver,
            BiFunction<AgentSpec, RuntimeContext, Agent> agentFactory,
            List<String> parentEffectiveDeny) {
        this.refAgentId = Objects.requireNonNull(refAgentId, "refAgentId");
        this.delegateName = Objects.requireNonNull(delegateName, "delegateName");
        this.publishedSpecResolver = Objects.requireNonNull(publishedSpecResolver, "publishedSpecResolver");
        this.agentFactory = Objects.requireNonNull(agentFactory, "agentFactory");
        this.parentEffectiveDeny = parentEffectiveDeny == null ? List.of() : List.copyOf(parentEffectiveDeny);
    }

    @Override
    public Agent create(RuntimeContext parentRc) {
        AgentSpec referenced = publishedSpecResolver.apply(refAgentId)
                .orElseThrow(() -> new IllegalStateException(
                        "引用子 Agent " + refAgentId + "（委派名 " + delegateName
                                + "）不存在或不是 PUBLISHED，无法构建；请先发布该 Agent 或修正 subagents.refAgentId"));
        AgentSpec narrowed = narrowPermission(referenced);
        return agentFactory.apply(narrowed, parentRc != null ? parentRc : RuntimeContext.empty());
    }

    /** 用父有效 deny 收窄被引用 spec 的权限，生成交给装配路径的副本（不改真相源里的被引用定义）。 */
    private AgentSpec narrowPermission(AgentSpec referenced) {
        if (referenced.permission() == null || parentEffectiveDeny.isEmpty()) {
            return referenced;
        }
        List<String> narrowedAllow = effectiveAllowedTools(referenced);
        if (narrowedAllow.equals(referenced.permission().allowedTools())) {
            return referenced;
        }
        AgentSpec.PermissionConfig narrowedPermission = new AgentSpec.PermissionConfig(
                referenced.permission().toolGate(),
                referenced.permission().reasoningReview(),
                narrowedAllow,
                referenced.permission().deniedTools());
        return new AgentSpec(
                referenced.identity(), referenced.skill(), referenced.mcp(), referenced.state(),
                narrowedPermission, referenced.toolkit(), referenced.subagents(), referenced.sandbox(),
                referenced.schedule(), referenced.plan(), referenced.intent(), referenced.a2ui(),
                referenced.generate());
    }

    /**
     * 子 Agent 有效可放行工具：取被引用 spec 的白名单，再剔除父有效 deny 中的工具。
     *
     * <p>被引用 spec 未声明白名单（黑名单语义）时，返回空列表表示“不额外收窄白名单”，
     * 父 deny 由父权限上下文在委派链路上继续执行；有白名单时显式剔除父 deny，防止子 Agent 越过父边界。</p>
     */
    public List<String> effectiveAllowedTools(AgentSpec referenced) {
        List<String> childAllow = referenced.permission() == null
                || referenced.permission().allowedTools() == null
                ? List.of() : referenced.permission().allowedTools();
        if (childAllow.isEmpty()) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        for (String tool : childAllow) {
            if (!parentEffectiveDeny.contains(tool)) {
                result.add(tool);
            }
        }
        return List.copyOf(result);
    }

    /**
     * 父感知的 sessionId 派生：委派名 + 父 sessionId + 父 userId，隔离不同父会话 / 用户的子状态。
     *
     * <p>格式与框架内建声明工厂保持一致（{@code name@sessionId#userId}）：派生 id 会被框架
     * WorkspaceThreadJournalStore 拼进文件路径，冒号在 Windows 上非法（journal 打开即
     * InvalidPathException），任何成分不得引入路径分隔符或盘符。</p>
     */
    public static String deriveChildSessionId(String delegateName, RuntimeContext parentRc) {
        if (parentRc == null) {
            return delegateName;
        }
        String session = sanitizeIdentifier(parentRc.getSessionId());
        String user = sanitizeIdentifier(parentRc.getUserId());
        if (session == null && user == null) {
            return delegateName;
        }
        StringBuilder sb = new StringBuilder(delegateName);
        if (session != null) {
            sb.append('@').append(session);
        }
        if (user != null) {
            sb.append('#').append(user);
        }
        return sb.toString();
    }

    /** 与框架同口径的标识符净化：路径分隔符、空白与控制字符替换为下划线；空白结果按缺失处理。 */
    private static String sanitizeIdentifier(String s) {
        if (s == null) {
            return null;
        }
        String trimmed = s.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return trimmed.replaceAll("[/\\\\\\s\\p{Cntrl}]", "_");
    }
}
