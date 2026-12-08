package io.yunxi.app.im;

/**
 * 渠道身份归一失败异常：受治理渠道收到未绑定（或已禁用）的渠道用户身份时抛出，
 * 对应入站消息按 fail-closed 拒绝（不进入 Agent 执行链路）。仅 strict 模式抛出；
 * fallback 模式按原渠道身份透传并告警。
 */
public class IdentityUnboundException extends RuntimeException {

    /** 归属租户 ID。 */
    private final String tenantId;
    /** 渠道 ID。 */
    private final String channel;
    /** 未绑定的渠道原始用户键。 */
    private final String externalUserKey;

    /** 按租户、渠道与原始用户键构造未绑定异常。 */
    public IdentityUnboundException(String tenantId, String channel, String externalUserKey) {
        super("Identity not bound for tenant=%s channel=%s externalUserKey=%s"
                .formatted(tenantId, channel, externalUserKey));
        this.tenantId = tenantId;
        this.channel = channel;
        this.externalUserKey = externalUserKey;
    }

    /** 返回归属租户 ID。 */
    public String tenantId() {
        return tenantId;
    }

    /** 返回渠道 ID。 */
    public String channel() {
        return channel;
    }

    /** 返回未绑定的渠道原始用户键。 */
    public String externalUserKey() {
        return externalUserKey;
    }
}
