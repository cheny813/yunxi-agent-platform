package io.yunxi.runtime;

import io.yunxi.definition.AgentSpec;
import io.yunxi.definition.AgentSpecValidator;
import io.yunxi.definition.CustomAgentDefinition;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 共享发布安全门禁：任何进入运行时的在线定义（自定义 Agent）在保存 / 发布 / 回滚时
 * 都必须通过同一套安全不变量，违反即 fail-closed 拒绝，不产生任何写入。
 *
 * <ol>
 *   <li>权限模板显式声明：permission 缺失即拒绝，不允许隐式全开；</li>
 *   <li>白黑名单不交叉：同一工具既在 allowedTools 又在 deniedTools 即拒绝；</li>
 *   <li>MCP 订阅只引用已注册服务：按供给器当时值动态校验（服务可能事后被注销）；</li>
 *   <li>execute 放行须绑定真实沙箱：白名单含 execute，或未用白名单且黑名单 / 工具箱
 *       均未拒绝 execute，而 sandbox 缺失即拒绝；</li>
 *   <li>结构合法性：{@link AgentSpecValidator} 全量校验通过。</li>
 * </ol>
 */
public class AgentSpecPublishGate {

    /** execute 放行校验使用的工具名。 */
    private static final String EXECUTE_TOOL = "execute";

    /** AgentSpec 校验器，在安全不变量校验中执行结构校验。 */
    private final AgentSpecValidator validator;
    /** 已注册 MCP 服务名供给器，动态求值以供门禁取当时值。 */
    private final Supplier<Set<String>> registeredMcpServers;
    /** 按 canonical agentId 回读已发布 spec；null 表示该门禁不做引用校验（如发布包定义装配）。 */
    private final Function<String, Optional<AgentSpec>> publishedSpecResolver;

    public AgentSpecPublishGate(
            AgentSpecValidator validator,
            Supplier<Set<String>> registeredMcpServers) {
        this(validator, registeredMcpServers, null);
    }

    /** 带子 Agent 引用校验的门禁：resolver 按 agentId 只返回 PUBLISHED spec，不存在返回 empty。 */
    public AgentSpecPublishGate(
            AgentSpecValidator validator,
            Supplier<Set<String>> registeredMcpServers,
            Function<String, Optional<AgentSpec>> publishedSpecResolver) {
        if (validator == null || registeredMcpServers == null) {
            throw new IllegalArgumentException("validator / mcpServers 供给器均不得为 null");
        }
        this.validator = validator;
        this.registeredMcpServers = registeredMcpServers;
        this.publishedSpecResolver = publishedSpecResolver;
    }

    /** 安全不变量全量校验；任何一条违反即抛 IllegalArgumentException，不产生任何写入。 */
    public void validatePublishableSpec(AgentSpec spec, String phase) {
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
        if (publishedSpecResolver != null) {
            validateSubagentReferences(spec, errors);
        }
        if (!errors.isEmpty()) {
            throw new IllegalArgumentException(phase + "被拒绝（安全不变量校验未通过）: "
                    + String.join("; ", errors));
        }
    }

    /**
     * 子 Agent 引用合法性门禁：存在 / PUBLISHED / 同租户 / 非自引用 / 无环。
     *
     * <p>只在 resolver 注入时启用（发布包定义不含引用，无需解析）。引用解析失败一律 fail-closed，
     * 不静默退回内联或默认子代理。环检测沿引用图迭代，visited 防无限递归。</p>
     */
    private void validateSubagentReferences(AgentSpec spec, List<String> errors) {
        if (spec.subagents() == null || spec.subagents().subagents() == null) {
            return;
        }
        String parentId = spec.identity() != null ? spec.identity().agentId() : null;
        String parentTenant = parentId != null ? CustomAgentDefinition.tenantIdOf(parentId) : null;
        for (AgentSpec.SubagentSpec row : spec.subagents().subagents()) {
            if (row == null || row.refAgentId() == null || row.refAgentId().isBlank()) {
                continue;
            }
            String refId = row.refAgentId();
            if (!refId.startsWith(CustomAgentDefinition.CUSTOM_PREFIX)) {
                errors.add("subagents.refAgentId 必须引用已发布的自定义 Agent（custom.<tenant>.<localName>）: " + refId);
                continue;
            }
            String refTenant = CustomAgentDefinition.tenantIdOf(refId);
            if (parentTenant == null || !parentTenant.equals(refTenant)) {
                errors.add("subagents.refAgentId 跨租户引用被拒绝: 父 Agent 租户=" + parentTenant + "，被引用=" + refId);
                continue;
            }
            if (refId.equals(parentId)) {
                errors.add("subagents.refAgentId 自引用被拒绝: " + refId);
                continue;
            }
            Optional<AgentSpec> resolved = publishedSpecResolver.apply(refId);
            if (resolved.isEmpty()) {
                errors.add("subagents.refAgentId 指向不存在或非 PUBLISHED 的 Agent: " + refId);
                continue;
            }
            if (hasReferenceCycle(parentId, resolved.get(), new HashSet<>(), new ArrayDeque<>())) {
                errors.add("subagents.refAgentId 形成循环引用: " + refId);
            }
        }
    }

    /** 沿被引用 spec 的引用边迭代，若回到起始 parentId 即成环。 */
    private boolean hasReferenceCycle(String parentId, AgentSpec start, Set<String> visited, Deque<AgentSpec> pending) {
        pending.add(start);
        while (!pending.isEmpty()) {
            AgentSpec current = pending.removeFirst();
            if (current.subagents() == null || current.subagents().subagents() == null) {
                continue;
            }
            for (AgentSpec.SubagentSpec row : current.subagents().subagents()) {
                if (row == null || row.refAgentId() == null || row.refAgentId().isBlank()) {
                    continue;
                }
                String nextId = row.refAgentId();
                if (nextId.equals(parentId)) {
                    return true;
                }
                if (!visited.add(nextId)) {
                    continue;
                }
                publishedSpecResolver.apply(nextId).ifPresent(pending::addLast);
            }
        }
        return false;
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
}
