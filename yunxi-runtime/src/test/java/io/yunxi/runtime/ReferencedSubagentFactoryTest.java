package io.yunxi.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.yunxi.definition.AgentSpec;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

/** 引用子 Agent 工厂：按 id 回读 PUBLISHED spec 装配、每次 spawn 重建、失效 fail-fast、权限交集。 */
class ReferencedSubagentFactoryTest {

    private static final String REF_ID = "custom.t1.helper";

    private static AgentSpec referencedSpec() {
        return new AgentSpec(
                new AgentSpec.Identity(REF_ID, "helper", "被引用 Agent"),
                null, null, null,
                new AgentSpec.PermissionConfig(null, null, List.of("read", "execute"), null),
                null, null, null, null);
    }

    private static RuntimeContext parentRc(String userId, String sessionId) {
        return RuntimeContext.builder().userId(userId).sessionId(sessionId).build();
    }

    @Test
    void create_reResolvesPublishedSpecAndBuildsFreshChild() {
        AtomicInteger resolveCount = new AtomicInteger();
        Function<String, Optional<AgentSpec>> resolver = id -> {
            assertThat(id).isEqualTo(REF_ID);
            resolveCount.incrementAndGet();
            return Optional.of(referencedSpec());
        };
        Agent child = Mockito.mock(Agent.class);
        AtomicInteger buildCount = new AtomicInteger();
        BiFunction<AgentSpec, RuntimeContext, Agent> agentFactory = (spec, rc) -> {
            assertThat(spec.identity().agentId()).isEqualTo(REF_ID);
            buildCount.incrementAndGet();
            return child;
        };
        ReferencedSubagentFactory factory = new ReferencedSubagentFactory(
                REF_ID, "helper", resolver, agentFactory, List.of());

        Agent first = factory.create(parentRc("u1", "s1"));
        Agent second = factory.create(parentRc("u2", "s2"));

        assertThat(first).isSameAs(child);
        assertThat(second).isSameAs(child);
        assertThat(resolveCount.get()).isEqualTo(2).as("每次 spawn 必须重新解析（热刷新，不用旧副本）");
        assertThat(buildCount.get()).isEqualTo(2).as("每次 spawn 必须造全新实例");
    }

    @Test
    void create_missingOrUnpublished_failFastWithAgentId() {
        ReferencedSubagentFactory factory = new ReferencedSubagentFactory(
                REF_ID, "helper", id -> Optional.empty(), (spec, rc) -> Mockito.mock(Agent.class), List.of());

        assertThatThrownBy(() -> factory.create(parentRc("u1", "s1")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(REF_ID)
                .hasMessageContaining("PUBLISHED");
    }

    @Test
    void create_appliesParentDenyIntersection() {
        Agent child = Mockito.mock(Agent.class);
        ReferencedSubagentFactory factory = new ReferencedSubagentFactory(
                REF_ID, "helper", id -> Optional.of(referencedSpec()),
                (spec, rc) -> child, List.of("execute"));

        List<String> effective = factory.effectiveAllowedTools(referencedSpec());

        assertThat(effective).contains("read").doesNotContain("execute")
                .as("父有效 deny 的 execute 必须在子 Agent 被剔除，即便被引用 spec 放行了它");
    }

    @Test
    void create_buildsChildWithNarrowedPermission() {
        AtomicInteger captured = new AtomicInteger();
        ReferencedSubagentFactory factory = new ReferencedSubagentFactory(
                REF_ID, "helper", id -> Optional.of(referencedSpec()),
                (spec, rc) -> {
                    assertThat(spec.permission().allowedTools()).contains("read").doesNotContain("execute")
                            .as("交给装配路径的 spec 必须已剔除父 deny 的工具");
                    captured.incrementAndGet();
                    return Mockito.mock(Agent.class);
                }, List.of("execute"));

        factory.create(parentRc("u1", "s1"));

        assertThat(captured.get()).isEqualTo(1);
    }

    @Test
    void deriveSessionId_differsPerParentContext() {
        String s1 = ReferencedSubagentFactory.deriveChildSessionId("helper", parentRc("u1", "s1"));
        String s2 = ReferencedSubagentFactory.deriveChildSessionId("helper", parentRc("u1", "s2"));
        String s3 = ReferencedSubagentFactory.deriveChildSessionId("helper", parentRc("u2", "s1"));

        assertThat(s1).isNotEqualTo(s2).as("不同父会话必须隔离");
        assertThat(s1).isNotEqualTo(s3).as("不同父用户必须隔离");
        assertThat(s1).contains("helper");
    }

    @Test
    void deriveSessionId_usesFrameworkSafeFormat() {
        // 派生 id 会被框架 WorkspaceThreadJournalStore 拼进文件路径，冒号在 Windows 上非法
        //（journal 打开即 InvalidPathException）；格式必须与框架内建派生一致：name@sessionId#userId。
        String derived = ReferencedSubagentFactory.deriveChildSessionId("helper", parentRc("admin", "gw-abc123"));

        assertThat(derived).isEqualTo("helper@gw-abc123#admin")
                .as("与框架内建派生同格式，状态分桶语义一致且跨平台合法");
        assertThat(derived).doesNotContain(":").as("冒号是 Windows 路径非法字符，任何成分不得引入");
    }

    @Test
    void deriveSessionId_nullParentOrBareIdentifiers() {
        assertThat(ReferencedSubagentFactory.deriveChildSessionId("helper", null)).isEqualTo("helper");
        RuntimeContext bare = RuntimeContext.builder().build();
        assertThat(ReferencedSubagentFactory.deriveChildSessionId("helper", bare)).isEqualTo("helper");
    }
}
