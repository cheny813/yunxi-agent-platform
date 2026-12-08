package io.yunxi.observability;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** 内存管理审计出口（单实例调试与测试用；生产由 MySQL 落库实现替代）。 */
public class InMemoryAdminAuditSink implements AdminAuditSink {

    /** 进程内事件列表：CopyOnWriteArrayList 适配读多写少的审计快照场景。 */
    private final List<AdminAuditEvent> events = new CopyOnWriteArrayList<>();

    /** 追加一条管理审计事件到进程内列表。 */
    @Override
    public void emit(AdminAuditEvent event) {
        events.add(event);
    }

    /** 返回不可变快照。 */
    public List<AdminAuditEvent> snapshot() {
        return List.copyOf(events);
    }

    /** 按租户 + 可选条件分页查询，时间倒序；先过滤再排序，避免对全量做无谓排序。 */
    @Override
    public List<AdminAuditEvent> query(AdminAuditQuery query) {
        return events.stream()
                .filter(query::matches)
                .sorted((a, b) -> b.at().compareTo(a.at()))
                .skip(query.offset())
                .limit(query.limit())
                .toList();
    }
}
