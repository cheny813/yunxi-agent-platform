package io.yunxi.app.observability;

import static org.assertj.core.api.Assertions.assertThat;

import io.yunxi.observability.AuditEvent;
import io.yunxi.observability.InMemoryAuditSink;
import io.yunxi.runtime.tenant.InvocationContext;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** 审计租户维度单一真相源契约：出口从 InvocationContext 注入，业务点不手工填。 */
class TenantEnrichingAuditSinkTest {

    @AfterEach
    void clear() {
        InvocationContext.clear();
    }

    @Test
    void injectsTenantFromInvocationContext() {
        InMemoryAuditSink inner = new InMemoryAuditSink();
        TenantEnrichingAuditSink sink = new TenantEnrichingAuditSink(inner);
        InvocationContext.attach(new InvocationContext("t1", null, "u1", null, null, Map.of()));

        sink.emit(new AuditEvent("agent.invoke", "u1", Instant.now(), Map.of("agentId", "a1")));

        assertThat(inner.all()).hasSize(1);
        assertThat(inner.all().get(0).tenantId()).isEqualTo("t1");
    }

    @Test
    void unboundIdentityLeavesTenantEmptyWithoutDroppingEvent() {
        InMemoryAuditSink inner = new InMemoryAuditSink();
        TenantEnrichingAuditSink sink = new TenantEnrichingAuditSink(inner);
        InvocationContext.clear();

        sink.emit(new AuditEvent("platform.event", "system", Instant.now(), Map.of()));

        assertThat(inner.all()).hasSize(1);
        assertThat(inner.all().get(0).tenantId()).isEmpty();
    }

    @Test
    void explicitTenantIsPreserved() {
        InMemoryAuditSink inner = new InMemoryAuditSink();
        TenantEnrichingAuditSink sink = new TenantEnrichingAuditSink(inner);
        InvocationContext.attach(new InvocationContext("t1", null, "u1", null, null, Map.of()));

        sink.emit(new AuditEvent("explicit", "u1", "t2", Instant.now(), Map.of()));

        assertThat(inner.all().get(0).tenantId()).isEqualTo("t2");
    }
}
