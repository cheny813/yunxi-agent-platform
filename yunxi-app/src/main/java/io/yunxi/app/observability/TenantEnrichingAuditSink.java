package io.yunxi.app.observability;

import io.yunxi.observability.AuditEvent;
import io.yunxi.observability.AuditSink;
import io.yunxi.runtime.tenant.InvocationContext;
import java.util.Map;

/**
 * 审计出口装饰器：从统一身份上下文注入 tenantId，业务写入点不再手工在 payload 里塞租户。
 *
 * <p>这是租户维度的单一真相源——{@link AuditEvent#tenantId()} 只由本出口赋值（业务点传入空串），
 * 避免 12+ 个写入点各自拼装导致字段缺失或格式不一。未绑定身份时留空串，不丢事件。</p>
 */
public final class TenantEnrichingAuditSink implements AuditSink {

    /** 被包装的真实审计出口。 */
    private final AuditSink delegate;

    /** 包装指定审计出口构造租户富化装饰器。 */
    public TenantEnrichingAuditSink(AuditSink delegate) {
        this.delegate = delegate;
    }

    /** 被包装的真实后端，供装配验证与诊断。 */
    public AuditSink delegate() {
        return delegate;
    }

    /** 事件已有租户则原样透传；否则从身份上下文补 tenantId（未绑定为空串）后转发。 */
    @Override
    public void emit(AuditEvent event) {
        if (event.tenantId() != null && !event.tenantId().isEmpty()) {
            delegate.emit(event);
            return;
        }
        InvocationContext identity = InvocationContext.current();
        String tenant = identity != null ? identity.tenantId() : null;
        String resolved = tenant == null ? "" : tenant;
        delegate.emit(new AuditEvent(event.type(), event.actor(), resolved, event.at(), event.payload()));
    }
}
