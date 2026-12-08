package io.yunxi.app.admin;

import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.AgentSpec;
import io.yunxi.runtime.TenantAgentAllocationService;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 控制平面。per-tenant 列示端点：列出某租户被授权取用的 Agent 身份（agentId / name / description）。
 *
 * <p>租户经路径 {@code {tenantId}} 显式传入，不依赖 {@code TenantContext} 绑定（与运行时授权闸门解耦，
 * 列示是只读查询，不进入执行链路）。认证由既有 {@code SecurityConfig} 全局拦截（未认证 → 401）；
 * 分配与 Agent 定义真相源均为 {@code ConfigCenter}。越权 / 未定义分配均按 fail-open 返回全量 Agent 目录
 * （与 {@link TenantAgentAllocationService#resolveAllowed} 解析语义一致）。</p>
 */
@RestController
@RequestMapping("/v1/admin/tenants")
public class TenantAgentAllocationAdminController {

    /** 租户分配服务：解析允许该租户取用的 agentId 集合。 */
    private final TenantAgentAllocationService allocation;
    /** 共享配置中心：由 agentId 读取 Agent 身份用于展示。 */
    private final ConfigCenter configCenter;

    /** 注入分配服务与配置中心构造列示控制器。 */
    public TenantAgentAllocationAdminController(
            TenantAgentAllocationService allocation, ConfigCenter configCenter) {
        this.allocation = allocation;
        this.configCenter = configCenter;
    }

    /** 列出某租户被授权取用的 Agent 身份（含已发布在线定义，与授权同口径）。 */
    @GetMapping("/{tenantId}/agents")
    public ResponseEntity<List<AgentSpec.Identity>> listAgents(@PathVariable String tenantId) {
        // 分配解析含已发布的在线创建定义（与授权同一来源）；展示按身份统一投影。
        List<AgentSpec.Identity> items = allocation.resolveAllowed(tenantId).stream()
                .map(id -> configCenter.findRuntimeAgent(id)
                        .filter(d -> d.status() == io.yunxi.definition.RuntimeAgentDefinition.Status.PUBLISHED)
                        .map(d -> d.spec().identity())
                        .orElseGet(() -> configCenter.containsAgentSpec(id)
                                ? configCenter.getAgentSpec(id).identity() : null))
                .filter(java.util.Objects::nonNull)
                .collect(Collectors.toList());
        return ResponseEntity.ok(items);
    }
}
