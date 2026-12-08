package io.yunxi.runtime;

import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.ApplicationStatus;
import io.yunxi.definition.RegisteredApplication;
import io.yunxi.definition.TenantStatus;
import io.yunxi.runtime.tenant.TenantLifecycleService;
import java.util.Optional;

/**
 * 租户 / 应用 / Agent 三级准入的单一判定函数。
 *
 * <p>协议入口在建立响应流之前同步调用本函数做前置判定（保证 HTTP 404/423 语义），
 * 执行期 {@code TenantAccessMiddleware} 调用同一函数做纵深兜底。二者共用同一策略实现，
 * 不是两份授权逻辑。本函数不抛异常——由调用点按协议语义决定异常类型与状态码。</p>
 *
 * <p>判定顺序：租户状态 → 应用状态 → Agent 分配。tenant 为 null（多租户关闭 / 系统级调用）
 * fail-open 为 ALLOW，与 {@link TenantLifecycleService#getStatus} 语义一致。</p>
 */
public class TenantAccessGuard {

    /** 租户生命周期服务，提供租户状态查询。 */
    private final TenantLifecycleService lifecycle;
    /** 租户到 Agent 的分配服务，提供某租户可取用 Agent 集合。 */
    private final TenantAgentAllocationService allocation;
    /** 配置中心，提供已注册应用的状态查询；为 null 时跳过应用状态检查。 */
    private final ConfigCenter configCenter;

    /** 基于生命周期服务、分配服务与配置中心构造准入判定器。 */
    public TenantAccessGuard(TenantLifecycleService lifecycle, TenantAgentAllocationService allocation,
            ConfigCenter configCenter) {
        this.lifecycle = lifecycle;
        this.allocation = allocation;
        this.configCenter = configCenter;
    }

    /** 判定结果：决策 + 可读原因（审计与错误消息共用）+ 租户状态（供异常构造）。 */
    public record Result(
            /** 准入决策，取值见 {@link Decision}。 */
            Decision decision,
            /** 可读判定原因，供审计与错误消息共用。 */
            String reason,
            /** 判定时观察到的租户状态，供异常构造。 */
            TenantStatus tenantStatus,
            /** 判定时观察到的应用状态，应用被拒时非空。 */
            ApplicationStatus appStatus) {

        /** 是否允许准入：true 表示决策为 ALLOW。 */
        public boolean allowed() {
            return decision == Decision.ALLOW;
        }

        /** 简化构造：租户状态按 ACTIVE、应用状态按 null 填充。 */
        public Result(Decision decision, String reason) {
            this(decision, reason, TenantStatus.ACTIVE, null);
        }
    }

    /** 准入决策枚举。 */
    public enum Decision {
        /** 允许准入。 */
        ALLOW,
        /** 拒绝：租户非可服务状态。 */
        DENY_TENANT,
        /** 拒绝：应用非可服务状态。 */
        DENY_APP,
        /** 拒绝：租户未被分配目标 Agent。 */
        DENY_NO_AGENT
    }

    /**
     * 三级准入判定。agentId 为 null 时跳过 Agent 分配检查（如 AgentCard 之外的非执行端点）。
     */
    public Result authorize(String tenantId, String appId, String agentId) {
        TenantStatus tenantStatus = lifecycle.getStatus(tenantId);
        if (tenantStatus != TenantStatus.ACTIVE) {
            return new Result(Decision.DENY_TENANT,
                    "tenant '" + tenantId + "' is not serviceable (status=" + tenantStatus + ")", tenantStatus, null);
        }
        if (appId != null && configCenter != null) {
            // 安全判定走真相源直读；empty（未注册）回落镜像，保持 fail-open 语义。
            Optional<RegisteredApplication> app = configCenter.getApplicationDirect(appId);
            if (app.isEmpty()) {
                app = configCenter.getApplication(appId);
            }
            if (app.isPresent() && app.get().status() != ApplicationStatus.ACTIVE) {
                return new Result(Decision.DENY_APP,
                        "application '" + appId + "' is not serviceable (status=" + app.get().status() + ")",
                        TenantStatus.ACTIVE, app.get().status());
            }
        }
        if (agentId != null && tenantId != null && !allocation.resolveAllowed(tenantId).contains(agentId)) {
            return new Result(Decision.DENY_NO_AGENT, "agent '" + agentId + "' is not available for tenant");
        }
        return new Result(Decision.ALLOW, "allowed");
    }
}
