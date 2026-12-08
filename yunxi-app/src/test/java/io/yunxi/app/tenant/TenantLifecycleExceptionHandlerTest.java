package io.yunxi.app.tenant;

import static org.assertj.core.api.Assertions.assertThat;

import io.yunxi.app.TenantLifecycleExceptionHandler;
import io.yunxi.definition.ApplicationStatus;
import io.yunxi.definition.TenantStatus;
import io.yunxi.runtime.NoSuchAgentException;
import io.yunxi.runtime.tenant.ApplicationNotServiceableException;
import io.yunxi.runtime.tenant.TenantNotServiceableException;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/**
 * 准入拒绝异常的 HTTP 语义契约：停用/归档是"资源存在但当前不可服务"，映射 423 Locked
 * 而非 500（真实 E2E 曾观测到 500，拒绝语义正确但状态码误导运维）。
 */
class TenantLifecycleExceptionHandlerTest {

    private final TenantLifecycleExceptionHandler handler = new TenantLifecycleExceptionHandler();

    @Test
    void applicationSuspended_maps423WithStableErrorCode() {
        ResponseEntity<Map<String, Object>> response = handler.handleApplication(
                new ApplicationNotServiceableException("app-e2e", ApplicationStatus.SUSPENDED));
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.LOCKED);
        assertThat(response.getBody()).containsEntry("error", "application_not_serviceable");
        assertThat(response.getBody().get("message").toString()).contains("app-e2e");
    }

    @Test
    void agentNotAllocated_maps404WithStableErrorCode() {
        ResponseEntity<Map<String, Object>> response = handler.handleNoSuchAgent(
                new NoSuchAgentException("a2"));
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody()).containsEntry("error", "no_agent");
        assertThat(response.getBody().get("message").toString()).contains("a2");
    }

    @Test
    void tenantArchived_maps423WithStableErrorCode() {
        ResponseEntity<Map<String, Object>> response = handler.handleTenant(
                new TenantNotServiceableException("t-e2e", TenantStatus.ARCHIVED));
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.LOCKED);
        assertThat(response.getBody()).containsEntry("error", "tenant_not_serviceable");
        assertThat(response.getBody().get("message").toString()).contains("t-e2e");
    }
}
