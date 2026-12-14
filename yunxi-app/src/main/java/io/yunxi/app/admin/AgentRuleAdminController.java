package io.yunxi.app.admin;

import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.AgentRule;
import io.yunxi.observability.AdminAuditEvent;
import io.yunxi.observability.AdminAuditSink;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 控制面：租户级工作区规则的管理入口，规则经 ConfigCenter 持久化并跨实例共享。 */
@RestController
@RequestMapping("/v1/admin/rules")
public class AgentRuleAdminController {

    /** 规则真相源。 */
    private final ConfigCenter configCenter;
    /** 管理操作审计出口。 */
    private final AdminAuditSink auditSink;

    public AgentRuleAdminController(ConfigCenter configCenter, AdminAuditSink auditSink) {
        this.configCenter = configCenter;
        this.auditSink = auditSink;
    }

    /** 管理端规则视图。 */
    public record RuleView(String tenantId, String name, String type, String description,
            boolean enabled, String content, String updatedAt) {

        static RuleView from(AgentRule rule) {
            return new RuleView(rule.tenantId(), rule.name(), rule.type().name(), rule.description(),
                    rule.enabled(), rule.content(), rule.updatedAt());
        }
    }

    /** 新增/编辑请求体。 */
    public record RuleRequest(String tenantId, String name, String type, String description,
            boolean enabled, String content) {}

    /** 列出指定租户的全部规则。 */
    @GetMapping
    public ResponseEntity<?> list(@RequestParam String tenantId) {
        ResponseEntity<?> invalid = validateTenant(tenantId);
        if (invalid != null) {
            return invalid;
        }
        return ResponseEntity.ok(configCenter.listAgentRules(tenantId).stream()
                .map(RuleView::from).toList());
    }

    /** 新增规则；同名已存在返回 409，避免误覆盖。 */
    @PostMapping
    public ResponseEntity<?> create(@RequestBody RuleRequest request) {
        ResponseEntity<?> invalid = validate(request);
        if (invalid != null) {
            return invalid;
        }
        if (configCenter.findAgentRule(request.tenantId(), request.name()).isPresent()) {
            return ResponseEntity.status(409).body(Map.of("message", "规则已存在: " + request.name()));
        }
        try {
            AgentRule rule = toRule(request.tenantId(), request.name(), request, Instant.now().toString());
            configCenter.registerAgentRule(rule);
            emit(request.tenantId(), "rule.create", request.name(), "SUCCESS");
            return ResponseEntity.ok(RuleView.from(rule));
        } catch (IllegalArgumentException e) {
            emit(request.tenantId(), "rule.create", request.name(), "FAILURE");
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        }
    }

    /** 编辑规则：路径名称决定目标条目，整份替换。 */
    @PutMapping("/{name}")
    public ResponseEntity<?> update(@PathVariable String name, @RequestBody RuleRequest request) {
        ResponseEntity<?> invalid = validate(request);
        if (invalid != null) {
            return invalid;
        }
        if (configCenter.findAgentRule(request.tenantId(), name).isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        try {
            AgentRule rule = toRule(request.tenantId(), name, request, Instant.now().toString());
            configCenter.registerAgentRule(rule);
            emit(request.tenantId(), "rule.update", name, "SUCCESS");
            return ResponseEntity.ok(RuleView.from(rule));
        } catch (IllegalArgumentException e) {
            emit(request.tenantId(), "rule.update", name, "FAILURE");
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        }
    }

    /** 删除规则。 */
    @DeleteMapping("/{name}")
    public ResponseEntity<?> delete(@PathVariable String name, @RequestParam String tenantId) {
        ResponseEntity<?> invalid = validateTenant(tenantId);
        if (invalid != null) {
            return invalid;
        }
        if (configCenter.findAgentRule(tenantId, name).isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        configCenter.removeAgentRule(tenantId, name);
        emit(tenantId, "rule.delete", name, "SUCCESS");
        return ResponseEntity.ok().build();
    }

    /** 请求必填项、租户登记与类型合法性统一校验。 */
    private ResponseEntity<?> validate(RuleRequest request) {
        if (request == null || isBlank(request.tenantId()) || isBlank(request.name())
                || isBlank(request.type()) || isBlank(request.content())) {
            return ResponseEntity.badRequest().body(Map.of("message", "tenantId/name/type/content 必填"));
        }
        ResponseEntity<?> invalid = validateTenant(request.tenantId());
        if (invalid != null) {
            return invalid;
        }
        try {
            AgentRule.RuleType.parse(request.type());
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        }
        return null;
    }

    /** 租户必须已登记，避免为未知租户写入配置。 */
    private ResponseEntity<?> validateTenant(String tenantId) {
        if (isBlank(tenantId) || configCenter.getTenant(tenantId).isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("message", "租户未登记: " + tenantId));
        }
        return null;
    }

    /** 把请求投影为不可变规则记录。 */
    private static AgentRule toRule(String tenantId, String name, RuleRequest request, String updatedAt) {
        return new AgentRule(tenantId, name, AgentRule.RuleType.parse(request.type()),
                request.description(), request.enabled(), request.content(), updatedAt);
    }

    /** 写操作留审计。 */
    private void emit(String tenantId, String action, String target, String outcome) {
        auditSink.emit(new AdminAuditEvent(Instant.now(), "admin", tenantId, action, target, outcome, Map.of()));
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
