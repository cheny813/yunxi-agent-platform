package io.yunxi.app.config;

import io.yunxi.config.ConfigCenter;
import io.yunxi.config.ConfigFragment;
import io.yunxi.observability.AdminAuditEvent;
import io.yunxi.observability.AdminAuditSink;
import io.yunxi.runtime.middleware.ResilienceThresholds;
import io.yunxi.runtime.middleware.ResilienceThresholdsHolder;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * resilience 阈值管理面（管理员职责）：限流 / 熔断阈值的读取与热调整。
 *
 * <p>阈值唯一真相源是 {@link ConfigCenter} 通用片段（id={@code resilience_thresholds}，缺失回落 yml
 * 装配默认），写入后经既有跨实例失效广播驱动全部实例热生效（本实例同步应用）。请求体与片段内容走
 * 同一校验入口（{@link ResilienceThresholdsManager#validate}），坏配置不落库；每次变更落管理审计。
 */
@RestController
@RequestMapping("/v1/admin/resilience")
public class ResilienceAdminController {

    /** 管理审计事件类型：韧性阈值变更。 */
    public static final String AUDIT_RESILIENCE_CHANGE = "resilience.change";

    /** 阈值片段装载器：配置读取与本实例应用的唯一出入口。 */
    private final ResilienceThresholdsManager manager;
    /** 共享配置中心：阈值片段的唯一写入方。 */
    private final ConfigCenter configCenter;
    /** 阈值持有者：本实例即时应用目标。 */
    private final ResilienceThresholdsHolder holder;
    /** 管理审计出口提供者：可选，缺失时变更不留管理审计（不阻断主链路）。 */
    private final ObjectProvider<AdminAuditSink> auditSinkProvider;

    /** 注入装载器、配置中心、持有者与审计出口提供者。 */
    public ResilienceAdminController(ResilienceThresholdsManager manager, ConfigCenter configCenter,
            ResilienceThresholdsHolder holder, ObjectProvider<AdminAuditSink> auditSinkProvider) {
        this.manager = Objects.requireNonNull(manager, "manager");
        this.configCenter = Objects.requireNonNull(configCenter, "configCenter");
        this.holder = Objects.requireNonNull(holder, "holder");
        this.auditSinkProvider = auditSinkProvider;
    }

    /** 阈值调整请求体：五个字段必填（与片段内容同构）。 */
    public record ResilienceRequest(
            Integer slidingWindowSize,
            Integer failureRateThreshold,
            Integer limitForPeriod,
            Integer limitRefreshSeconds,
            Integer waitOpenSeconds) {
    }

    /** 当前阈值现状：片段配置值（缺失时无该键）、生效值与来源。 */
    @GetMapping
    public Map<String, Object> get() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("effective", ResilienceThresholdsManager.toContent(holder.get()));
        if (manager.configured().isPresent()) {
            result.put("configured",
                    ResilienceThresholdsManager.toContent(manager.configured().orElseThrow()));
            result.put("source", "fragment");
        } else {
            result.put("source", "fallback");
        }
        return result;
    }

    /** 热调整阈值：校验 → 落片段（广播生效）→ 本实例即时应用 → 审计；非法参数 400 不落库。 */
    @PutMapping
    public ResponseEntity<Object> put(@RequestBody ResilienceRequest request) {
        if (request == null || request.slidingWindowSize() == null || request.failureRateThreshold() == null
                || request.limitForPeriod() == null || request.limitRefreshSeconds() == null
                || request.waitOpenSeconds() == null) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "invalid_request",
                    "message", "五个阈值字段全部必填"));
        }
        ResilienceThresholds thresholds;
        try {
            thresholds = ResilienceThresholdsManager.validate(Map.of(
                    "slidingWindowSize", request.slidingWindowSize(),
                    "failureRateThreshold", request.failureRateThreshold(),
                    "limitForPeriod", request.limitForPeriod(),
                    "limitRefreshSeconds", request.limitRefreshSeconds(),
                    "waitOpenSeconds", request.waitOpenSeconds()));
        } catch (RuntimeException invalid) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "invalid_request",
                    "message", String.valueOf(invalid.getMessage())));
        }
        configCenter.registerFragment(new ConfigFragment(
                ResilienceThresholdsManager.FRAGMENT_ID,
                ResilienceThresholdsManager.FRAGMENT_KIND,
                ResilienceThresholdsManager.toContent(thresholds)));
        holder.set(thresholds);
        emitAudit(thresholds);
        return ResponseEntity.ok(ResilienceThresholdsManager.toContent(thresholds));
    }

    /** 变更审计：新阈值进 payload，供 /v1/admin/audit 追溯。 */
    private void emitAudit(ResilienceThresholds thresholds) {
        AdminAuditSink sink = auditSinkProvider.getIfAvailable();
        if (sink != null) {
            Map<String, Object> payload = ResilienceThresholdsManager.toContent(thresholds);
            sink.emit(new AdminAuditEvent(Instant.now(), "admin", "", AUDIT_RESILIENCE_CHANGE,
                    "resilience_thresholds", "SUCCESS", Map.copyOf(payload)));
        }
    }
}
