package io.yunxi.app.admin;

import io.yunxi.app.AgentCapabilityChangeNotifier;
import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.CustomAgentDefinition;
import io.yunxi.definition.CustomAgentVersion;
import io.yunxi.definition.YamlSpecCodec;
import io.yunxi.observability.AdminAuditEvent;
import io.yunxi.observability.AdminAuditSink;
import io.yunxi.runtime.CustomAgentCatalog;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 控制面：自定义 Agent 的 IDE 式编辑、发布、回滚与摘除。 */
@RestController
@RequestMapping("/v1/admin/custom-agents")
public class CustomAgentAdminController {

    private final CustomAgentCatalog catalog;
    private final AgentCapabilityChangeNotifier capabilityNotifier;
    private final ConfigCenter configCenter;
    private final AdminAuditSink auditSink;
    private final YamlSpecCodec codec = new YamlSpecCodec();

    public CustomAgentAdminController(CustomAgentCatalog catalog,
            AgentCapabilityChangeNotifier capabilityNotifier,
            ConfigCenter configCenter, AdminAuditSink auditSink) {
        this.catalog = catalog;
        this.capabilityNotifier = capabilityNotifier;
        this.configCenter = configCenter;
        this.auditSink = auditSink;
    }

    /** 编辑请求：localName 决定命名空间，yaml 为完整 AgentSpec。 */
    public record SaveRequest(String tenantId, String localName, String yaml, String operator) {}

    /** 发布 / 回滚 / 摘除请求体。 */
    public record OperationRequest(String operator, String note) {}

    /** 保存草稿，不改动运行时装配。 */
    @PostMapping
    public ResponseEntity<CustomAgentDefinition> save(@RequestBody SaveRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("request 必填");
        }
        String operator = operator();
        requireRegisteredTenant(request.tenantId());
        String target = CustomAgentDefinition.customAgentId(request.tenantId(), request.localName());
        try {
            CustomAgentDefinition saved = catalog.save(new CustomAgentCatalog.SaveRequest(
                    request.tenantId(), request.localName(), request.yaml(), operator));
            emit(request.tenantId(), "custom_agent.save", saved.agentId(), "SUCCESS", operator);
            return ResponseEntity.ok(saved);
        } catch (RuntimeException e) {
            emit(request.tenantId(), "custom_agent.save", target, "FAILURE", operator);
            throw e;
        }
    }

    /** 发布后精确重建本实例目标 Agent；跨实例经配置中心广播最终一致。 */
    @PostMapping("/{agentId}/publish")
    public ResponseEntity<CustomAgentDefinition> publish(
            @PathVariable String agentId, @RequestBody(required = false) OperationRequest request) {
        String tenantId = CustomAgentDefinition.tenantIdOf(agentId);
        requireRegisteredTenant(tenantId);
        String operator = operator();
        try {
            CustomAgentDefinition published = catalog.publish(agentId, operator,
                    request == null ? null : request.note());
            capabilityNotifier.notifyChanged(agentId);
            emit(tenantId, "custom_agent.publish", agentId, "SUCCESS", operator);
            return ResponseEntity.ok(published);
        } catch (RuntimeException e) {
            emit(tenantId, "custom_agent.publish", agentId, "FAILURE", operator);
            throw e;
        }
    }

    /** 回滚到指定历史版本并精确重建。 */
    @PostMapping("/{agentId}/rollback/{version}")
    public ResponseEntity<CustomAgentDefinition> rollback(
            @PathVariable String agentId, @PathVariable int version,
            @RequestBody(required = false) OperationRequest request) {
        String tenantId = CustomAgentDefinition.tenantIdOf(agentId);
        requireRegisteredTenant(tenantId);
        String operator = operator();
        try {
            CustomAgentDefinition restored = catalog.rollback(agentId, version, operator,
                    request == null ? null : request.note());
            capabilityNotifier.notifyChanged(agentId);
            emit(tenantId, "custom_agent.rollback", agentId, "SUCCESS", operator);
            return ResponseEntity.ok(restored);
        } catch (RuntimeException e) {
            emit(tenantId, "custom_agent.rollback", agentId, "FAILURE", operator);
            throw e;
        }
    }

    /** 列出指定租户的全部自定义 Agent head。 */
    @GetMapping
    public ResponseEntity<List<CustomAgentDefinition>> list(@RequestParam String tenantId) {
        requireRegisteredTenant(tenantId);
        return ResponseEntity.ok(catalog.list(tenantId));
    }

    /** 查看当前定义 YAML（历史版本由 versions 接口提供元数据）。 */
    @GetMapping(value = "/{agentId}/definition", produces = "application/x-yaml;charset=UTF-8")
    public ResponseEntity<String> definition(@PathVariable String agentId) {
        return catalog.list(CustomAgentDefinition.tenantIdOf(agentId)).stream()
                .filter(item -> agentId.equals(item.agentId()))
                .findFirst()
                .map(item -> item.rawYaml() == null || item.rawYaml().isBlank()
                        ? ResponseEntity.ok(codec.encode(item.spec()))
                        : ResponseEntity.ok(item.rawYaml()))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /** 列出版本历史。 */
    @GetMapping("/{agentId}/versions")
    public ResponseEntity<List<CustomAgentVersion>> versions(@PathVariable String agentId) {
        return ResponseEntity.ok(catalog.listVersions(agentId));
    }

    /** 摘除定义与版本历史。 */
    @DeleteMapping("/{agentId}")
    public ResponseEntity<Void> remove(
            @PathVariable String agentId, @RequestBody(required = false) OperationRequest request) {
        String tenantId = CustomAgentDefinition.tenantIdOf(agentId);
        requireRegisteredTenant(tenantId);
        String operator = operator();
        try {
            catalog.remove(agentId);
            capabilityNotifier.notifyChanged(agentId);
            emit(tenantId, "custom_agent.remove", agentId, "SUCCESS", operator);
            return ResponseEntity.ok().build();
        } catch (RuntimeException e) {
            emit(tenantId, "custom_agent.remove", agentId, "FAILURE", operator);
            throw e;
        }
    }

    /** 操作者取认证主体，请求体中的 operator 不能被用来冒充他人。 */
    private static String operator() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getName() != null
                && !authentication.getName().isBlank()) {
            return authentication.getName();
        }
        return "admin";
    }

    /** 租户必须已登记，避免写到未登记的自定义 Agent 命名空间。 */
    private void requireRegisteredTenant(String tenantId) {
        if (tenantId == null || tenantId.isBlank() || configCenter.getTenant(tenantId).isEmpty()) {
            throw new IllegalArgumentException("租户未登记: " + tenantId);
        }
    }

    /** 自定义 Agent 管理操作留控制面审计。 */
    private void emit(String tenantId, String action, String target, String outcome, String operator) {
        auditSink.emit(new AdminAuditEvent(Instant.now(), operator, tenantId, action, target, outcome, Map.of()));
    }

    /** 管线拒绝统一映射为 400，并保留原始拒绝理由。 */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<java.util.Map<String, Object>> handleRejected(IllegalArgumentException e) {
        return ResponseEntity.badRequest()
                .body(java.util.Map.of("error", "invalid_request", "message", e.getMessage()));
    }
}
