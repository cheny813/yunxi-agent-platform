package io.yunxi.observability;

import java.time.Instant;
import java.util.List;

/**
 * 调度执行记录存储：调度结果闭环的写入 / 读取契约。生产实现为 MySQL 落库（与 ConfigCenter
 * 同拓扑），进程内实现供测试与无库环境。
 */
public interface ScheduledRunStore {

    /** 追加一条调度执行记录；失败 fail-observable（由调用方消化，不阻断调度执行）。 */
    void record(ScheduledRunRecord record);

    /** 按租户 + 可选条件分页查询（时间倒序）。 */
    List<ScheduledRunRecord> query(ScheduledRunQuery query);

    /**
     * 保留期清理：删除终态时间早于 {@code cutoff} 的记录，返回删除条数。
     * 运维语义的全表清理，不做租户过滤；失败 fail-observable（由调用方消化）。
     */
    int purgeOlderThan(Instant cutoff);
}
