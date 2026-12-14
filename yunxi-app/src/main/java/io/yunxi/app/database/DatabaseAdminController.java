package io.yunxi.app.database;

import io.yunxi.config.ConfigCenter;
import io.yunxi.config.ConfigFragment;
import io.yunxi.observability.AdminAuditEvent;
import io.yunxi.observability.AdminAuditSink;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 数据库管理面（管理员职责）：连接池运行态可观测与池参数热调整。
 *
 * <p>池参数唯一真相源是 {@link ConfigCenter} 通用片段（id={@code db-pool-config}），写入后经既有
 * 跨实例失效广播驱动全部实例热应用（本实例同步应用，其余实例由广播驱动）。认证由既有全局拦截，
 * 每次变更落管理审计（{@code database.pool.change}，operator=admin）。
 *
 * <p>采集 SQL 全程只读；智能体诊断工具与 stats 端点消费同一 {@link DatabasePoolManager}，无第二份模型。
 */
@RestController
@RequestMapping("/v1/admin/database")
public class DatabaseAdminController {

    /** 管理审计事件类型：池参数变更。 */
    public static final String AUDIT_POOL_CHANGE = "database.pool.change";

    /** 受管池与状态采集的唯一所有者。 */
    private final DatabasePoolManager poolManager;
    /** 共享配置中心：池参数片段的唯一写入方。 */
    private final ConfigCenter configCenter;
    /** 管理审计出口提供者：可选，缺失时变更不留管理审计（不阻断主链路）。 */
    private final ObjectProvider<AdminAuditSink> auditSinkProvider;

    /** 注入池管理器、配置中心与管理审计出口提供者。 */
    public DatabaseAdminController(DatabasePoolManager poolManager, ConfigCenter configCenter,
            ObjectProvider<AdminAuditSink> auditSinkProvider) {
        this.poolManager = Objects.requireNonNull(poolManager, "poolManager");
        this.configCenter = Objects.requireNonNull(configCenter, "configCenter");
        this.auditSinkProvider = auditSinkProvider;
    }

    /** 池参数调整请求体：maximumPoolSize 与 minimumIdle 必填。 */
    public record PoolTuningRequest(Integer maximumPoolSize, Integer minimumIdle) {
    }

    /** 池运行态与数据库侧统计（只读）。 */
    @GetMapping("/stats")
    public Map<String, Object> stats() {
        return poolManager.stats();
    }

    /** 池参数现状：片段配置值 + 运行时生效值。 */
    @GetMapping("/pools")
    public Map<String, Object> pools() {
        return poolManager.poolConfig();
    }

    /**
     * 热调整池参数：合并进既有片段后落库（广播生效）并同步应用本实例。
     * 池名不在受管清单或参数非法 → 400，坏配置不落库。
     */
    @PutMapping("/pools/{poolName}")
    public ResponseEntity<Object> putPoolConfig(@PathVariable String poolName,
            @RequestBody PoolTuningRequest request) {
        if (!poolManager.managedPoolNames().contains(poolName)) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "unknown_pool",
                    "message", "未知池名: " + poolName + "，受管池=" + poolManager.managedPoolNames()));
        }
        if (request == null || request.maximumPoolSize() == null || request.minimumIdle() == null) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "invalid_request",
                    "message", "maximumPoolSize 与 minimumIdle 必填"));
        }
        PoolTuning tuning;
        try {
            tuning = PoolTuning.fromEntry(poolName, Map.of(
                    "maximumPoolSize", request.maximumPoolSize(),
                    "minimumIdle", request.minimumIdle()));
        } catch (RuntimeException invalid) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "invalid_request",
                    "message", String.valueOf(invalid.getMessage())));
        }
        List<PoolTuning> merged = new ArrayList<>(
                PoolTuning.fromFragment(readStoredFragment()).values());
        merged.removeIf(existing -> existing.poolName().equals(poolName));
        merged.add(tuning);
        configCenter.registerFragment(new ConfigFragment(
                PoolTuning.FRAGMENT_ID, PoolTuning.FRAGMENT_KIND, PoolTuning.toContent(merged)));
        poolManager.applyTuning(Map.of(poolName, tuning));
        emitAudit(tuning);
        return ResponseEntity.ok(tuning);
    }

    /** 读取已存片段；片段缺失时返回 null（首次写入从空清单合并）。 */
    private ConfigFragment readStoredFragment() {
        try {
            return configCenter.getFragment(PoolTuning.FRAGMENT_ID);
        } catch (RuntimeException absent) {
            return null;
        }
    }

    /** 变更审计：新参数进 payload，供 /v1/admin/audit 追溯。 */
    private void emitAudit(PoolTuning tuning) {
        AdminAuditSink sink = auditSinkProvider.getIfAvailable();
        if (sink != null) {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("poolName", tuning.poolName());
            payload.put("maximumPoolSize", tuning.maximumPoolSize());
            payload.put("minimumIdle", tuning.minimumIdle());
            sink.emit(new AdminAuditEvent(Instant.now(), "admin", "", AUDIT_POOL_CHANGE,
                    tuning.poolName(), "SUCCESS", Map.copyOf(payload)));
        }
    }
}
