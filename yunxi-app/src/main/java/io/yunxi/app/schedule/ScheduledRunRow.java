package io.yunxi.app.schedule;

import io.yunxi.observability.ScheduledRunRecord;
import java.time.Instant;
import java.time.format.DateTimeParseException;

/** 调度执行行的持久化投影：Instant 转字符串，供 Mapper 参数绑定。 */
public record ScheduledRunRow(
        String agentId,
        String userId,
        String sessionId,
        String tenantId,
        String status,
        String errorCode,
        String description,
        String text,
        String startedAt,
        String finishedAt) {

    /** 把执行记录转换为可落库的行；null 字段规整为空串。 */
    public static ScheduledRunRow from(ScheduledRunRecord record) {
        return new ScheduledRunRow(
                record.agentId(),
                record.userId() == null ? "" : record.userId(),
                record.sessionId() == null ? "" : record.sessionId(),
                record.tenantId(),
                record.status() == null ? "" : record.status(),
                record.errorCode() == null ? "" : record.errorCode(),
                record.description() == null ? "" : record.description(),
                record.text() == null ? "" : record.text(),
                record.startedAt() == null ? "" : io.yunxi.observability.IsoTimestamps.fixedWidth(record.startedAt()),
                record.finishedAt() == null ? "" : io.yunxi.observability.IsoTimestamps.fixedWidth(record.finishedAt()));
    }

    /** 把落库行还原为执行记录；时间列解析失败降级为当前时刻（单条坏数据不阻断整个查询）。 */
    public ScheduledRunRecord toRecord() {
        return new ScheduledRunRecord(
                agentId, userId, sessionId, tenantId, status,
                errorCode == null || errorCode.isBlank() ? null : errorCode,
                description, text == null || text.isBlank() ? null : text,
                parse(startedAt), parse(finishedAt));
    }

    private static Instant parse(String text) {
        if (text == null || text.isBlank()) {
            return Instant.now();
        }
        try {
            return Instant.parse(text);
        } catch (DateTimeParseException e) {
            return Instant.now();
        }
    }
}
