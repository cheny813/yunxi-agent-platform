package io.yunxi.app.admin;

import io.agentscope.core.skill.AgentSkill;
import io.agentscope.core.skill.repository.ClasspathSkillRepository;
import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.TenantStatus;
import io.yunxi.observability.AdminAuditEvent;
import io.yunxi.observability.AdminAuditSink;
import io.yunxi.runtime.config.SkillRepositoryConfiguration;
import io.yunxi.runtime.skill.TenantRoutingSkillRepository;
import io.yunxi.runtime.tenant.TenantContext;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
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

/**
 * 控制面：租户技能的管理入口。读写全部委托框架原生 {@code AgentSkillRepository}
 * 的租户路由实现，不在平台侧另存技能正文。
 */
@RestController
@RequestMapping("/v1/admin/skills")
@ConditionalOnProperty(name = SkillRepositoryConfiguration.JDBC_ENABLED, havingValue = "true")
public class SkillAdminController {

    private static final Logger log = LoggerFactory.getLogger(SkillAdminController.class);

    private final TenantRoutingSkillRepository repository;
    private final ClasspathSkillRepository builtinRepository;
    private final ConfigCenter configCenter;
    private final AdminAuditSink auditSink;

    public SkillAdminController(TenantRoutingSkillRepository repository,
            ClasspathSkillRepository builtinRepository, ConfigCenter configCenter, AdminAuditSink auditSink) {
        this.repository = repository;
        this.builtinRepository = builtinRepository;
        this.configCenter = configCenter;
        this.auditSink = auditSink;
    }

    /** 技能视图：列表不返回资源附件，编辑时按名称读取正文。 */
    public record SkillView(
            String name, String description, String source, String content, boolean readOnly) {
        static SkillView from(AgentSkill skill, boolean readOnly) {
            return new SkillView(skill.getName(), skill.getDescription(), skill.getSource(),
                    skill.getSkillContent(), readOnly);
        }
    }

    /** 新增/编辑请求体。 */
    public record SkillRequest(String tenantId, String name, String description, String content) {}

    /** 列出指定租户的技能。 */
    @GetMapping
    public ResponseEntity<?> list(@RequestParam String tenantId) {
        ResponseEntity<?> invalid = validateTenant(tenantId);
        if (invalid != null) {
            return invalid;
        }
        try {
            bind(tenantId);
            LinkedHashMap<String, SkillView> merged = new LinkedHashMap<>();
            try {
                for (AgentSkill skill : builtinRepository.getAllSkills()) {
                    if (skill != null && skill.getName() != null) {
                        merged.put(skill.getName(), SkillView.from(skill, true));
                    }
                }
            } catch (RuntimeException e) {
                log.warn("[skill] 内置技能目录读取失败，仅返回租户技能: {}", e.getMessage());
            }
            for (AgentSkill skill : repository.getAllSkills()) {
                if (skill != null && skill.getName() != null) {
                    merged.put(skill.getName(), SkillView.from(skill, false));
                }
            }
            return ResponseEntity.ok(List.copyOf(merged.values()));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        } finally {
            TenantContext.clear();
        }
    }

    /** 新增技能：同名已存在时返回 409，避免误覆盖。 */
    @PostMapping
    public ResponseEntity<?> create(@RequestBody SkillRequest request) {
        if (request == null || isBlank(request.name()) || isBlank(request.description())
                || isBlank(request.content())) {
            return ResponseEntity.badRequest().body(Map.of("message", "tenantId/name/description/content 必填"));
        }
        ResponseEntity<?> invalid = validateTenant(request.tenantId());
        if (invalid != null) {
            return invalid;
        }
        try {
            bind(request.tenantId());
            if (repository.skillExists(request.name())) {
                return ResponseEntity.status(409).body(Map.of("message", "技能已存在: " + request.name()));
            }
            if (!repository.save(List.of(new AgentSkill(request.name(), request.description(),
                    request.content(), Map.of(), "admin")), false)) {
                return ResponseEntity.badRequest().body(Map.of("message", "技能保存失败"));
            }
            emit(request.tenantId(), "skill.create", request.name(), "SUCCESS");
            return ResponseEntity.ok(SkillView.from(repository.getSkill(request.name()), false));
        } catch (IllegalArgumentException e) {
            emit(request.tenantId(), "skill.create", request.name(), "FAILURE");
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        } finally {
            TenantContext.clear();
        }
    }

    /** 编辑技能正文与描述：强制覆盖同名技能。 */
    @PutMapping("/{name}")
    public ResponseEntity<?> update(@PathVariable String name, @RequestBody SkillRequest request) {
        if (request == null || isBlank(request.description()) || isBlank(request.content())) {
            return ResponseEntity.badRequest().body(Map.of("message", "description/content 必填"));
        }
        ResponseEntity<?> invalid = validateTenant(request.tenantId());
        if (invalid != null) {
            return invalid;
        }
        try {
            bind(request.tenantId());
            if (!repository.skillExists(name)) {
                return ResponseEntity.notFound().build();
            }
            AgentSkill existing = repository.getSkill(name);
            AgentSkill updated = new AgentSkill(name, request.description(), request.content(),
                    existing == null ? Map.of() : existing.getResources(), "admin");
            if (!repository.save(List.of(updated), true)) {
                return ResponseEntity.badRequest().body(Map.of("message", "技能更新失败"));
            }
            emit(request.tenantId(), "skill.update", name, "SUCCESS");
            return ResponseEntity.ok(SkillView.from(updated, false));
        } catch (IllegalArgumentException e) {
            emit(request.tenantId(), "skill.update", name, "FAILURE");
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        } finally {
            TenantContext.clear();
        }
    }

    /** 删除技能。 */
    @DeleteMapping("/{name}")
    public ResponseEntity<?> delete(@PathVariable String name, @RequestParam String tenantId) {
        ResponseEntity<?> invalid = validateTenant(tenantId);
        if (invalid != null) {
            return invalid;
        }
        try {
            bind(tenantId);
            if (!repository.delete(name)) {
                return ResponseEntity.notFound().build();
            }
            emit(tenantId, "skill.delete", name, "SUCCESS");
            return ResponseEntity.ok().build();
        } finally {
            TenantContext.clear();
        }
    }

    /** 管理请求期把目标租户绑定到当前线程，供框架技能仓解析 namespace。 */
    private static void bind(String tenantId) {
        TenantContext.set(tenantId, TenantStatus.ACTIVE);
    }

    /** 租户必须已登记，避免写到未登记的 namespace。 */
    private ResponseEntity<?> validateTenant(String tenantId) {
        if (isBlank(tenantId) || configCenter.getTenant(tenantId).isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("message", "租户未登记: " + tenantId));
        }
        return null;
    }

    private void emit(String tenantId, String action, String target, String outcome) {
        auditSink.emit(new AdminAuditEvent(Instant.now(), "admin", tenantId, action, target, outcome, Map.of()));
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
