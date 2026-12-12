package io.yunxi.app.admin;

import io.yunxi.app.AgentProvisioner;
import io.yunxi.definition.AgentSpec;
import io.yunxi.definition.CapabilityFragmentRef;
import io.yunxi.definition.RuntimeAgentDefinition;
import io.yunxi.definition.RuntimeAgentVersion;
import io.yunxi.definition.YamlSpecCodec;
import io.yunxi.runtime.RuntimeAgentCatalog;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 在线创建 Agent 管理端：模板派生 → 发布 → 回滚 → 摘除（管理员操作，{@code /v1/admin/**} 统一认证兜底）。
 *
 * <p>管线与安全不变量见 {@link RuntimeAgentCatalog}；本控制器只做协议转换与发布后的本实例
 * 即时生效（调用单 Agent 精确重建；跨实例经配置中心广播失效 + 镜像重载达成最终一致）。
 * 灰度分发复用既有租户 → Agent 分配：在线定义不进入分配即对租户不可见。</p>
 */
@RestController
@RequestMapping("/v1/admin/runtime-agents")
public class RuntimeAgentAdminController {

    /** 在线定义目录：派生 / 发布 / 回滚 / 版本历史的真相源。 */
    private final RuntimeAgentCatalog catalog;
    /** Agent 布建器：发布/回滚/摘除后触发本实例即时重建。 */
    private final AgentProvisioner agentProvisioner;
    /** YAML 编码器：把权威定义序列化为与定义文件一致的文本形态。 */
    private final YamlSpecCodec yamlCodec = new YamlSpecCodec();

    /** 注入在线定义目录与 Agent 布建器构造管理端控制器。 */
    public RuntimeAgentAdminController(RuntimeAgentCatalog catalog, AgentProvisioner agentProvisioner) {
        this.catalog = catalog;
        this.agentProvisioner = agentProvisioner;
    }

    /** 模板派生请求体。能力段全部继承模板（不接受 override），skills 为可选的白名单内裁剪。 */
    public record DeriveRequest(
            String templateAgentId,
            String tenantId,
            String localName,
            String displayName,
            String description,
            List<String> skills,
            List<CapabilityFragmentRef> fragmentRefs,
            String createdBy) {
    }

    /** 发布 / 回滚 / 摘除请求体：operator 为操作者统一身份（审计追溯），note 为可选备注。 */
    public record OperationRequest(String operator, String note) {
    }

    /** 从发布包模板派生一条在线定义草稿（DRAFT，不进装配）。 */
    @PostMapping("/derive")
    public RuntimeAgentDefinition derive(@RequestBody DeriveRequest request) {
        return catalog.derive(new RuntimeAgentCatalog.DeriveRequest(
                request.templateAgentId(), request.tenantId(), request.localName(),
                request.displayName(), request.description(), request.skills(),
                request.fragmentRefs(), request.createdBy()));
    }

    /** 发布草稿（门禁校验 + 版本固化），本实例即时重建，其余实例经广播最终一致。 */
    @PostMapping("/{agentId}/publish")
    public RuntimeAgentDefinition publish(
            @PathVariable String agentId, @RequestBody(required = false) OperationRequest request) {
        RuntimeAgentDefinition published = catalog.publish(agentId,
                operatorOf(request), request == null ? null : request.note());
        agentProvisioner.reprovisionSingleAgent(agentId);
        return published;
    }

    /** 回滚到指定历史版本，本实例即时重建。 */
    @PostMapping("/{agentId}/rollback/{version}")
    public RuntimeAgentDefinition rollback(
            @PathVariable String agentId,
            @PathVariable int version,
            @RequestBody(required = false) OperationRequest request) {
        RuntimeAgentDefinition restored = catalog.rollback(agentId, version,
                operatorOf(request), request == null ? null : request.note());
        agentProvisioner.reprovisionSingleAgent(agentId);
        return restored;
    }

    /** 全部在线定义（head）。 */
    @GetMapping
    public List<RuntimeAgentDefinition> list() {
        return catalog.list();
    }

    /** 指定在线定义的全部版本历史（按版本号升序）。 */
    @GetMapping("/{agentId}/versions")
    public List<RuntimeAgentVersion> versions(@PathVariable String agentId) {
        return catalog.listVersions(agentId);
    }

    /** 只读查看在线定义 YAML：不传版本取当前定义，传版本取对应历史快照。 */
    @GetMapping(value = "/{agentId}/definition", produces = "application/x-yaml;charset=UTF-8")
    public ResponseEntity<String> definition(@PathVariable String agentId,
                                             @RequestParam(required = false) Integer version) {
        if (version != null && version < 1) {
            return ResponseEntity.badRequest().body("version must be a positive integer");
        }
        RuntimeAgentDefinition head = catalog.list().stream()
                .filter(item -> agentId.equals(item.agentId()))
                .findFirst()
                .orElse(null);
        if (head == null) {
            return ResponseEntity.notFound().build();
        }
        AgentSpec spec = head.spec();
        if (version != null) {
            spec = catalog.listVersions(agentId).stream()
                    .filter(item -> item.version() == version)
                    .findFirst()
                    .map(RuntimeAgentVersion::spec)
                    .orElse(null);
            if (spec == null) {
                return ResponseEntity.notFound().build();
            }
        }
        return ResponseEntity.ok(yamlCodec.encode(spec));
    }

    /** 摘除在线定义（head 与版本历史一并删除）。本实例已装配的 Agent 随下次全量装配移除。 */
    @DeleteMapping("/{agentId}")
    public void remove(@PathVariable String agentId, @RequestBody(required = false) OperationRequest request) {
        catalog.remove(agentId, operatorOf(request));
        agentProvisioner.reprovisionSingleAgent(agentId);
    }

    /** 取操作者身份：请求或 operator 为空时回落 "unknown"。 */
    private static String operatorOf(OperationRequest request) {
        return request == null || request.operator() == null || request.operator().isBlank()
                ? "unknown"
                : request.operator();
    }

    /** 管线拒绝（安全不变量违反 / 资源不存在 / 非法参数）统一映射为 400，带原始拒绝理由。 */
    @ExceptionHandler(IllegalArgumentException.class)
    public org.springframework.http.ResponseEntity<java.util.Map<String, Object>> handleRejected(
            IllegalArgumentException e) {
        return org.springframework.http.ResponseEntity.badRequest()
                .body(java.util.Map.of("error", "invalid_request", "message", e.getMessage()));
    }
}
