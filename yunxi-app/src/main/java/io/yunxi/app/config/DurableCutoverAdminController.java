package io.yunxi.app.config;

import io.yunxi.app.DurableCutoverPolicy;
import io.yunxi.app.DurableCutoverPolicyHolder;
import io.yunxi.config.ConfigCenter;
import io.yunxi.config.ConfigFragment;
import io.yunxi.observability.AdminAuditEvent;
import io.yunxi.observability.AdminAuditSink;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 灰度切流管理面（管理员职责）：租户级 Durable 切流真相源是 {@link ConfigCenter} 通用片段
 * （id={@code durable_cutover}，缺失回落启动 yml 种子）。写入后经既有跨实例广播驱动全部实例热生效，
 * 本实例同步换引用；每次变更落管理审计。
 */
@RestController
@ConditionalOnProperty(prefix = "yunxi.durable", name = "enabled", havingValue = "true")
@RequestMapping("/v1/admin/durable/cutover")
public class DurableCutoverAdminController {

    /** 管理审计事件类型：切流策略变更。 */
    public static final String AUDIT_CUTOVER_CHANGE = "durable.cutover.change";

    /** 切流片段装载器：配置读取的唯一出入口。 */
    private final DurableCutoverManager manager;
    /** 共享配置中心：片段唯一写入方。 */
    private final ConfigCenter configCenter;
    /** 切流策略持有者：本实例即时生效目标。 */
    private final DurableCutoverPolicyHolder holder;
    /** 管理审计出口提供者（可选，缺失不阻断主链路）。 */
    private final ObjectProvider<AdminAuditSink> auditSinkProvider;

    /** 注入装载器、配置中心、持有者与审计出口。 */
    public DurableCutoverAdminController(DurableCutoverManager manager, ConfigCenter configCenter,
            DurableCutoverPolicyHolder holder, ObjectProvider<AdminAuditSink> auditSinkProvider) {
        this.manager = Objects.requireNonNull(manager, "manager");
        this.configCenter = Objects.requireNonNull(configCenter, "configCenter");
        this.holder = Objects.requireNonNull(holder, "holder");
        this.auditSinkProvider = auditSinkProvider;
    }

    /** 切流请求体：与片段内容同构。 */
    public record CutoverRequest(Boolean allTenants, List<String> tenantIds) {}

    /** 当前切流现状：生效策略、配置值与来源。 */
    @GetMapping
    public Map<String, Object> get() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("effective", DurableCutoverManager.toContent(holder.get()));
        if (manager.configured().isPresent()) {
            result.put("configured", DurableCutoverManager.toContent(manager.configured().orElseThrow()));
            result.put("source", "fragment");
        } else {
            result.put("source", "fallback");
        }
        return result;
    }

    /** 热切流：校验 → 落片段（广播生效）→ 本实例即时换引用 → 审计；非法参数 400 不落库。 */
    @PutMapping
    public ResponseEntity<Object> put(@RequestBody CutoverRequest request) {
        if (request == null || request.allTenants() == null || request.tenantIds() == null) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "invalid_request",
                    "message", "allTenants 与 tenantIds 必填"));
        }
        DurableCutoverPolicy policy;
        try {
            policy = DurableCutoverManager.validate(Map.of(
                    "allTenants", request.allTenants(),
                    "tenantIds", request.tenantIds()));
        } catch (RuntimeException invalid) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "invalid_request",
                    "message", String.valueOf(invalid.getMessage())));
        }
        Map<String, Object> content = DurableCutoverManager.toContent(policy);
        configCenter.registerFragment(new ConfigFragment(
                DurableCutoverManager.FRAGMENT_ID, DurableCutoverManager.FRAGMENT_KIND, content));
        holder.set(policy);
        emitAudit(policy);
        return ResponseEntity.ok(content);
    }

    /** 变更审计：新切流策略进 payload，供 /v1/admin/audit 追溯。 */
    private void emitAudit(DurableCutoverPolicy policy) {
        AdminAuditSink sink = auditSinkProvider.getIfAvailable();
        if (sink != null) {
            sink.emit(new AdminAuditEvent(Instant.now(), "admin", "", AUDIT_CUTOVER_CHANGE,
                    DurableCutoverManager.FRAGMENT_ID, "SUCCESS",
                    Map.copyOf(DurableCutoverManager.toContent(policy))));
        }
    }
}
