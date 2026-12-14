package io.yunxi.app.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.agentscope.core.skill.AgentSkill;
import io.agentscope.core.skill.repository.ClasspathSkillRepository;
import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.Tenant;
import io.yunxi.observability.AdminAuditSink;
import io.yunxi.runtime.skill.TenantRoutingSkillRepository;
import io.yunxi.runtime.tenant.TenantContext;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

/** 技能管理契约：管理端读写必须落在指定租户 scope 并留审计。 */
class SkillAdminControllerTest {

    private final TenantRoutingSkillRepository repository = mock(TenantRoutingSkillRepository.class);
    private final ClasspathSkillRepository builtinRepository = mock(ClasspathSkillRepository.class);
    private final ConfigCenter configCenter = mock(ConfigCenter.class);
    private final AdminAuditSink auditSink = mock(AdminAuditSink.class);
    private final SkillAdminController controller =
            new SkillAdminController(repository, builtinRepository, configCenter, auditSink);

    @AfterEach
    void clearContext() {
        TenantContext.clear();
    }

    @Test
    void listBindsTenantScope() {
        when(configCenter.getTenant("t1")).thenReturn(Optional.of(Tenant.active("t1", "t1")));
        when(repository.getAllSkills()).thenAnswer(invocation -> {
            assertThat(TenantContext.current()).isEqualTo("t1");
            return List.of(new AgentSkill("skill-a", "desc", "content", Map.of()));
        });

        var response = controller.list("t1");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat((List<?>) response.getBody()).hasSize(1);
        assertThat(TenantContext.current()).isNull();
    }

    @Test
    void listIncludesReadOnlyBuiltinsAndTenantWinsOnSameName() {
        when(configCenter.getTenant("t1")).thenReturn(Optional.of(Tenant.active("t1", "t1")));
        when(builtinRepository.getAllSkills()).thenReturn(List.of(
                new AgentSkill("built-in", "内置技能", "body", Map.of(), "classpath"),
                new AgentSkill("shared", "内置同名", "builtin body", Map.of(), "classpath")));
        when(repository.getAllSkills()).thenReturn(List.of(
                new AgentSkill("shared", "租户技能", "tenant body", Map.of(), "admin")));

        var response = controller.list("t1");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        @SuppressWarnings("unchecked")
        List<SkillAdminController.SkillView> views =
                (List<SkillAdminController.SkillView>) response.getBody();
        assertThat(views).hasSize(2);
        SkillAdminController.SkillView builtin = views.stream()
                .filter(view -> view.name().equals("built-in"))
                .findFirst()
                .orElseThrow();
        assertThat(builtin.readOnly()).isTrue();
        SkillAdminController.SkillView tenant = views.stream()
                .filter(view -> view.name().equals("shared"))
                .findFirst()
                .orElseThrow();
        assertThat(tenant.description()).isEqualTo("租户技能");
        assertThat(tenant.readOnly()).isFalse();
    }

    @Test
    void unknownTenantIsRejected() {
        when(configCenter.getTenant("missing")).thenReturn(Optional.empty());

        var response = controller.list("missing");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void saveWritesThroughFrameworkRepository() {
        when(configCenter.getTenant("t1")).thenReturn(Optional.of(Tenant.active("t1", "t1")));
        when(repository.skillExists("skill-b")).thenReturn(false);
        when(repository.save(any(), anyBoolean())).thenReturn(true);
        when(repository.getSkill("skill-b")).thenReturn(
                new AgentSkill("skill-b", "desc", "body", Map.of()));

        var response = controller.create(new SkillAdminController.SkillRequest(
                "t1", "skill-b", "desc", "---\nname: skill-b\n---\nbody"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(repository).save(any(), anyBoolean());
        verify(auditSink).emit(any());
        assertThat(TenantContext.current()).isNull();
    }

    @Test
    void duplicateCreateIsRejected() {
        when(configCenter.getTenant("t1")).thenReturn(Optional.of(Tenant.active("t1", "t1")));
        when(repository.skillExists("skill-b")).thenReturn(true);

        var response = controller.create(new SkillAdminController.SkillRequest(
                "t1", "skill-b", "desc", "body"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }
}
