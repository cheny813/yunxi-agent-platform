package io.yunxi.app.admin;

import io.yunxi.app.AdminDataScopeGuard;
import io.yunxi.app.AdminIdentityResolver;
import io.yunxi.config.ConfigCenter;
import io.yunxi.config.identity.IdentitySource;
import io.yunxi.definition.AdminCredential;
import io.yunxi.definition.AdminTenantScope;
import io.yunxi.definition.IdentityLink;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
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
import org.springframework.web.multipart.MultipartFile;

/**
 * 渠道身份绑定管理面（管理员职责）：把第三方渠道的原始用户标识绑定到平台统一身份，
 * 供 IM 入口身份归一使用。绑定关系真相源为 {@link ConfigCenter}（生产为 MySQL 后端持久化 +
 * 跨实例失效广播），不对渠道用户开放自助。
 *
 * <p>认证由既有 {@code SecurityConfig} 全局拦截（未认证 → 401）。同键覆盖语义为最新胜出：
 * 若新旧绑定指向不同的统一身份，记录 WARN 并发审计事件 {@code identity_link.rebind}
 * （渠道用户换人 / 键复用的显式信号，便于事后回溯）。单条绑定与批量导入共用
 * {@link IdentityLinkBindingService} 的同一写入语义。</p>
 */
@RestController
@RequestMapping("/v1/admin/identity-links")
public class IdentityLinkAdminController {

    /** 审计事件类型：绑定指向的统一身份发生变更（同键换绑）。 */
    public static final String AUDIT_REBIND = "identity_link.rebind";

    /** 共享配置中心：绑定关系的唯一真相源。 */
    private final ConfigCenter configCenter;
    /** 审计出口提供者：可选，缺失时换绑不记审计。 */
    private final ObjectProvider<io.yunxi.observability.AuditSink> auditSinkProvider;
    /** 已装配的身份来源（按名选择批量导入；未装配任何来源时导入端点恒 400）。 */
    private final List<IdentitySource> identitySources;
    /** 绑定写入服务：单条与批量共用的换绑告警 + 审计 + 覆盖语义。 */
    private final IdentityLinkBindingService bindingService;
    /** 管理审计出口提供者：可选，缺失时批量导入不留管理审计（不阻断主链路）。 */
    private final ObjectProvider<io.yunxi.observability.AdminAuditSink> adminAuditSinkProvider;
    /** 管理身份解析：批量导入逐行校验租户归属的单一主体来源。 */
    private final AdminIdentityResolver identityResolver;

    /** 注入配置中心、审计出口提供者、身份来源列表与绑定服务。 */
    public IdentityLinkAdminController(
            ConfigCenter configCenter,
            ObjectProvider<io.yunxi.observability.AuditSink> auditSinkProvider,
            List<IdentitySource> identitySources,
            IdentityLinkBindingService bindingService,
            ObjectProvider<io.yunxi.observability.AdminAuditSink> adminAuditSinkProvider,
            AdminIdentityResolver identityResolver) {
        this.configCenter = configCenter;
        this.auditSinkProvider = auditSinkProvider;
        this.identitySources = identitySources != null ? identitySources : List.of();
        this.bindingService = bindingService;
        this.adminAuditSinkProvider = adminAuditSinkProvider;
        this.identityResolver = identityResolver;
    }

    /** 绑定请求体。version 为可选乐观版本号；status 可选（默认 ACTIVE）。 */
    public record BindRequest(
            String tenantId,
            String channel,
            String externalUserKey,
            String canonicalUserId,
            String status,
            Long version) {
    }

    /** 登记或覆盖一条渠道身份绑定（同键最新胜出）。 */
    @PutMapping
    public ResponseEntity<Object> bind(@RequestBody BindRequest request) {
        if (request.tenantId() == null || request.tenantId().isBlank()
                || request.channel() == null || request.channel().isBlank()
                || request.externalUserKey() == null || request.externalUserKey().isBlank()
                || request.canonicalUserId() == null || request.canonicalUserId().isBlank()) {
            return ResponseEntity.badRequest().build();
        }

        io.yunxi.definition.IdentityLinkStatus status;
        try {
            status = io.yunxi.definition.IdentityLinkStatus.valueOf(
                    request.status() != null && !request.status().isBlank()
                            ? request.status().toUpperCase(java.util.Locale.ROOT)
                            : "ACTIVE");
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(java.util.Map.of(
                    "error", "invalid_request", "message", "status 必须是 ACTIVE / DISABLED"));
        }
        IdentityLink requested = new IdentityLink(
                request.tenantId(),
                request.channel(),
                request.externalUserKey(),
                request.canonicalUserId(),
                status,
                java.time.Instant.now().toString(),
                request.version() != null ? request.version() : 1L);
        bindingService.bind(requested);
        return ResponseEntity.ok(requested);
    }

