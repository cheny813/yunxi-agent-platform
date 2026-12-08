package io.yunxi.observability;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;

/**
 * 测试与单实例演示用的内存版 {@link TraceStore}。保留插入顺序，使 {@link #recentTraceIds(int)} 稳定且可复现。
 *
 * <p>容量有界：超出上限时淘汰最旧轨迹，防止长驻进程内存无界增长；被淘汰的 traceId 再次写入时重新入序。</p>
 */
public class InMemoryTraceStore implements TraceStore {

    /** 默认容量上限。 */
    static final int DEFAULT_MAX_RECORDS = 1024;

    /** 轨迹正文表：key=traceId，value=轨迹记录。 */
    private final Map<String, TraceRecord> store = new ConcurrentHashMap<>();
    /** 插入顺序队列：按写入先后保存 traceId，供 recentTraceIds 回放。 */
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

    /** 按插入顺序（新→旧）返回最近 {@code limit} 条轨迹 id；{@code limit<=0} 返回空列表。 */
    @Override
    public List<String> recentTraceIds(int limit) {
        List<String> out = new ArrayList<>();
        for (Iterator<String> it = order.descendingIterator(); it.hasNext();) {
            if (out.size() >= limit) {
                break;
            }
            out.add(it.next());
        }
        return out;
    }

    /** 按租户 + 可选条件查询，创建时间倒序；先过滤再排序，避免对全量做无谓排序。 */
    @Override
    public List<TraceRecord> query(TraceQuery query) {
        return store.values().stream()
                .filter(query::matches)
                .sorted((a, b) -> {
                    if (a.createdAt() == null) return b.createdAt() == null ? 0 : 1;
                    if (b.createdAt() == null) return -1;
                    return b.createdAt().compareTo(a.createdAt());
                })
                .skip(query.offset())
                .limit(query.limit())
                .toList();
    }
}
