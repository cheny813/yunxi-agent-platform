package io.yunxi.app.admin;

import io.yunxi.runtime.skill.TenantRoutingSkillRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 工作区配置能力探测：让管理端在实际调用前判断可写技能后端是否已装配。 */
@RestController
@RequestMapping("/v1/admin/workspace-config")
public class WorkspaceConfigCapabilityController {

    private final ObjectProvider<TenantRoutingSkillRepository> skillRepositoryProvider;

    public WorkspaceConfigCapabilityController(
            ObjectProvider<TenantRoutingSkillRepository> skillRepositoryProvider) {
        this.skillRepositoryProvider = skillRepositoryProvider;
    }

    /** 工作区配置能力视图。 */
    public record WorkspaceCapabilities(boolean skillsWritable) {}

    /** 返回当前部署可用的工作区配置能力。 */
    @GetMapping("/capabilities")
    public WorkspaceCapabilities capabilities() {
        return new WorkspaceCapabilities(skillRepositoryProvider.getIfAvailable() != null);
    }
}
