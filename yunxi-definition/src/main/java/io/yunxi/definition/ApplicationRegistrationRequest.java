package io.yunxi.definition;

import java.time.Instant;

/**
 * 第三方应用自助接入申请单（独立于 {@link RegisteredApplication}，审批通过后才产生正式注册）。
 *
 * <p>申请单只携带调用方自报的候选 appId 与联系信息，不携带 tenantId、密钥或领取令牌。
 * 状态只能从 PENDING 单向迁到 APPROVED 或 REJECTED；被拒后可提交新的申请单。</p>
 */
public record ApplicationRegistrationRequest(
        /** 申请单唯一标识。 */
        String requestId,
        /** 候选应用标识，审批时由管理员确认是否采用。 */
        String appId,
        /** 应用展示名。 */
        String displayName,
        /** 联系人信息。 */
        String contact,
        /** 接入用途说明。 */
        String purpose,
        /** 当前审批状态。 */
        ApplicationRegistrationStatus status,
        /** 审批确定的租户；未批准时为 null。 */
        String tenantId,
        /** 创建时间，ISO-8601。 */
        String createdAt,
        /** 最近更新时间，ISO-8601。 */
        String updatedAt,
        /** 审批或拒绝时间，ISO-8601；未决时为 null。 */
        String decisionAt,
        /** 拒绝原因；其它状态为 null。 */
        String decisionReason) {

    /** 创建待审批申请单，时间戳取当前时刻。 */
    public static ApplicationRegistrationRequest pending(String requestId, String appId,
            String displayName, String contact, String purpose) {
        String now = Instant.now().toString();
        return new ApplicationRegistrationRequest(requestId, appId, displayName, contact, purpose,
                ApplicationRegistrationStatus.PENDING, null, now, now, null, null);
    }

    /** 批准申请并绑定租户；非 PENDING 状态抛异常。 */
    public ApplicationRegistrationRequest withApproved(String tenantId) {
        requirePending();
        String now = Instant.now().toString();
        return new ApplicationRegistrationRequest(requestId, appId, displayName, contact, purpose,
                ApplicationRegistrationStatus.APPROVED, tenantId, createdAt, now, now, null);
    }

    /** 拒绝申请并记录原因；非 PENDING 状态抛异常。 */
    public ApplicationRegistrationRequest withRejected(String reason) {
        requirePending();
        String now = Instant.now().toString();
        return new ApplicationRegistrationRequest(requestId, appId, displayName, contact, purpose,
                ApplicationRegistrationStatus.REJECTED, null, createdAt, now, now, reason);
    }

    /** 校验当前状态为待审批。 */
    private void requirePending() {
        if (status != ApplicationRegistrationStatus.PENDING) {
            throw new IllegalStateException("申请单已决策: " + requestId + " status=" + status);
        }
    }
}
