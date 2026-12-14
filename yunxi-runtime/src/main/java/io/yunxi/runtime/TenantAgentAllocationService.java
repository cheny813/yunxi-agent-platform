package io.yunxi.runtime;

import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.AgentSpec;
import io.yunxi.config.TenantAgentAllocation;
import io.yunxi.definition.CustomAgentDefinition;
import java.util.Collections;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

/**
 * 租户 → Agent 分配解析与授权。产品平面运行时服务，是分配真相源（{@link ConfigCenter}）的消费者之一。
 *
 * <p>解析语义（见 {@link TenantAgentAllocation#resolve}）：租户显式条目 → 该集合（可能为空 = 允许无 Agent）；
 * 否则全局默认；否则 fail-open 返回当前全量 Agent 目录。该租户自有的已发布自定义 Agent
 * 始终并入允许集合，避免发布后可被装配却无法取用。</p>
 *
 * <p>授权在四协议各自真实闸门（{@code DefaultExecutionFacade} / {@code YunxiChatCompletionsController} /
 * {@code A2aController} / {@code YunxiGuardedAguiAgentAdapter}）分别注入本服务，配合各入口自身绑定的
 * {@code TenantContext.current()}，不改动任何框架注册表 / 协议层。</p>
 */
public class TenantAgentAllocationService {

    /** 配置中心，作为租户到 Agent 分配的真相源。 */
    private final ConfigCenter configCenter;

    /** 基于配置中心构造分配解析服务。 */
    public TenantAgentAllocationService(ConfigCenter configCenter) {
        this.configCenter = configCenter;
    }

    /**
     * 解析某租户被允许取用的 Agent 集合。
     * <ul>
     *   <li>显式条目（含空集合）或全局默认 → 返回该集合；</li>
     *   <li>未定义分配 → fail-open 返回当前全量 Agent 目录；</li>
     *   <li>上述任一集合都并入该租户自有的已发布自定义 Agent。</li>
     * </ul>
     */
    public Set<String> resolveAllowed(String tenantId) {
        TenantAgentAllocation allocation = configCenter.getTenantAllocation();
        Optional<Set<String>> resolved = allocation.resolve(tenantId);
        Set<String> allowed = resolved.isPresent()
                ? new HashSet<>(resolved.get())
                : failOpenAll();
        addPublishedCustomAgents(allowed, tenantId);
        return Collections.unmodifiableSet(allowed);
    }

    /** 未定义分配时的全量目录：发布包定义。 */
    private Set<String> failOpenAll() {
        Set<String> all = new HashSet<>();
        for (AgentSpec spec : configCenter.listAgentSpecs()) {
            all.add(spec.identity().agentId());
        }
        return all;
    }

    /** 自定义 Agent 的 tenantId 已编码在 agentId 命名空间中，PUBLISHED 即对该租户可见。 */
    private void addPublishedCustomAgents(Set<String> allowed, String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            return;
        }
        try {
            for (CustomAgentDefinition custom : configCenter.listCustomAgents(tenantId)) {
                if (custom.status() == CustomAgentDefinition.Status.PUBLISHED) {
                    allowed.add(custom.agentId());
                }
            }
        } catch (RuntimeException e) {
            java.util.logging.Logger.getLogger(TenantAgentAllocationService.class.getName())
                    .warning("读取自定义 Agent 定义失败，跳过该租户的自定义 Agent: " + e.getMessage());
        }
    }

    /** 断言租户可取用该 Agent；越权抛出 {@link NoSuchAgentException}（上游结算 NO_AGENT）。 */
    public void assertAllowed(String tenantId, String agentId) {
        if (!resolveAllowed(tenantId).contains(agentId)) {
            throw new NoSuchAgentException(agentId);
        }
    }
}
