package io.yunxi.app.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.agentscope.core.skill.repository.ClasspathSkillRepository;
import io.yunxi.config.ConfigCenter;
import io.yunxi.observability.AdminAuditSink;
import io.yunxi.runtime.skill.TenantRoutingSkillRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** 技能管理 API 必须与框架可写技能仓同生共死，避免在默认装配下产生不可注入的控制器。 */
class SkillAdminControllerWiringTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withBean(ConfigCenter.class, () -> mock(ConfigCenter.class))
            .withBean(AdminAuditSink.class, () -> mock(AdminAuditSink.class))
            .withBean(ClasspathSkillRepository.class, () -> mock(ClasspathSkillRepository.class))
            .withBean(TenantRoutingSkillRepository.class, () -> mock(TenantRoutingSkillRepository.class))
            .withUserConfiguration(SkillAdminController.class);

    @Test
    void notExposedWhenFrameworkWritableSkillRepositoryIsDisabled() {
        runner.run(context -> assertThat(context).doesNotHaveBean(SkillAdminController.class));
    }

    @Test
    void exposedWhenFrameworkWritableSkillRepositoryIsEnabled() {
        runner.withPropertyValues("yunxi.skill.jdbc.enabled=true")
                .run(context -> assertThat(context).hasSingleBean(SkillAdminController.class));
    }
}
