package io.yunxi.app.admin;

import io.yunxi.app.identity.IdentityCatalogStore;
import io.yunxi.definition.CallIdentityObservation;
import io.yunxi.definition.OrgDirectory;
import io.yunxi.observability.AdminAuditEvent;
import io.yunxi.observability.AdminAuditSink;
import io.yunxi.observability.IsoTimestamps;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 身份候选与机构目录管理面（管理员职责）：候选查询供下拉选择，目录维护机构层级与权威显示名。
 *
 * <p>所有查询强制带租户路径变量，经存储层租户过滤，不跨租户返回。候选展示名按
 * 目录权威名 &gt; 第三方自报名 &gt; 原始 ID 的优先级叠加，并标注来源；自报名未验签，
 * 不参与身份/配额/账本判定。目录写入与删除落管理审计。
 */
@RestController
@RequestMapping("/v1/admin")
public class IdentityCatalogAdminController {

    /** 管理审计事件类型：机构目录写入。 */
    public static final String AUDIT_ORG_WRITE = "identity.org.write";
    /** 管理审计事件类型：机构目录删除。 */
    public static final String AUDIT_ORG_DELETE = "identity.org.delete";

    /** 候选展示来源：目录权威显示名。 */
    private static final String SOURCE_DIRECTORY = "DIRECTORY";
    /** 候选展示来源：第三方自报展示名（未验签）。 */
    private static final String SOURCE_REPORTED = "REPORTED";
    /** 候选展示来源：原始 ID（无可用展示名）。 */
    private static final String SOURCE_RAW = "RAW";

    /** 身份/目录存储出口。 */
    private final IdentityCatalogStore store;
    /** 管理审计出口提供者（缺失时跳过审计，不阻断主链路）。 */
    private final ObjectProvider<AdminAuditSink> auditSinkProvider;

    /** 注入存储与审计出口构造控制器。 */
    public IdentityCatalogAdminController(IdentityCatalogStore store,
            ObjectProvider<AdminAuditSink> auditSinkProvider) {
        this.store = store;
        this.auditSinkProvider = auditSinkProvider;
    }

    /** 身份候选项：原始 ID 值 + 展示名 + 展示来源。 */
    public record CandidateView(String id, String displayName, String source) {
    }

    /** 候选查询结果：机构候选 + 用户候选。 */
    public record CandidatesResponse(List<CandidateView> orgs, List<CandidateView> users) {
    }

    /** 机构目录写入请求体（tenantId 取路径、updatedAt 由服务端生成）。 */
    public record OrgWriteRequest(String orgId, String parentOrgId, String nature, String displayName) {
    }

    /**
     * 身份候选查询：按租户 + 可选 app/org/q 过滤，去重后叠加展示名。
     */
    @GetMapping("/identities/{tenantId}")
    public CandidatesResponse candidates(@PathVariable String tenantId,
            @RequestParam(required = false) String appId,
            @RequestParam(required = false) String orgId,
            @RequestParam(required = false) String q) {
        List<String> orgIds = store.listOrgCandidates(tenantId, appId, q);
        List<String> userIds = store.listUserCandidates(tenantId, appId, orgId, q);

        Map<String, String> directoryNames = new LinkedHashMap<>();
        for (OrgDirectory row : store.listOrgs(tenantId)) {
            if (row.displayName() != null && !row.displayName().isEmpty()) {
                directoryNames.put(row.orgId(), row.displayName());
            }
        }
        Map<String, String> reportedOrgNames = new LinkedHashMap<>();
        Map<String, String> reportedUserNames = new LinkedHashMap<>();
        for (CallIdentityObservation row : store.listObservations(tenantId)) {
            if (row.orgName() != null && !row.orgName().isEmpty()) {
                reportedOrgNames.putIfAbsent(row.orgId(), row.orgName());
            }
            if (row.userName() != null && !row.userName().isEmpty()) {
                reportedUserNames.putIfAbsent(row.userId(), row.userName());
            }
        }

        List<CandidateView> orgs = new ArrayList<>();
        for (String id : orgIds) {
            orgs.add(resolve(id, directoryNames.get(id), reportedOrgNames.get(id)));
        }
        List<CandidateView> users = new ArrayList<>();
        for (String id : userIds) {
            users.add(resolve(id, null, reportedUserNames.get(id)));
        }
        return new CandidatesResponse(orgs, users);
    }

