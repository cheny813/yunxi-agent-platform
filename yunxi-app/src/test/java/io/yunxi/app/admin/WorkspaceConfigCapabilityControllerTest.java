package io.yunxi.app.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.yunxi.runtime.skill.TenantRoutingSkillRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** 工作区配置能力探测契约：能力端点始终可用，随可写技能仓库的实际装配返回开关。 */
class WorkspaceConfigCapabilityControllerTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(WorkspaceConfigCapabilityController.class);

    @Test
    void skillsAreDisabledWithoutWritableRepository() {
        runner.run(context -> {
            WorkspaceConfigCapabilityController controller =
                    context.getBean(WorkspaceConfigCapabilityController.class);
            assertThat(controller.capabilities().skillsWritable()).isFalse();
        });
    }

    @Test
    void skillsAreEnabledWithWritableRepository() {
        runner.withBean(TenantRoutingSkillRepository.class, () -> mock(TenantRoutingSkillRepository.class))
                .run(context -> {
                    WorkspaceConfigCapabilityController controller =
                            context.getBean(WorkspaceConfigCapabilityController.class);
                    assertThat(controller.capabilities().skillsWritable()).isTrue();
                });
    }
}