    /**
     * 从指定身份来源批量导入绑定：逐条走与单条绑定一致的写入语义（换绑告警 + 审计 + 最新胜出），
     * 返回分类计数。来源不可达时不做部分导入（失败响应）。
     */
    @PostMapping("/import")
    public ResponseEntity<Object> importFromSource(@RequestParam(required = false) String source) {
        if (source == null || source.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "invalid_request", "message", "必须指定导入来源（source 参数）"));
        }
        IdentitySource identitySource = identitySources.stream()
                .filter(s -> s.name().equals(source))
                .findFirst()
                .orElse(null);
        if (identitySource == null) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "invalid_request", "message", "未知身份来源: " + source
                            + "；已装配来源: " + identitySources.stream()
                                    .map(IdentitySource::name).sorted().toList()));
        }
        List<IdentityLink> links;
        try {
            links = identitySource.fetch();
        } catch (RuntimeException e) {
            return ResponseEntity.internalServerError().body(Map.of(
                    "error", "source_unavailable",
                    "message", "身份来源 " + source + " 读取失败: " + e.getMessage()));
        }
        AdminCredential operator = identityResolver.current();
        AdminDataScopeGuard.requireTenants(
                links.stream().map(IdentityLink::tenantId).toList(), operator);
        int created = 0;
        int rebound = 0;
        int unchanged = 0;
        for (IdentityLink link : links) {
            switch (bindingService.bind(link)) {
                case CREATED -> created++;
                case REBOUND -> rebound++;
                case UNCHANGED -> unchanged++;
            }
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("source", source);
        body.put("total", links.size());
        body.put("created", created);
        body.put("rebound", rebound);
        body.put("unchanged", unchanged);
        emitImportAudit(operator, source, created, rebound, unchanged, links.size());
        return ResponseEntity.ok(body);
    }

    /**
     * 上传 CSV 文件批量导入绑定：文件正文经 {@code IdentityLinkCsvReader} 解析
     * （UTF-8，列序 tenantId,channel,externalUserKey,canonicalUserId[,status]，首行表头可选），
     * 逐条走与单条绑定一致的写入语义（换绑告警 + 审计 + 最新胜出），返回分类计数。
     * 文件缺失、为空或含非法行时整体拒绝（400），不做部分导入。
     */
    @PostMapping("/upload")
    public ResponseEntity<Object> uploadCsv(@RequestParam(name = "file") MultipartFile file) {
        if (file == null || file.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "invalid_request", "message", "必须上传非空的 CSV 文件"));
        }
        String content;
        try {
            content = new String(file.getBytes(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "invalid_request", "message", "CSV 文件读取失败: " + e.getMessage()));
        }
        List<IdentityLink> links;
        try {
            links = io.yunxi.config.identity.IdentityLinkCsvReader.read(content);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "invalid_request", "message", "CSV 解析失败: " + e.getMessage()));
        }
        AdminCredential operator = identityResolver.current();
        AdminDataScopeGuard.requireTenants(
                links.stream().map(IdentityLink::tenantId).toList(), operator);
        int created = 0;
        int rebound = 0;
        int unchanged = 0;
        for (IdentityLink link : links) {
            switch (bindingService.bind(link)) {
                case CREATED -> created++;
                case REBOUND -> rebound++;
                case UNCHANGED -> unchanged++;
            }
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("total", links.size());
        body.put("created", created);
        body.put("rebound", rebound);
        body.put("unchanged", unchanged);
        emitImportAudit(operator, "upload", created, rebound, unchanged, links.size());
        return ResponseEntity.ok(body);
    }

    /** 批量导入的管理审计：操作者与租户取当前账号，分类计数进 payload 供审计追溯。 */
    private void emitImportAudit(AdminCredential operator, String target,
            int created, int rebound, int unchanged, int total) {
        io.yunxi.observability.AdminAuditSink sink = adminAuditSinkProvider.getIfAvailable();
        if (sink != null) {
            sink.emit(new io.yunxi.observability.AdminAuditEvent(
                    java.time.Instant.now(), operator.username(), auditTenantId(operator),
                    "identity_link.import", target, "SUCCESS",
                    Map.of("source", target, "total", total,
                            "created", created, "rebound", rebound, "unchanged", unchanged)));
        }
    }

    /** LIST 范围账号取首个授权租户；全租户账号留空，与全局管理审计一致。 */
    private static String auditTenantId(AdminCredential credential) {
        return credential.tenantScope() == AdminTenantScope.ALL
                ? "" : credential.allowedTenantIds().stream().findFirst().orElse("");
    }

    /** 列出全部身份绑定（可按 tenantId / channel 过滤）。 */
    @GetMapping
    public ResponseEntity<List<IdentityLink>> list(
            @RequestParam(required = false) String tenantId,
            @RequestParam(required = false) String channel) {
        List<IdentityLink> links = configCenter.listIdentityLinks().stream()
                .filter(l -> tenantId == null || tenantId.isBlank() || l.tenantId().equals(tenantId))
                .filter(l -> channel == null || channel.isBlank() || l.channel().equals(channel))
                .collect(java.util.stream.Collectors.toList());
        return ResponseEntity.ok(links);
    }

    /** 移除一条身份绑定。 */
    @DeleteMapping("/{tenantId}/{channel}/{externalUserKey}")
    public ResponseEntity<Map<String, Object>> unbind(
            @PathVariable String tenantId,
            @PathVariable String channel,
            @PathVariable String externalUserKey) {
        boolean existed = configCenter.getIdentityLink(tenantId, channel, externalUserKey).isPresent();
        configCenter.removeIdentityLink(tenantId, channel, externalUserKey);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("removed", existed);
        return ResponseEntity.ok(body);
    }
}