    /** 按 权威名 &gt; 自报名 &gt; 原始 ID 叠加展示名并标注来源。 */
    private static CandidateView resolve(String id, String authoritativeName, String reportedName) {
        if (authoritativeName != null && !authoritativeName.isEmpty()) {
            return new CandidateView(id, authoritativeName, SOURCE_DIRECTORY);
        }
        if (reportedName != null && !reportedName.isEmpty()) {
            return new CandidateView(id, reportedName, SOURCE_REPORTED);
        }
        return new CandidateView(id, id, SOURCE_RAW);
    }

    /** 列出租户下全部机构目录条目。 */
    @GetMapping("/orgs/{tenantId}")
    public List<OrgDirectory> listOrgs(@PathVariable String tenantId) {
        return store.listOrgs(tenantId);
    }

    /** 读取单条机构目录；跨租户或不存在返回 404。 */
    @GetMapping("/orgs/{tenantId}/{orgId}")
    public ResponseEntity<OrgDirectory> getOrg(@PathVariable String tenantId, @PathVariable String orgId) {
        Optional<OrgDirectory> row = store.getOrg(tenantId, orgId);
        return row.map(ResponseEntity::ok).orElseGet(() -> ResponseEntity.notFound().build());
    }

    /** 写入或覆盖机构目录条目；父链非法（自指/成环/跨租户）返回 400。 */
    @PutMapping("/orgs/{tenantId}")
    public ResponseEntity<Object> putOrg(@PathVariable String tenantId, @RequestBody OrgWriteRequest request) {
        if (request == null || request.orgId() == null || request.orgId().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "invalid_request", "message", "orgId 必填"));
        }
        try {
            OrgDirectory row = new OrgDirectory(tenantId, request.orgId(), request.parentOrgId(),
                    request.nature(), request.displayName(), IsoTimestamps.fixedWidth(Instant.now()));
            store.writeOrg(row);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", "invalid_request", "message", e.getMessage()));
        }
        emitAudit(AUDIT_ORG_WRITE, tenantId, Map.of(
                "orgId", request.orgId(), "parentOrgId", nullToEmpty(request.parentOrgId()),
                "nature", nullToEmpty(request.nature()), "displayName", nullToEmpty(request.displayName())));
        return ResponseEntity.ok(Map.of("tenantId", tenantId, "orgId", request.orgId()));
    }

    /** 删除机构目录条目并落审计。 */
    @DeleteMapping("/orgs/{tenantId}/{orgId}")
    public ResponseEntity<Object> deleteOrg(@PathVariable String tenantId, @PathVariable String orgId) {
        boolean deleted = store.deleteOrg(tenantId, orgId);
        emitAudit(AUDIT_ORG_DELETE, tenantId, Map.of("orgId", orgId, "deleted", deleted));
        return ResponseEntity.ok(Map.of("tenantId", tenantId, "orgId", orgId, "deleted", deleted));
    }

    /** 目录变更的管理审计。 */
    private void emitAudit(String action, String tenantId, Map<String, Object> payload) {
        AdminAuditSink sink = auditSinkProvider.getIfAvailable();
        if (sink != null) {
            Map<String, Object> full = new LinkedHashMap<>(payload);
            full.put("operator", "admin");
            sink.emit(new AdminAuditEvent(Instant.now(), "admin", tenantId,
                    action, tenantId, "SUCCESS", Map.copyOf(full)));
        }
    }

    /** null 归一为空串。 */
    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
