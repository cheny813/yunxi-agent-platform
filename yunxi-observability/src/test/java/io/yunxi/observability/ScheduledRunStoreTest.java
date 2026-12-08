package io.yunxi.observability;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 调度执行记录存储契约：写入 + 按租户分页查询（时间倒序），覆盖 {@link InMemoryScheduledRunStore}；
 * 生产语义由 MySQL 后端同契约测试兜底。
 */
class ScheduledRunStoreTest {

    private static ScheduledRunRecord record(String agentId, String tenantId, String status, String text) {
        Instant now = Instant.now();
        return new ScheduledRunRecord(agentId, "ops", "scheduled:" + agentId, tenantId,
                status, null, "ok", text, now, now);
    }

    @Test
    void recordRejectsBlankAgentIdAndTenantId() {
        assertThrows(IllegalArgumentException.class,
                () -> record(" ", "t1", "OK", "text"));
        assertThrows(IllegalArgumentException.class,
                () -> record("agent-1", " ", "OK", "text"));
    }

    @Test
    void queryRejectsBlankTenantIdAndBadPaging() {
        assertThrows(IllegalArgumentException.class,
                () -> new ScheduledRunQuery(" ", null, null, 0, 50));
        assertThrows(IllegalArgumentException.class,
                () -> new ScheduledRunQuery("t1", null, null, 0, ScheduledRunQuery.MAX_LIMIT + 1));
        assertThrows(IllegalArgumentException.class,
                () -> new ScheduledRunQuery("t1", null, null, -1, 50));
    }

    @Test
    void inMemoryStoreRecordsAndQueriesByTenant() {
        InMemoryScheduledRunStore store = new InMemoryScheduledRunStore();
        store.record(record("agent-1", "t1", "OK", "daily report"));
        store.record(record("agent-2", "t2", "OK", "other tenant"));

        List<ScheduledRunRecord> rows = store.query(ScheduledRunQuery.of("t1", 0, 50));

        assertEquals(1, rows.size());
        assertEquals("daily report", rows.get(0).text());
        assertEquals("agent-1", rows.get(0).agentId());
    }

    @Test
    void inMemoryStoreQueriesNewestFirstAndFiltersByAgent() {
        InMemoryScheduledRunStore store = new InMemoryScheduledRunStore();
        store.record(record("agent-1", "t1", "OK", "first"));
        store.record(record("agent-1", "t1", "EXECUTION_ERROR", "second"));

        List<ScheduledRunRecord> all = store.query(ScheduledRunQuery.of("t1", 0, 50));
        assertEquals(2, all.size());
        assertEquals("second", all.get(0).text(), "同刻记录按插入倒序稳定返回");

        List<ScheduledRunRecord> failed = store.query(
                new ScheduledRunQuery("t1", "agent-1", "EXECUTION_ERROR", 0, 50));
        assertEquals(1, failed.size());
        assertEquals("EXECUTION_ERROR", failed.get(0).status());
    }

    @Test
    void inMemoryStorePaginates() {
        InMemoryScheduledRunStore store = new InMemoryScheduledRunStore();
        for (int i = 0; i < 5; i++) {
            store.record(record("agent-" + i, "t1", "OK", "run-" + i));
        }

        assertEquals(3, store.query(ScheduledRunQuery.of("t1", 0, 3)).size());
        assertEquals(2, store.query(ScheduledRunQuery.of("t1", 3, 3)).size());
    }
}
