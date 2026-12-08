package io.yunxi.app;

import io.yunxi.runtime.NoSuchAgentException;
import io.yunxi.runtime.tenant.ApplicationNotServiceableException;
import io.yunxi.runtime.tenant.TenantNotServiceableException;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 租户 / 应用准入拒绝的 HTTP 语义映射（单一全局处理器）。
 *
 * <p>停用 / 归档是"资源存在但当前不可服务"，映射 {@link HttpStatus#LOCKED}（423）而非 500——
 * 拒绝语义本身正确（fail-closed），但 500 会误导运维当作服务故障排查。
 * 不同入口（ChatCompletions / AG-UI / A2A / Web）共用同一映射，避免状态码语义分散多处。</p>
 */
@RestControllerAdvice
public class TenantLifecycleExceptionHandler {

    /** 应用不可服务（SUSPENDED / ARCHIVED）→ 423 + 稳定错误码。 */
    @ExceptionHandler(ApplicationNotServiceableException.class)
    public ResponseEntity<Map<String, Object>> handleApplication(ApplicationNotServiceableException e) {
        return ResponseEntity.status(HttpStatus.LOCKED).body(Map.of(
                "error", "application_not_serviceable",
                "message", e.getMessage()));
    }

    /** 租户越权取用 Agent → 404 NO_AGENT，与四协议既有对外语义一致。 */
    @ExceptionHandler(NoSuchAgentException.class)
    public ResponseEntity<Map<String, Object>> handleNoSuchAgent(NoSuchAgentException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of(
                "error", "no_agent",
                "message", e.getMessage()));
    }

    /** 租户不可服务（SUSPENDED / ARCHIVED）→ 423 + 稳定错误码。 */
    @ExceptionHandler(TenantNotServiceableException.class)
    public ResponseEntity<Map<String, Object>> handleTenant(TenantNotServiceableException e) {
        return ResponseEntity.status(HttpStatus.LOCKED).body(Map.of(
                "error", "tenant_not_serviceable",
                "message", e.getMessage()));
    }
}
