package io.yunxi.observability;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;

/**
 * 测试替身用的内存版 {@link TraceStore}（不进生产装配）。保留插入顺序供容量淘汰。
 *
 * <p>容量有界：超出上限时淘汰最旧轨迹，防止长驻进程内存无界增长；被淘汰的 traceId 再次写入时重新入序。</p>
 */
public class InMemoryTraceStore implements TraceStore {

    /** 默认容量上限。 */
    static final int DEFAULT_MAX_RECORDS = 1024;

    /** 轨迹正文表：key=traceId，value=轨迹记录。 */
    private final Map<String, TraceRecord> store = new ConcurrentHashMap<>();
    /** 插入顺序队列：按写入先后保存 traceId，供容量淘汰取最旧。 */
    private final ConcurrentLinkedDeque<String> order = new ConcurrentLinkedDeque<>();
    /** 已入序的 traceId 集合：保证同 traceId 覆盖写入不重复入队。 */
    private final Set<String> seen = ConcurrentHashMap.newKeySet();
    /** 容量上限，超出后按插入序淘汰最旧。 */
    private final int maxRecords;

    public InMemoryTraceStore() {
        this(DEFAULT_MAX_RECORDS);
    }

    public InMemoryTraceStore(int maxRecords) {
        if (maxRecords <= 0) {
            throw new IllegalArgumentException("maxRecords 必须为正数: " + maxRecords);
        }
        this.maxRecords = maxRecords;
    }

    /** 写入轨迹并按插入顺序追加到活跃序列表，超出容量时淘汰最旧。同 traceId 幂等覆盖，不重复入队。 */
    @Override
    public void record(TraceRecord record) {
        store.put(record.traceId(), record);
        if (seen.add(record.traceId())) {
            order.addLast(record.traceId());
        }
        evictOldestBeyondCapacity();
    }

    /** 淘汰超出容量的最旧轨迹：序头出队并同步移除正文与已入序标记。 */
    private void evictOldestBeyondCapacity() {
        while (store.size() > maxRecords) {
            String oldest = order.pollFirst();
            if (oldest == null) {
                break;
            }
            store.remove(oldest);
            seen.remove(oldest);
        }
    }

    /** 按 traceId 读取；不存在返回 {@code null}。 */
    @Override
    public TraceRecord read(String traceId) {
        return store.get(traceId);
    }

    /** 按租户 + 可选条件查询概要投影，创建时间倒序；先过滤再排序，避免对全量做无谓排序。 */
    @Override
    public List<TraceSummary> query(TraceQuery query) {
        return store.values().stream()
                .filter(query::matches)
                .sorted((a, b) -> {
                    if (a.createdAt() == null) return b.createdAt() == null ? 0 : 1;
                    if (b.createdAt() == null) return -1;
                    return b.createdAt().compareTo(a.createdAt());
                })
                .skip(query.offset())
                .limit(query.limit())
                .map(record -> new TraceSummary(record.traceId(), record.userId(), record.tenantId(),
                        record.sessionId(), record.createdAt(),
                        record.spans() == null ? 0 : record.spans().size()))
                .toList();
    }

    /** 保留期清理：删除早于截止时刻的轨迹并同步维护插入序列表，返回删除行数。 */
    @Override
    public int purgeOlderThan(Instant cutoff) {
        int removed = 0;
        for (Map.Entry<String, TraceRecord> entry : store.entrySet()) {
            Instant createdAt = entry.getValue().createdAt();
            if (createdAt != null && createdAt.isBefore(cutoff) && store.remove(entry.getKey()) != null) {
                order.remove(entry.getKey());
                seen.remove(entry.getKey());
                removed++;
            }
        }
        return removed;
    }
}
