package io.yunxi.app.im;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.harness.agent.gateway.MsgContext;
import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.IdentityLink;
import io.yunxi.definition.IdentityLinkStatus;
import io.yunxi.observability.AuditEvent;
import io.yunxi.observability.AuditSink;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 渠道身份归一器：把 IM 渠道入站消息的渠道原始用户标识归一到平台统一身份。
 *
 * <p>治理范围由 {@code channel → tenantId} 映射声明（装配期配置）：渠道不在映射内则不治理、
 * 原样透传（默认映射为空 = 全部透传，行为与未接入归一前完全一致）。解析规则：</p>
 *
 * <ol>
 *   <li>消息无 userId（主动播报 / announce 重放等）→ 透传，不做归一；
 *   <li>渠道原始键命中 ACTIVE 绑定 → userId 改写为平台统一身份，并把渠道原始键
 *       与归属租户写入调用方 {@link RuntimeContext} 属性（审计与回溯依据）；
 *   <li>未命中但该 userId 本身已是某条 ACTIVE 绑定的统一身份 → 视为已归一身份的重放，透传
 *       （保证经网关的二次进入——如主动播报回放——不被误判为未绑定）；
 *   <li>其余未绑定情况：fallback 模式按原渠道身份透传并 WARN；strict 模式发出审计事件
 *       {@code im.identity.unbound} 并抛 {@link IdentityUnboundException}（fail-closed，
 *       消息不进入执行链路）。</li>
 * </ol>
 */
public final class ChannelIdentityNormalizer {

    /** 调用方 RuntimeContext 属性键：渠道原始用户键（归一前原值，供审计与回溯）。 */
    public static final String ATTR_EXTERNAL_USER_KEY = "yunxi.identity.external-user-key";

    /** 调用方 RuntimeContext 属性键：身份归属租户。 */
    public static final String ATTR_IDENTITY_TENANT_ID = "yunxi.identity.tenant-id";

    /** 审计事件类型：未绑定身份被拒（strict 模式 fail-closed）。 */
    public static final String AUDIT_UNBOUND = "im.identity.unbound";

    /** 身份归一 fallback 告警日志入口。 */
    private static final Logger log = LoggerFactory.getLogger(ChannelIdentityNormalizer.class);

    /** 共享配置中心：查询渠道原始键到统一身份的绑定。 */
    private final ConfigCenter configCenter;
    /** 受治理渠道到租户的映射：key=channelId，value=tenantId；空映射表示全部透传。 */
    private final Map<String, String> channelTenants;
    /** 未绑定时是否 fail-open：true 按原渠道身份透传并告警，false（strict）拒绝。 */
    private final boolean fallbackMode;
    /** 审计出口：strict 模式未绑定时发 im.identity.unbound，null 时跳过。 */
    private final AuditSink auditSink;

    /** 注入配置中心、渠道租户映射、模式开关与审计出口构造归一器。 */
    public ChannelIdentityNormalizer(
            ConfigCenter configCenter,
            Map<String, String> channelTenants,
            boolean fallbackMode,
            AuditSink auditSink) {
        this.configCenter = configCenter;
        this.channelTenants = Map.copyOf(channelTenants);
        this.fallbackMode = fallbackMode;
        this.auditSink = auditSink;
    }

    /** 渠道是否受身份归一治理（装配期决定是否包装饰器）。 */
    public boolean governs(String channelId) {
        String tenantId = channelTenants.get(channelId);
        return tenantId != null && !tenantId.isBlank();
    }

    /**
     * 归一一条入站路由上下文；strict 模式下未绑定抛 {@link IdentityUnboundException}，
     * 其余情况返回（可能改写后的）消息上下文与调用方上下文。
     */
    public Normalized normalize(MsgContext context, RuntimeContext callerContext) {
        String userId = context.userId();
        if (userId == null || userId.isBlank()) {
            return new Normalized(context, callerContext);
        }
        String tenantId = channelTenants.get(context.channel());
        if (tenantId == null || tenantId.isBlank()) {
            return new Normalized(context, callerContext);
        }

        Optional<IdentityLink> link = configCenter.getIdentityLink(tenantId, context.channel(), userId);
        if (link.isPresent() && link.get().status() == IdentityLinkStatus.ACTIVE) {
            String canonicalUserId = link.get().canonicalUserId();
            MsgContext normalized = canonicalUserId.equals(userId)
                    ? context
                    : context.withUserId(canonicalUserId);
            return new Normalized(normalized, enrich(callerContext, tenantId, userId));
        }

        if (isAlreadyCanonical(tenantId, context.channel(), userId)) {
            // 已归一身份重放：不改写 MsgContext（原样透传保证幂等），但仍须写入归属租户。
            // 否则网关拿不到 tenant、授权中间件 fail-open，受治理渠道可直接用统一身份绕过准入。
            return new Normalized(context, enrich(callerContext, tenantId, userId));
        }

        if (fallbackMode) {
            log.warn("身份归一 fallback：tenant={} channel={} externalUserKey={} 未绑定，按原渠道身份透传。",
                    tenantId, context.channel(), userId);
            return new Normalized(context, callerContext);
        }

        if (auditSink != null) {
            auditSink.emit(new AuditEvent(AUDIT_UNBOUND, userId, Instant.now(), Map.of(
                    "tenantId", tenantId,
                    "channel", context.channel(),
                    "externalUserKey", userId)));
        }
        throw new IdentityUnboundException(tenantId, context.channel(), userId);
    }

    /** 该 userId 是否已是本租户本渠道某条 ACTIVE 绑定的统一身份（幂等重放判定）。 */
    private boolean isAlreadyCanonical(String tenantId, String channel, String userId) {
        return configCenter.listIdentityLinks().stream()
                .anyMatch(l -> l.tenantId().equals(tenantId)
                        && l.channel().equals(channel)
                        && l.status() == IdentityLinkStatus.ACTIVE
                        && l.canonicalUserId().equals(userId));
    }

    /** 渠道原始键与归属租户写入调用方 RuntimeContext（null 调用方上下文则新建）。 */
    private RuntimeContext enrich(RuntimeContext callerContext, String tenantId,
            String externalUserKey) {
        RuntimeContext.Builder builder = callerContext != null
                ? RuntimeContext.builder(callerContext)
                : RuntimeContext.builder();
        return builder
                .put(ATTR_IDENTITY_TENANT_ID, tenantId)
                .put(ATTR_EXTERNAL_USER_KEY, externalUserKey)
                .build();
    }

    /** 归一产物：改写后的消息路由上下文与（可能富化的）调用方上下文。 */
    public record Normalized(MsgContext context, RuntimeContext callerContext) {
    }
}
