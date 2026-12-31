package io.yunxi.app.billing;

import io.yunxi.definition.UsageRecord;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 用量账本统一写入出口：append-only 落库，异常 fail-observable（WARN + 失败计数，不中断主流程）。 */
public final class UsageLedgerWriter {

    private static final Logger log = LoggerFactory.getLogger(UsageLedgerWriter.class);

    private final UsageLedgerStore store;
    private final AtomicLong failureCount = new AtomicLong();

    public UsageLedgerWriter(UsageLedgerStore store) {
        this.store = store;
    }

    /** 写入一行账本；成功返回 true，落库异常记录 WARN 与计数并返回 false。 */
    public boolean appendSafely(UsageRecord row) {
        try {
            store.append(row);
            return true;
        } catch (RuntimeException e) {
            long failures = failureCount.incrementAndGet();
            log.warn("[用量账本] 落库失败（已累计 {} 次），不中断调用：tenant={} scene={} trace={}：{}",
                    failures, row.tenantId(), row.sceneCode(), row.traceId(), e.getMessage());
            return false;
        }
    }

    /** 累计落库失败次数（供观测与测试断言）。 */
    public long failureCount() {
        return failureCount.get();
    }
}
