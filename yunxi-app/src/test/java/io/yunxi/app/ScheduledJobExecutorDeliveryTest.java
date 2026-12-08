package io.yunxi.app;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.yunxi.config.InMemoryConfigCenter;
import io.yunxi.observability.InMemoryScheduledRunStore;
import io.yunxi.observability.ScheduledRunQuery;
import io.yunxi.observability.ScheduledRunRecord;
import io.yunxi.observability.ScheduledRunStore;
import io.yunxi.definition.AgentSpec;
import io.yunxi.runtime.Settle;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;

/**
 * 调度结果闭环契约：每次触发终态落库 + 通道投递；任一环节失败不影响执行结果返回（fail-observable）。
 */
class ScheduledJobExecutorDeliveryTest {

    private static final ScheduledJobRequest REQUEST =
            new ScheduledJobRequest("agent-1", "t1", "daily", "ops", "scheduled:agent-1");

    @AfterEach
    void clearTenant() {
        io.yunxi.runtime.tenant.TenantContext.clear();
    }

    /** 记录投递调用的探针通道。 */
    static final class RecordingChannel implements io.yunxi.app.schedule.DeliveryChannel {
        final List<Settle> delivered = new CopyOnWriteArrayList<>();
        private final boolean fail;

        RecordingChannel(boolean fail) {
            this.fail = fail;
        }

        @Override
        public String name() {
            return "recording";
        }

        @Override
        public void deliver(io.yunxi.definition.AgentSpec.ScheduleConfig schedule,
                io.yunxi.runtime.Settle settle) {
            if (fail) {
                throw new IllegalStateException("channel down");
            }
            delivered.add(settle);
        }
    }

    private static ScheduledJobExecutor executor(InMemoryConfigCenter center,
            SchedulerTestSupport.StubExecutionFacade facade,
            ScheduledRunStore store, List<io.yunxi.app.schedule.DeliveryChannel> channels) {
        return new ScheduledJobExecutor(facade, center,
                new io.yunxi.runtime.tenant.TenantLifecycleService(center),
                SchedulerTestSupport.storeProvider(store), channels);
    }

    private static InMemoryConfigCenter center() {
        return SchedulerTestSupport.configCenterWith(
                SchedulerTestSupport.spec("agent-1", SchedulerTestSupport.cron("0 0 8 * * ?")));
    }

    @Test
    void successfulRunIsRecordedAndDelivered() {
        InMemoryScheduledRunStore store = new InMemoryScheduledRunStore();
        SchedulerTestSupport.StubExecutionFacade facade = new SchedulerTestSupport.StubExecutionFacade();
        RecordingChannel channel = new RecordingChannel(false);

        executor(center(), facade, store, List.of(channel)).run(REQUEST);

        List<ScheduledRunRecord> rows = store.query(ScheduledRunQuery.of("t1", 0, 50));
        assertEquals(1, rows.size(), "终态必须落库（当前 Settle 被丢弃的闭环缺口）");
        assertEquals("agent-1", rows.get(0).agentId());
        assertEquals("OK", rows.get(0).status());
        assertEquals("ok", rows.get(0).text());
        assertEquals("t1", rows.get(0).tenantId());
        assertEquals(1, channel.delivered.size(), "已装配通道时须逐通道投递");
    }

    @Test
    void failedRunIsRecordedToo() {
        InMemoryScheduledRunStore store = new InMemoryScheduledRunStore();
        SchedulerTestSupport.StubExecutionFacade facade = new SchedulerTestSupport.StubExecutionFacade();
        facade.nextSettle = Settle.fromError(
                "agent-1", "ops", "scheduled:agent-1", new RuntimeException("boom"));

        executor(center(), facade, store, List.of()).run(REQUEST);

        List<ScheduledRunRecord> rows = store.query(ScheduledRunQuery.of("t1", 0, 50));
        assertEquals(1, rows.size());
        assertEquals("EXECUTION_ERROR", rows.get(0).status());
    }

    @Test
    void storeFailureDoesNotBreakExecution() {
        SchedulerTestSupport.StubExecutionFacade facade = new SchedulerTestSupport.StubExecutionFacade();
        ScheduledRunStore brokenStore = new ScheduledRunStore() {
            @Override
            public void record(ScheduledRunRecord record) {
                throw new IllegalStateException("store down");
            }

            @Override
            public List<ScheduledRunRecord> query(ScheduledRunQuery query) {
                return List.of();
            }

            @Override
            public int purgeOlderThan(java.time.Instant cutoff) {
                throw new IllegalStateException("store down");
            }
        };

        Settle settle = executor(center(), facade, brokenStore, List.of()).run(REQUEST);

        assertEquals(Settle.Status.OK, settle.status(), "落库失败不得影响执行终态");
    }

    @Test
    void channelFailureDoesNotBreakExecutionOrRecording() {
        InMemoryScheduledRunStore store = new InMemoryScheduledRunStore();
        SchedulerTestSupport.StubExecutionFacade facade = new SchedulerTestSupport.StubExecutionFacade();

        Settle settle = executor(center(), facade, store, List.of(new RecordingChannel(true))).run(REQUEST);

        assertEquals(Settle.Status.OK, settle.status(), "通道失败不得影响执行终态");
        assertEquals(1, store.query(ScheduledRunQuery.of("t1", 0, 50)).size(),
                "通道失败不得影响落库");
    }
}
