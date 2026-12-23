package io.yunxi.app.admin;

import io.yunxi.app.AgentCapabilityChangeNotifier;
import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.AgentPermissionRule;
import io.yunxi.definition.AgentPermissionRuleset;
import io.yunxi.definition.PermissionRuleBehavior;
import io.yunxi.observability.AdminAuditEvent;
import io.yunxi.observability.AdminAuditSink;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * HITL 长期权限规则复核面：管理员查询与撤销某 Agent 的裁决沉淀规则
 * （{@code /v1/admin/**} 统一认证兜底，仅 ROLE_PLATFORM_ADMIN）。
 *
 * <p>规则的唯一真相源是 ConfigCenter（kind {@code permission_rule}）；撤销 = 等价规则
 * （同 toolName + ruleContent + behavior）从规则集移除，规则集清空后整体摘除条目；
 * 每次撤销落 {@code permission.rule.change} 审计并触发热重建，使变更在构建期合并生效。
 * 与 respond 沉淀（{@code DurableAdminController#respond}）共用同一审计 action，
 * 供 {@code /v1/admin/audit} 按 action 关联查询完整变更史。</p>
 */
@RestController
@RequestMapping("/v1/admin/agents/{agentId}/permission-rules")
public class PermissionRuleAdminController {

    private final ConfigCenter configCenter;
    private final AgentCapabilityChangeNotifier capabilityNotifier;
    private final ObjectProvider<AdminAuditSink> auditSinkProvider;
    private final ObjectProvider<io.yunxi.observability.MetricRegistry> metricsProvider;

    public PermissionRuleAdminController(ConfigCenter configCenter,
            AgentCapabilityChangeNotifier capabilityNotifier,
            ObjectProvider<AdminAuditSink> auditSinkProvider,
            ObjectProvider<io.yunxi.observability.MetricRegistry> metricsProvider) {
        this.configCenter = configCenter;
        this.capabilityNotifier = capabilityNotifier;
        this.auditSinkProvider = auditSinkProvider;
        this.metricsProvider = metricsProvider;
    }

    /** 列出该 Agent 当前生效的长期规则（无规则集时返回空清单）。 */
    @GetMapping
    public ResponseEntity<?> list(
            @PathVariable String agentId,
            @RequestParam(name = "tenantId") String tenantId) {
        requireTenantId(tenantId);
        return ResponseEntity.ok(configCenter.getPermissionRuleset(agentId)
                .map(AgentPermissionRuleset::rules)
                .orElse(List.of()));
    }

    /**
     * 撤销一条规则：按 toolName + behavior 定位等价规则移除；规则集清空后摘除 ConfigCenter 条目。
     * 撤销不存在的规则返回 404，不产生空写与多余热重建。
     */
    @DeleteMapping
    public ResponseEntity<?> revoke(
            @PathVariable String agentId,
            @RequestParam(name = "tenantId") String tenantId,
            @RequestParam(name = "toolName") String toolName,
            @RequestParam(name = "behavior") String behavior) {
        requireTenantId(tenantId);
        if (toolName == null || toolName.isBlank()) {
            throw new IllegalArgumentException("toolName 必填（撤销目标工具）");
        }
        PermissionRuleBehavior behaviorValue = parseBehavior(behavior);
        AgentPermissionRuleset existing = configCenter.getPermissionRuleset(agentId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "该 Agent 无长期规则集（agentId=" + agentId + "）"));
        // 复用规则自身的等价性键（toolName + ruleContent + behavior），与沉淀路径同一判定口径。
        AgentPermissionRule target = new AgentPermissionRule(tenantId, agentId, toolName,
                behaviorValue, null, Instant.now().toString(), "admin");
        synchronized (ruleSetLocks.computeIfAbsent(agentId, key -> new Object())) {
            List<AgentPermissionRule> remaining = existing.rules().stream()
                    .filter(rule -> !rule.dedupeKey().equals(target.dedupeKey()))
                    .toList();
            if (remaining.size() == existing.rules().size()) {
                return ResponseEntity.notFound().build();
            }
            if (remaining.isEmpty()) {
                configCenter.removePermissionRuleset(agentId);
            } else {
                configCenter.registerPermissionRuleset(
                        new AgentPermissionRuleset(agentId, remaining, Instant.now().toString()));
            }
        }
        io.yunxi.observability.MetricRegistry registry = metricsProvider.getIfAvailable();
        if (registry != null) {
            registry.incrementCounter("permission.rule.revoke");
        }
        emitRevokeAudit(tenantId, agentId, toolName, behaviorValue.name());
        capabilityNotifier.notifyChanged(agentId);
        return ResponseEntity.ok(Map.of("revoked", true));
    }

    /** 管理面写操作必须显式携带租户标识，缺失直接拒绝。 */
    private static void requireTenantId(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("tenantId 必填");
        }
    }

    /** behavior 仅接受 ALLOW / DENY（账本沉淀只产生这两种，撤销目标必须与之一致）。 */
    private static PermissionRuleBehavior parseBehavior(String behavior) {
        if (!"ALLOW".equals(behavior) && !"DENY".equals(behavior)) {
            throw new IllegalArgumentException("behavior 仅接受 ALLOW / DENY");
        }
        return PermissionRuleBehavior.valueOf(behavior);
    }

    /** 撤销审计：与沉淀共用 {@code permission.rule.change} action，关联查询完整变更史。 */
    private void emitRevokeAudit(String tenantId, String agentId, String toolName, String behavior) {
        AdminAuditSink sink = auditSinkProvider.getIfAvailable();
        if (sink != null) {
            sink.emit(new AdminAuditEvent(Instant.now(), "admin", tenantId,
                    "permission.rule.change", agentId + "/" + toolName, "SUCCESS",
                    Map.of("agentId", agentId, "toolName", toolName,
                            "behavior", behavior, "operation", "revoke")));
        }
    }

    /** 非法参数（tenantId 缺失 / behavior 越界 / 规则集不存在）统一映射 400，带拒绝理由。 */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> handleRejected(IllegalArgumentException error) {
        return ResponseEntity.badRequest()
                .body(Map.of("error", "invalid_request", "message", String.valueOf(error.getMessage())));
    }

    /**
     * 规则集读-改-写的 per-agentId 串行化锁条（与 respond 沉淀同款）：进程内并发撤销 / 沉淀
     * 同一 Agent 时串行执行读-改-写段，防止整份覆盖写丢；跨实例由 ConfigCenter 失效广播最终一致。
     */
    private final java.util.concurrent.ConcurrentHashMap<String, Object> ruleSetLocks =
            new java.util.concurrent.ConcurrentHashMap<>();
}
