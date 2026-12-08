package io.yunxi.runtime;

import io.yunxi.definition.ApplicationStatus;
import io.yunxi.runtime.tenant.ApplicationNotServiceableException;
import io.yunxi.runtime.tenant.TenantNotServiceableException;

/**
 * 入站闸门：所有协议入口在建立响应流之前调用 {@link #require}，把 {@link TenantAccessGuard} 的判定结果
 * 转换为协议无关的拒绝异常，由全局异常处理器映射 HTTP 404/423。
 *
 * <p>这是"授权前置"的唯一调用封装——web / Chat Completions / AG-UI / A2A / IM 各调用同一行，
 * 不是多份授权逻辑。判定失败发生在 Controller 返回 Flux/SSE 之前，因此 HTTP 状态可回退；
 * 执行期 {@code TenantAccessMiddleware} 调用同一 Guard 做纵深兜底。</p>
 *
 * <p>归属运行时平面（而非 app/ingress）：两个上游模块都依赖本模块，才能共用同一闸门实现。</p>
 */
public final class IngressGate {

    /** 租户/应用授权门禁，负责判定租户状态、应用状态与 Agent 分配。 */
    private final TenantAccessGuard guard;

    /** 基于授权门禁构造入站闸门。 */
    public IngressGate(TenantAccessGuard guard) {
        this.guard = guard;
    }

    /**
     * 前置准入。agentId 为 null 时跳过 Agent 分配检查（如 AgentCard 发现端点）。
     *
     * @throws TenantNotServiceableException 租户非 ACTIVE
     * @throws ApplicationNotServiceableException 应用非 ACTIVE
     * @throws NoSuchAgentException 租户未获分配该 Agent
     */
    public void require(String tenantId, String appId, String agentId) {
        TenantAccessGuard.Result result = guard.authorize(tenantId, appId, agentId);
        switch (result.decision()) {
            case ALLOW:
                return;
            case DENY_TENANT:
                throw new TenantNotServiceableException(tenantId, result.tenantStatus());
            case DENY_APP:
                ApplicationStatus appStatus = result.appStatus();
                throw new ApplicationNotServiceableException(
                        appId, appStatus == null ? ApplicationStatus.SUSPENDED : appStatus);
            case DENY_NO_AGENT:
            default:
                throw new NoSuchAgentException(agentId);
        }
    }
}
