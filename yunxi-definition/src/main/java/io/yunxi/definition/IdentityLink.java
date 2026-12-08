package io.yunxi.definition;

/**
 * 渠道身份绑定资产：把第三方渠道（钉钉 / 企业微信 / 飞书等）的原始用户标识
 * {@code externalUserKey} 归一到平台统一身份 {@code canonicalUserId}。
 *
 * <p>真相源为配置平面（{@code io.yunxi.config.ConfigCenter}，生产由 MySQL 后端持久化并跨实例广播），
 * IM 入口侧据此在网关层完成「多渠道 → 同一平台身份」的归一，使同一真人在不同渠道享有同一
 * 会话命名空间与权限视图。绑定关系由管理面写入，不对渠道用户开放自助。
 *
 * @param tenantId 归属租户
 * @param channel 渠道逻辑名（须与渠道 {@code channelId} 一致）
 * @param externalUserKey 渠道原始用户标识（即渠道侧 userId / senderId 原值）
 * @param canonicalUserId 平台统一身份（与 web 入口 userId 同源）
 * @param status 绑定状态；DISABLED 视为未绑定
 * @param updatedAt 最后更新时间（ISO-8601，管理面写入）
 * @param version 乐观版本号（管理面写入，最新胜出）
 */
public record IdentityLink(
        String tenantId,
        String channel,
        String externalUserKey,
        String canonicalUserId,
        IdentityLinkStatus status,
        String updatedAt,
        long version) {

    /** 必填键非空校验（空白即抛 IllegalArgumentException）；status 为 null 时默认 ACTIVE。 */
    public IdentityLink {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("tenantId must not be blank");
        }
        if (channel == null || channel.isBlank()) {
            throw new IllegalArgumentException("channel must not be blank");
        }
        if (externalUserKey == null || externalUserKey.isBlank()) {
            throw new IllegalArgumentException("externalUserKey must not be blank");
        }
        if (canonicalUserId == null || canonicalUserId.isBlank()) {
            throw new IllegalArgumentException("canonicalUserId must not be blank");
        }
        status = status != null ? status : IdentityLinkStatus.ACTIVE;
    }

    /** 配置平面唯一键：{@code tenantId:channel:externalUserKey}。 */
    public String itemId() {
        return tenantId + ":" + channel + ":" + externalUserKey;
    }

    /** 返回切换状态后的副本（其余字段不变）。 */
    public IdentityLink withStatus(IdentityLinkStatus newStatus) {
        return new IdentityLink(
                tenantId, channel, externalUserKey, canonicalUserId, newStatus, updatedAt, version);
    }
}
