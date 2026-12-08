package io.yunxi.app;

import org.quartz.JobDataMap;

/**
 * 调度注册请求：只含可序列化字符串标量，是 JobDataMap 唯一允许承载的内容。
 *
 * <p>JobDataMap 中的身份 / 租户 / prompt 只作诊断快照；执行时以共享 ConfigCenter
 * 的最新 {@code AgentSpec.ScheduleConfig} 为准，避免定义变更后跨租户越权。</p>
 */
public record ScheduledJobRequest(
        String agentId,
        String tenantId,
        String prompt,
        String triggerUserId,
        String sessionId) {

    /** JobDataMap 中 agentId 的键名。 */
    static final String KEY_AGENT_ID = "agentId";
    /** JobDataMap 中 tenantId 的键名。 */
    static final String KEY_TENANT_ID = "tenantId";
    /** JobDataMap 中 prompt 的键名。 */
    static final String KEY_PROMPT = "prompt";
    /** JobDataMap 中触发用户 ID 的键名。 */
    static final String KEY_TRIGGER_USER_ID = "triggerUserId";
    /** JobDataMap 中会话 ID 的键名。 */
    static final String KEY_SESSION_ID = "sessionId";
    /** JobDataMap 中调度器 ID 的键名。 */
    static final String KEY_SCHEDULER_ID = "schedulerId";
    /** JobDataMap 中配置指纹的键名。 */
    static final String KEY_FINGERPRINT = "configFingerprint";

    /** Quartz Job 所属组名。 */
    static final String JOB_GROUP = "yunxi-scheduler";

    /** 把请求标量打包为 JobDataMap；null 值规整为空串。 */
    JobDataMap toJobDataMap(String schedulerId, String fingerprint) {
        JobDataMap data = new JobDataMap();
        data.put(KEY_SCHEDULER_ID, nullToEmpty(schedulerId));
        data.put(KEY_AGENT_ID, nullToEmpty(agentId));
        data.put(KEY_TENANT_ID, nullToEmpty(tenantId));
        data.put(KEY_PROMPT, nullToEmpty(prompt));
        data.put(KEY_TRIGGER_USER_ID, nullToEmpty(triggerUserId));
        data.put(KEY_SESSION_ID, nullToEmpty(sessionId));
        data.put(KEY_FINGERPRINT, nullToEmpty(fingerprint));
        return data;
    }

    /** 从 JobDataMap 回读请求；空串的 tenantId/triggerUserId/sessionId 还原为 null。 */
    static ScheduledJobRequest from(JobDataMap data) {
        return new ScheduledJobRequest(
                data.getString(KEY_AGENT_ID),
                emptyToNull(data.getString(KEY_TENANT_ID)),
                data.getString(KEY_PROMPT),
                emptyToNull(data.getString(KEY_TRIGGER_USER_ID)),
                emptyToNull(data.getString(KEY_SESSION_ID)));
    }

    /** 把 null 规整为空串，便于写入 JobDataMap。 */
    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    /** 把 null 或空白串还原为 null。 */
    private static String emptyToNull(String value) {
        return (value == null || value.isBlank()) ? null : value;
    }
}
