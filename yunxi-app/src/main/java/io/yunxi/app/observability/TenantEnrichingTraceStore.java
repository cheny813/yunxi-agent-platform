package io.yunxi.app.observability;

import io.yunxi.observability.TraceQuery;
import io.yunxi.observability.TraceRecord;
import io.yunxi.observability.TraceStore;
import io.yunxi.observability.TraceSummary;
import io.yunxi.runtime.tenant.InvocationContext;
import java.util.List;

/**
 * 轨迹出口装饰器：从统一身份上下文注入 tenantId，业务写入点不再手工填租户维度。
 *
 * <p>与 {@link TenantEnrichingAuditSink} 同哲学：{@link TraceRecord#tenantId()} 只由本出口赋值
 * （业务点传空串），避免写入点各自拼装导致字段缺失或格式不一。身份未携带租户（多租户轴关闭的
 * 单租户形态 / 未治理调用方）或未绑定身份时，租户维度归一为默认租户——管理面查询强制 tenantId
 * 必填，空租户轨迹会沦为查询不可达的死数据；默认租户与入站解析的回落语义同源
 * （{@code TenantConfig#defaultTenant()}）。</p>
 *
 * <p>读路径（read / query）原样委托：查询侧的 tenantId 由管理端点强制传入，
 * 不从 ThreadLocal 推断，避免管理面查询被当前请求身份意外收窄。</p>
 */
public final class TenantEnrichingTraceStore implements TraceStore {

    /** 被包装的真实轨迹存储。 */
    private final TraceStore delegate;

    /** 身份未携带租户时的归属租户（与入站解析回落语义同源）。 */
    private final String defaultTenant;

    public TenantEnrichingTraceStore(TraceStore delegate, String defaultTenant) {
        this.delegate = delegate;
        this.defaultTenant = defaultTenant == null || defaultTenant.isBlank() ? "default" : defaultTenant;
    }

    /** 被包装的真实后端，供装配验证与诊断。 */
    public TraceStore delegate() {
        return delegate;
    }

    /** 已有租户则原样透传；否则从身份上下文补租户，仍缺失时归一为默认租户后转发。 */
    @Override
    public void record(TraceRecord record) {
        if (record.tenantId() != null && !record.tenantId().isEmpty()) {
            delegate.record(record);
            return;
        }
        InvocationContext identity = InvocationContext.current();
        String tenant = identity == null ? null : identity.tenantId();
        String resolved = tenant == null || tenant.isEmpty() ? defaultTenant : tenant;
        delegate.record(new TraceRecord(
                record.traceId(), record.userId(), resolved,
                record.sessionId(), record.createdAt(), record.spans()));
    }

    @Override
    public TraceRecord read(String traceId) {
        return delegate.read(traceId);
    }

    @Override
    public List<TraceSummary> query(TraceQuery query) {
        return delegate.query(query);
    }

    /** 保留期清理原样委托：清理是全表运维操作，与租户维度无关。 */
    @Override
    public int purgeOlderThan(java.time.Instant cutoff) {
        return delegate.purgeOlderThan(cutoff);
    }

    /**
     * 关闭时委托关闭被包装的真实后端：Spring 按推断的 destroy 方法名调用本方法，
     * 使异步落库实现在停机前排干写队列（本装饰器自身无状态，关闭即透传）。
     */
    public void close() throws Exception {
        if (delegate instanceof AutoCloseable closeable) {
            closeable.close();
        }
    }
}
