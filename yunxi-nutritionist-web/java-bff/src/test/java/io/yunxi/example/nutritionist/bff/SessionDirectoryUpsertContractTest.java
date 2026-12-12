package io.yunxi.example.nutritionist.bff;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/**
 * {@link SessionDirectory} upsert 契约与并发安全测试。
 *
 * <p>upsert 必须原子地返回写入后的条目与「是否新建」标记，调用方无需在写入后二次 list
 * 再判定（二次 list 与并发 delete 竞态会产生 500）；list 必须与 upsert/delete 互斥，
 * 不得在并发写入下迭代结构性修改中的内部表。</p>
 */
class SessionDirectoryUpsertContractTest {

    private SessionDirectory newDirectory() {
        BffProperties properties = new BffProperties();
        properties.setSessionStorePath("");
        return new SessionDirectory(new ObjectMapper(), properties);
    }

    /** 首次 upsert 返回 created=true 与写入条目。 */
    @Test
    void firstUpsertReportsCreatedWithEntry() {
        SessionDirectory directory = newDirectory();
        SessionDirectory.UpsertResult result =
                directory.upsert("app-a", "u-1", "sess-1", "早餐建议");

        assertThat(result.created()).isTrue();
        assertThat(result.entry().id()).isEqualTo("sess-1");
        assertThat(result.entry().title()).isEqualTo("早餐建议");
        assertThat(result.entry().createdAt()).isEqualTo(result.entry().updatedAt());
        assertThat(directory.list("app-a", "u-1")).hasSize(1);
    }

    /** 重复 upsert 返回 created=false，createdAt 保持首次值，title/updatedAt 更新。 */
    @Test
    void repeatedUpsertPreservesCreatedAtAndUpdatesTitle() {
        SessionDirectory directory = newDirectory();
        SessionDirectory.UpsertResult first = directory.upsert("app-a", "u-1", "sess-1", "标题一");
        SessionDirectory.UpsertResult second =
                directory.upsert("app-a", "u-1", "sess-1", "标题二");

        assertThat(second.created()).isFalse();
        assertThat(second.entry().createdAt()).isEqualTo(first.entry().createdAt());
        assertThat(second.entry().title()).isEqualTo("标题二");
        assertThat(second.entry().id()).isEqualTo("sess-1");
    }

    /** 空白 sessionId 的 upsert 不产生目录记录。 */
    @Test
    void blankSessionIdIsIgnored() {
        SessionDirectory directory = newDirectory();
        SessionDirectory.UpsertResult result = directory.upsert("app-a", "u-1", "  ", "标题");

        assertThat(result.created()).isFalse();
        assertThat(result.entry()).isNull();
        assertThat(directory.list("app-a", "u-1")).isEmpty();
    }

    /**
     * 并发写入/读取/删除压力：list 与 upsert/delete 互斥，任一线程抛出
     * ConcurrentModificationException 即失败。
     */
    @Test
    void concurrentUpsertListDeleteDoesNotThrow() throws Exception {
        SessionDirectory directory = newDirectory();
        int rounds = 200;
        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch start = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();

        for (int i = 0; i < 6; i++) {
            final int writer = i;
            pool.submit(() -> {
                try {
                    start.await();
                    for (int r = 0; r < rounds; r++) {
                        directory.upsert("app-a", "u-1", "sess-" + r, "标题" + r);
                        directory.list("app-a", "u-1");
                    }
                } catch (Throwable t) {
                    failure.compareAndSet(null, t);
                }
            });
        }
        pool.submit(() -> {
            try {
                start.await();
                for (int r = 0; r < rounds; r++) {
                    directory.delete("app-a", "u-1", "sess-" + r);
                    directory.list("app-a", "u-1");
                }
            } catch (Throwable t) {
                failure.compareAndSet(null, t);
            }
        });

        start.countDown();
        pool.shutdown();
        assertThat(pool.awaitTermination(30, TimeUnit.SECONDS)).isTrue();
        assertThat(failure.get()).as("并发读写不得抛异常").isNull();

        List<SessionDirectory.SessionEntry> remaining = directory.list("app-a", "u-1");
        assertThat(remaining.size()).isLessThanOrEqualTo(rounds);
    }
}
