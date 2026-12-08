package io.yunxi.observability;

import java.time.Instant;

/**
 * 一次调度触发的执行终态记录：调度结果闭环的存储形态（此前 {@code Settle} 在触发入口被静默丢弃，
 * 日报类任务的结果无任何留存）。由调度执行体在每次触发收敛后写入，供管理端按租户查询与投递通道推送。
 *
 * @param agentId 被触发的 Agent
 * @param userId 触发身份（调度段声明）
 * @param sessionId 调度会话标识（{@code scheduled:<agentId>}）
 * @param tenantId 归属租户（调度段声明）
 * @param status 终态状态名（{@code Settle.Status} 的 {@code name()}）
 * @param errorCode 机器可读错误码，成功时为 null
 * @param description 人类可读的结果描述
 * @param text Agent 最终回复文本，失败时为 null
 * @param startedAt 执行起始时刻
 * @param finishedAt 执行结束时刻
 */
public record ScheduledRunRecord(
        String agentId,
        String userId,
        String sessionId,
        String tenantId,
        String status,
        String errorCode,
        String description,
        String text,
        Instant startedAt,
        Instant finishedAt) {

    /** 构造校验：agentId 与 tenantId 必填（查询红线按租户隔离，写入侧须能定位归属）。 */
    public ScheduledRunRecord {
        if (agentId == null || agentId.isBlank()) {
            throw new IllegalArgumentException("agentId must not be blank");
        }
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("tenantId must not be blank");
        }
    }
}
