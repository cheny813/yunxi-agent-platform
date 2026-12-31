package io.yunxi.app.mcp;

import io.yunxi.observability.AdminAuditEvent;
import io.yunxi.observability.AdminAuditSink;
import java.time.Instant;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.RestController;

/**
 * 应用平面。MCP 动态注册运行时 REST API。
 *
 * <p>所有接口位于 {@code /api/mcp/servers}，受平台统一安全模型保护。列出/注册/注销服务器，
 * 注册与注销会经 {@link NacosMcpRegistrationSource} 同步内存权威目录并回写 Nacos 全量快照。
 */
@RestController
@Tag(name = "MCP 服务器目录", description = "第三方应用可只读列出已注册 MCP 服务器；管理写操作不在第三方文档中")
@RequestMapping("/api/mcp/servers")
public class McpServerController {

    /** MCP 注册协调源：内存权威目录 + Nacos 全量快照的唯一出入口。 */
    private final NacosMcpRegistrationSource source;
    /** 控制面管理审计出口：写操作留痕，与运行时审计分离。 */
    private final AdminAuditSink auditSink;
    /** 目录能力变更事件出口：驱动订阅 Agent 重建并刷新长期记忆的能力真值。 */
    private final ApplicationEventPublisher eventPublisher;

    /** 注入 MCP 注册协调源、管理审计出口与能力变更事件出口构造 REST 控制器。 */
    public McpServerController(NacosMcpRegistrationSource source, AdminAuditSink auditSink,
            ApplicationEventPublisher eventPublisher) {
        this.source = source;
        this.auditSink = auditSink;
        this.eventPublisher = eventPublisher;
    }

    /** MCP 列表投影：headers/env 掩码回显，绝不向管理端暴露明文凭证。 */
    public record McpServerView(
            String name, String transport, String url, String command, List<String> args,
            Map<String, String> headers, Map<String, String> env, Integer timeout,
            Boolean enabled, String description, String group, String toolNamePrefix, String status) {

        static McpServerView from(McpServerConfig cfg) {
            return new McpServerView(cfg.getName(), cfg.getTransport(), cfg.getUrl(), cfg.getCommand(),
                    cfg.getArgs(), mask(cfg.getHeaders()), mask(cfg.getEnv()), cfg.getTimeout(),
                    cfg.getEnabled(), cfg.getDescription(), cfg.getGroup(), cfg.getToolNamePrefix(),
                    cfg.getStatus());
        }

        private static Map<String, String> mask(Map<String, String> values) {
            if (values == null || values.isEmpty()) {
                return Map.of();
            }
            Map<String, String> masked = new LinkedHashMap<>();
            values.forEach((key, value) -> masked.put(key, maskValue(value)));
            return Map.copyOf(masked);
        }

        private static String maskValue(String value) {
            if (value == null || value.isBlank()) {
                return value;
            }
            return value.length() <= 8 ? "****" : value.substring(0, 4) + "****";
        }
    }

    /** 列出当前内存权威目录中的全部 MCP 服务器（凭证字段掩码）。 */
    @Operation(summary = "列出 MCP 服务器（只读）", description = "返回已注册 MCP 服务器目录，凭证字段已掩码；写操作仅管理员可用")
    @GetMapping
    public List<McpServerView> list() {
        return source.currentEntries().stream().map(McpServerView::from).toList();
    }

    /** 注册一个 MCP 服务器，并经协调底座同步目录与回写全量快照。 */
    @PostMapping
    public ResponseEntity<Void> register(
            @RequestParam("name") String name, @RequestBody McpServerConfig cfg) {
        if (cfg.getName() == null) {
            cfg.setName(name);
        }
        source.register(cfg);
        emit("mcp.register", cfg.getName(), "SUCCESS", Map.of());
        capabilityChanged(cfg.getName(), null);
        return ResponseEntity.ok().build();
    }

    /** 切换服务器启用状态，经协调源回写 Nacos 全量快照。 */
    @PutMapping("/{name}/enabled")
    public ResponseEntity<Void> setEnabled(@PathVariable String name,
            @RequestParam(name = "enabled") boolean enabled) {
        McpServerConfig cfg = find(name);
        if (cfg == null) {
            return ResponseEntity.notFound().build();
        }
        cfg.setEnabled(enabled);
        source.register(cfg);
        emit("mcp.enabled", name, "SUCCESS", Map.of("enabled", enabled));
        capabilityChanged(name, enabled);
        return ResponseEntity.ok().build();
    }

    /** 重新发布既有服务器：用于连接失败后的重试，配置本体不变。 */
    @PostMapping("/{name}/refresh")
    public ResponseEntity<Void> refresh(@PathVariable String name) {
        McpServerConfig cfg = find(name);
        if (cfg == null) {
            return ResponseEntity.notFound().build();
        }
        source.register(cfg);
        emit("mcp.refresh", name, "SUCCESS", Map.of());
        capabilityChanged(name, null);
        return ResponseEntity.ok().build();
    }

    /** 从内存权威目录按名称查找条目。 */
    private McpServerConfig find(String name) {
        return source.currentEntries().stream()
                .filter(cfg -> name.equals(cfg.getName()))
                .findFirst()
                .orElse(null);
    }

    /** 注销指定名称的 MCP 服务器，并同步目录与快照。 */
    @DeleteMapping
    public ResponseEntity<Void> unregister(@RequestParam("name") String name) {
        source.unregister(name);
        emit("mcp.unregister", name, "SUCCESS", Map.of());
        capabilityChanged(name, null);
        return ResponseEntity.ok().build();
    }

    /** 发布目录能力变更：订阅该服务器的 Agent 重建后按新工具清单裁决过期记忆。 */
    private void capabilityChanged(String name, Boolean enabled) {
        eventPublisher.publishEvent(new McpCatalogChangedEvent(name, enabled));
    }

    /** MCP 是平台级配置，管理审计归到 system 租户下统一查询。 */
    private void emit(String action, String target, String outcome, Map<String, Object> payload) {
        auditSink.emit(new AdminAuditEvent(Instant.now(), "admin", "system", action, target, outcome, payload));
    }
}
