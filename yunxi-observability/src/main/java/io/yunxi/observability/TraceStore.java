package io.yunxi.observability;

import java.time.Instant;
import java.util.List;

/**
 * 可观测平面。轨迹存储接口。运行时写入、智能平面只读读取。yunxi 的 TraceStore 刻意与任何框架命名空间的存储区分开，
 * 使产品平面拥有自己的观测 Schema。
 */
public interface TraceStore {

    /** 写入一条轨迹记录（按 traceId 幂等覆盖）。 */
    void record(TraceRecord record);

    /** 按 traceId 读取单条轨迹；不存在时返回 {@code null}。 */
    TraceRecord read(String traceId);

    /**
     * 按租户 + 可选条件分页查询轨迹列表（创建时间倒序），返回概要投影（不含 spans 正文）。
     *
     * <p>tenantId 由 {@link TraceQuery} 强制非空，实现不得提供跨租户全量查询。</p>
     */
    List<TraceSummary> query(TraceQuery query);

    /**
     * 保留期清理：删除早于 {@code cutoff} 的轨迹行（运维全表操作，不分租户），返回删除行数。
     *
     * <p>实现须幂等：多实例并发执行无害。</p>
     */
    int purgeOlderThan(Instant cutoff);
}
