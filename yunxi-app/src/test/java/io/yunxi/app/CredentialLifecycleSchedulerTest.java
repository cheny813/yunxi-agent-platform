package io.yunxi.app;

import static org.assertj.core.api.Assertions.assertThat;

import io.yunxi.config.InMemoryConfigCenter;
import io.yunxi.definition.ApplicationCredential;
import io.yunxi.definition.ApplicationCredentialStatus;
import io.yunxi.definition.RegisteredApplication;
import io.yunxi.observability.AdminAuditEvent;
import io.yunxi.observability.AdminAuditQuery;
import io.yunxi.observability.InMemoryAdminAuditSink;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.Test;

/**
 * 凭证生命周期事件的落点契约。
 *
 * <p>平台只有管理审计面带读端（{@code GET /v1/admin/audit}），管理控制台的「凭证生命周期事件」
 * 面板按 {@code tenantId=system} 查询该面。因此过期吊销事件必须写进管理审计面、归属 system，
 * 否则事件只落在无读端的运行时审计汇里，面板永远为空。</p>
 */
class CredentialLifecycleSchedulerTest {

    @Test
    void expiredCredentialIsAuditedOnAdminPlane() {
        InMemoryConfigCenter config = new InMemoryConfigCenter();
        config.registerApplication(RegisteredApplication.active("app1", "tenant-a", "App"));
        config.registerCredential(expiredCredential());
        InMemoryAdminAuditSink sink = new InMemoryAdminAuditSink();

        CredentialLifecycleScheduler scheduler = new CredentialLifecycleScheduler(
                new CredentialLifecycleScheduler.ConfigCenterHolder(config), sink);
        scheduler.scan();

        AdminAuditEvent lifecycle = sink.snapshot().stream()
                .filter(event -> "credential.lifecycle".equals(event.action()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("过期凭证未产生 credential.lifecycle 审计事件"));
        assertThat(lifecycle.tenantId()).isEqualTo("system");
        assertThat(lifecycle.operator()).isEqualTo("system");
        assertThat(lifecycle.outcome()).isEqualTo("SUCCESS");
        assertThat(lifecycle.target()).isEqualTo("app1:k1");

        // 读端：管理面按 tenantId=system 查得到该事件（面板依赖此查询）。
        assertThat(sink.query(AdminAuditQuery.of("system", 0, 200)))
                .extracting(AdminAuditEvent::action)
                .contains("credential.lifecycle");
    }

    /** 已过期且仍可服务（ACTIVE）的凭证。 */
    private static ApplicationCredential expiredCredential() {
        ApplicationCredential fresh = ApplicationCredential.active("app1", "k1", "px", "hash");
        return new ApplicationCredential(fresh.appId(), fresh.keyId(), fresh.keyPrefix(), fresh.secretHash(),
                ApplicationCredentialStatus.ACTIVE, null, fresh.createdAt(), fresh.updatedAt(),
                Instant.now().minus(1, ChronoUnit.DAYS).toString());
    }
}
