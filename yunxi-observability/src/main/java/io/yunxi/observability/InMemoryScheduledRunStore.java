package io.yunxi.observability;

import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 进程内调度执行记录存储（测试与无库环境）；生产为 MySQL 落库实现，本类不进生产装配路径。
 * 排序契约：finishedAt 倒序，同刻记录按写入倒序（后写者在前）稳定返回。
 */
public class InMemoryScheduledRunStore implements ScheduledRunStore {

    /** 带写入序号的内部条目：同刻记录的稳定排序依据。 */
    private record Entry(long seq, ScheduledRunRecord record) {
    }

    private final CopyOnWriteArrayList<Entry> records = new CopyOnWriteArrayList<>();
    private final AtomicLong seq = new AtomicLong();

    @Override
    public void record(ScheduledRunRecord record) {
        records.add(new Entry(seq.incrementAndGet(), record));
    }

    @Override
    public List<ScheduledRunRecord> query(ScheduledRunQuery query) {
        return records.stream()
                .filter(e -> query.tenantId().equals(e.record().tenantId()))
                .filter(e -> query.agentId() == null || query.agentId().equals(e.record().agentId()))
                .filter(e -> query.status() == null || query.status().equals(e.record().status()))
                .sorted(Comparator.comparing(Entry::record,
                                Comparator.comparing(ScheduledRunRecord::finishedAt).reversed())
                        .thenComparing(Comparator.comparingLong(Entry::seq).reversed()))
                .skip(query.offset())
                .limit(query.limit())
                .map(Entry::record)
                .toList();
    }

    /** 删除终态时间早于截止时刻的记录，返回删除条数。 */
    @Override
    public int purgeOlderThan(java.time.Instant cutoff) {
        List<Entry> expired = records.stream()
                .filter(e -> e.record().finishedAt() != null && e.record().finishedAt().isBefore(cutoff))
                .toList();
        records.removeAll(expired);
        return expired.size();
    }
}
