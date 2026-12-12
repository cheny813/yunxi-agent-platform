package io.yunxi.app.admin;

import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.CapabilityFragment;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 控制平面：能力片段注册与回读。
 *
 * <p>写入唯一入口是 {@link ConfigCenter#registerCapabilityFragment}：同租户同标识同版本内容不可变，
 * 冲突由配置中心拒绝。片段本体只在配置中心保存，编译产物只保存版本引用，避免两处真相。</p>
 */
@RestController
@RequestMapping("/v1/admin/capability-fragments")
public class CapabilityFragmentAdminController {

    /** 共享配置中心：能力片段的唯一写入与读取入口。 */
    private final ConfigCenter configCenter;
    /** 管理审计出口：记录片段注册操作。 */
    private final io.yunxi.observability.AdminAuditSink auditSink;

    /** 注入配置中心与审计出口构造能力片段管理控制器。 */
    public CapabilityFragmentAdminController(ConfigCenter configCenter,
            io.yunxi.observability.AdminAuditSink auditSink) {
        this.configCenter = configCenter;
        this.auditSink = auditSink;
    }

    /** 注册一个不可变能力片段版本；租户未登记 400，版本冲突由配置中心拒绝。 */
    @PutMapping
    public ResponseEntity<?> register(@RequestBody CapabilityFragment fragment) {
        if (fragment == null || fragment.tenantId() == null || fragment.tenantId().isBlank()
                || fragment.fragmentId() == null || fragment.fragmentId().isBlank()) {
            return ResponseEntity.badRequest().body(error("tenantId 与 fragmentId 不得为空"));
        }
        if (configCenter.getTenant(fragment.tenantId()).isEmpty()) {
            return ResponseEntity.badRequest().body(error("tenant_not_registered",
                    "租户未登记: " + fragment.tenantId()));
        }
        configCenter.registerCapabilityFragment(fragment);
        auditSink.emit(new io.yunxi.observability.AdminAuditEvent(Instant.now(), "admin",
                fragment.tenantId(), "capability_fragment.register", fragment.itemId(), "SUCCESS",
                Map.of("kind", fragment.kind().name(), "version", fragment.version())));
        return ResponseEntity.ok(fragment);
    }

    /** 按租户列示全部能力片段版本（不可变快照）。 */
    @GetMapping
    public ResponseEntity<?> list(@RequestParam String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            return ResponseEntity.badRequest().body(error("tenantId 不得为空"));
        }
        return ResponseEntity.ok(configCenter.listCapabilityFragments(tenantId));
    }

    /** 构造统一错误响应体。 */
    private static Map<String, String> error(String code, String message) {
        return Map.of("error", code, "message", message);
    }

    /** 构造默认错误码的响应体。 */
    private static Map<String, String> error(String message) {
        return error("invalid_request", message);
    }
}
