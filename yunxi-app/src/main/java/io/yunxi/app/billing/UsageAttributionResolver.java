package io.yunxi.app.billing;

import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.ActorType;
import io.yunxi.definition.AiScenePolicy;
import io.yunxi.definition.AiScenes;
import io.yunxi.definition.ChargeMode;
import io.yunxi.definition.CostBearerType;
import io.yunxi.runtime.tenant.InvocationContext;
import java.util.Objects;

/**
 * 用量归因唯一解析器：把业务场景、ConfigCenter 策略覆盖与服务端已核验身份裁定为账本五元组与归属租户。
 *
 * <p>默认规则：AI 诊断、食谱辅助、决策辅助与智能报表等自耗场景默认由平台承担（{@code PLATFORM_ABSORBED}），
 * 仅场景策略显式配置才转嫁为机构或租户承担。成本承担者从不接受调用方自报值。</p>
 */
public final class UsageAttributionResolver {

    /** 后台无上下文提示时的可选身份补充（InvocationContext 中已核验的非空值优先）。 */
    public record ContextHints(String tenantId, String orgId, String userId, ActorType actorType) {
    }

    private final ConfigCenter configCenter;
    private final String platformTenantId;

    public UsageAttributionResolver(ConfigCenter configCenter, String platformTenantId) {
        this.configCenter = Objects.requireNonNull(configCenter, "configCenter");
        this.platformTenantId = platformTenantId == null || platformTenantId.isBlank()
                ? "yunxi-platform" : platformTenantId.trim();
    }

    /**
     * 解析归因结果。
     *
     * @param sceneCode 场景码；空串/null 归一为 AGENT_CHAT，非内置场景须已注册策略
     * @param invocation 已核验身份快照（可空）
     * @param hints 后台/直调上下文提示（可空）
     * @throws IllegalArgumentException 场景码非法未注册，或 ORG 承担主体缺 orgId
     */
    public UsageAttribution resolve(String sceneCode, InvocationContext invocation, ContextHints hints) {
        String scene = sceneCode == null || sceneCode.isBlank() ? AiScenes.AGENT_CHAT : sceneCode.trim();
        if (!AiScenes.isValidFormat(scene)) {
            throw new IllegalArgumentException("invalid sceneCode: " + scene);
        }
        AiScenePolicy policy = configCenter.getAiScenePolicy(scene).orElse(null);
        if (!AiScenes.BUILT_IN.contains(scene) && policy == null) {
            throw new IllegalArgumentException("sceneCode requires registered policy: " + scene);
        }

        CostBearerType bearerType = policy != null ? policy.costBearerType() : defaultBearerType(scene);
        ChargeMode chargeMode = policy != null ? policy.chargeMode() : defaultChargeMode(scene);

        String verifiedTenant = nonBlank(invocation == null ? null : invocation.tenantId());
        String hintTenant = nonBlank(hints == null ? null : hints.tenantId());
        String tenantId = firstNonBlank(verifiedTenant, hintTenant, platformTenantId);

        String verifiedOrg = invocation != null ? nonBlank(invocation.orgId()) : null;
        String hintOrg = nonBlank(hints == null ? null : hints.orgId());
        String orgId = firstNonBlank(verifiedOrg, hintOrg, "");

        String verifiedUser = nonBlank(invocation == null ? null : invocation.userId());
        String hintUser = nonBlank(hints == null ? null : hints.userId());
        String userId = firstNonBlank(verifiedUser, hintUser, "");

        ActorType actorType = policy != null && policy.actorType() != null ? policy.actorType()
                : hints != null && hints.actorType() != null ? hints.actorType()
                : defaultActorType(scene, userId);

        String costBearerId;
        switch (bearerType) {
            case PLATFORM -> costBearerId = "platform";
            case TENANT -> costBearerId = tenantId;
            case ORG -> {
                if (orgId.isBlank()) {
                    throw new IllegalArgumentException("orgId required for ORG cost bearer scene=" + scene);
                }
                costBearerId = orgId;
            }
            default -> throw new IllegalArgumentException("unsupported costBearerType: " + bearerType);
        }
        return new UsageAttribution(tenantId, actorType, scene, bearerType, costBearerId, chargeMode, orgId);
    }

    /** 解析平台成本价目主体 ID（配置指定或平台运营租户锚点）。 */
    public String platformTenantId() {
        return platformTenantId;
    }

    private static CostBearerType defaultBearerType(String scene) {
        return AiScenes.AGENT_CHAT.equals(scene) ? CostBearerType.TENANT : CostBearerType.PLATFORM;
    }

    private static ChargeMode defaultChargeMode(String scene) {
        return AiScenes.AGENT_CHAT.equals(scene)
                ? ChargeMode.CUSTOMER_BILLABLE : ChargeMode.PLATFORM_ABSORBED;
    }

    private static ActorType defaultActorType(String scene, String userId) {
        if (AiScenes.OPS_DIAGNOSIS.equals(scene) || AiScenes.RECIPE_COPILOT.equals(scene)
                || AiScenes.DECISION_ASSIST.equals(scene)) {
            return ActorType.STAFF;
        }
        if (AiScenes.SMART_REPORT.equals(scene)) {
            return userId.isBlank() ? ActorType.SYSTEM_JOB : ActorType.STAFF;
        }
        return userId.isBlank() ? ActorType.SYSTEM_JOB : ActorType.END_USER;
    }

    private static String nonBlank(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return "";
    }
}
