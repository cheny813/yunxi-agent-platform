package io.yunxi.app.admin;

import io.yunxi.config.ConfigCenter;
import io.yunxi.config.ConfigFragment;
import io.yunxi.observability.AdminAuditEvent;
import io.yunxi.observability.AdminAuditSink;
import io.yunxi.runtime.jev.JevPolicy;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * JEV 内容安全策略管理面（管理员职责）：治理策略的读取与热调整。
 *
 * <p>策略唯一真相源是 {@link ConfigCenter} 通用片段（id={@code jev_policy}）；判定消费方
 * （JevGovernanceMiddleware 等）已经逐调用重读该片段，写入后无需任何额外接线即热生效。
 * 写入经 {@link JevPolicy#from} 校验（阈值关系 / hazard 格式非法 400 不落库），支持部分更新
 * （缺省键回落保守默认）；每次变更落管理审计。
 */
@RestController
@RequestMapping("/v1/admin/jev-policy")
public class JevPolicyAdminController {

    /** 策略片段的唯一 id（与消费方 readPolicy 一致）。 */
    public static final String POLICY_FRAGMENT_ID = "jev_policy";
    /** 管理审计事件类型：JEV 策略变更。 */
    public static final String AUDIT_JEV_POLICY_CHANGE = "jev.policy.change";

    /** 日志器：记录片段读取降级。 */
    private static final Logger log = LoggerFactory.getLogger(JevPolicyAdminController.class);

    /** 共享配置中心：策略片段的唯一写入方。 */
    private final ConfigCenter configCenter;
    /** 管理审计出口提供者：可选，缺失时变更不留管理审计（不阻断主链路）。 */
    private final ObjectProvider<AdminAuditSink> auditSinkProvider;

    /** 注入配置中心与审计出口提供者。 */
    public JevPolicyAdminController(ConfigCenter configCenter,
            ObjectProvider<AdminAuditSink> auditSinkProvider) {
        this.configCenter = Objects.requireNonNull(configCenter, "configCenter");
        this.auditSinkProvider = auditSinkProvider;
    }

    /** 当前策略现状：片段内容（缺失时无该键，源为 default）、来源与解析后的生效值。 */
    @GetMapping
    public Map<String, Object> get() {
        Map<String, Object> result = new LinkedHashMap<>();
        Map<String, Object> content = readStoredContent();
        JevPolicy effective = JevPolicy.from(content == null ? Map.of() : content);
        if (content != null) {
            result.put("configured", content);
            result.put("source", "fragment");
        } else {
            result.put("source", "default");
        }
        result.put("effective", effective);
        return result;
    }

    /**
     * 热调整策略：请求体即片段内容（键为 {@code enabled} / {@code check-input} / {@code check-output} /
     * {@code check-trace} / {@code block-enabled} / {@code review-threshold} / {@code action-threshold} /
     * {@code severity-block-threshold} / {@code hazards}，缺省键回落保守默认），校验通过后落片段
     * （消费方逐调用热读生效）→ 审计；非法内容 400 不落库。
     */
    @PutMapping
    public ResponseEntity<Object> put(@RequestBody Map<String, Object> content) {
        if (content == null) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "invalid_request", "message", "请求体不可为空"));
        }
        JevPolicy parsed;
        try {
            parsed = JevPolicy.from(content);
        } catch (RuntimeException invalid) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "invalid_request",
                    "message", String.valueOf(invalid.getMessage())));
        }
        if (!parsed.enabled()) {
            content = new LinkedHashMap<>(content);
            content.put("enabled", false);
        }
        configCenter.registerFragment(new ConfigFragment(POLICY_FRAGMENT_ID, POLICY_FRAGMENT_ID, content));
        emitAudit(parsed);
        return ResponseEntity.ok(parsed);
    }

    /** 读取已存片段内容；片段缺失返回 null（生效值回落保守默认）。 */
    private Map<String, Object> readStoredContent() {
        try {
            return configCenter.getFragment(POLICY_FRAGMENT_ID).content();
        } catch (RuntimeException absent) {
            log.debug("JEV 策略片段缺失，回默认");
            return null;
        }
    }

    /** 变更审计：解析后的生效策略进 payload，供 /v1/admin/audit 追溯。 */
    private void emitAudit(JevPolicy policy) {
        AdminAuditSink sink = auditSinkProvider.getIfAvailable();
        if (sink != null) {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("enabled", policy.enabled());
            payload.put("checkInput", policy.checkInput());
            payload.put("checkOutput", policy.checkOutput());
            payload.put("checkTrace", policy.checkTrace());
            payload.put("blockEnabled", policy.blockEnabled());
            payload.put("reviewThreshold", policy.reviewThreshold());
            payload.put("actionThreshold", policy.actionThreshold());
            payload.put("severityBlockThreshold", policy.severityBlockThreshold());
            payload.put("hazards", policy.hazards());
            sink.emit(new AdminAuditEvent(Instant.now(), "admin", "", AUDIT_JEV_POLICY_CHANGE,
                    POLICY_FRAGMENT_ID, "SUCCESS", Map.copyOf(payload)));
        }
    }
}
