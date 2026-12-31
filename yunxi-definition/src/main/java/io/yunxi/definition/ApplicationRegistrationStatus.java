package io.yunxi.definition;

/**
 * 第三方应用自助接入申请单生命周期状态。
 *
 * <ul>
 *   <li>{@code PENDING}：等待管理员审批，尚无应用注册与凭证；</li>
 *   <li>{@code APPROVED}：已批准并确定租户，可凭一次性领取令牌获取凭证；</li>
 *   <li>{@code REJECTED}：已拒绝，终态；应用系统可提交新申请单。</li>
 * </ul>
 */
public enum ApplicationRegistrationStatus {
    PENDING,
    APPROVED,
    REJECTED
}
