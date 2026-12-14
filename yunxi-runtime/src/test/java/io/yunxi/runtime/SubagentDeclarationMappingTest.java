package io.yunxi.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import io.agentscope.harness.agent.subagent.SubagentDeclaration;
import io.yunxi.definition.AgentSpec;
import java.lang.reflect.Method;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 编排字段翻译：框架 beta2 只有单一 steps 字段（maxIters() 是其 deprecated 别名，写同一字段）。
 * yunxi 定义平面保留 maxIters/steps 两名仅为兼容历史 YAML，装配点按「steps 优先、maxIters 兜底」归一。
 */
class SubagentDeclarationMappingTest {

    @Test
    void stepsWinsOverMaxItersAndNoDeprecatedCall() throws Exception {
        AgentSpec.SubagentSpec source = new AgentSpec.SubagentSpec(
                "researcher", "research", "do research", null, List.of(), List.of(),
                7, 3, "SUBAGENT");

        SubagentDeclaration declaration = map(source);

        assertThat(declaration.getSteps()).as("steps 声明优先（maxIters=7 不应覆盖）").isEqualTo(3);
    }

    @Test
    void maxItersUsedAsFallbackWhenStepsAbsent() throws Exception {
        AgentSpec.SubagentSpec source = new AgentSpec.SubagentSpec(
                "researcher", "research", "do research", null, List.of(), List.of(),
                7, null, "SUBAGENT");

        SubagentDeclaration declaration = map(source);

        assertThat(declaration.getSteps()).as("steps 缺省时回落 maxIters").isEqualTo(7);
    }

    @Test
    void unspecifiedOptionalFieldsFallBackToFrameworkDefaults() throws Exception {
        AgentSpec.SubagentSpec source = new AgentSpec.SubagentSpec(
                "researcher", "research", "do research", null, null, null,
                null, null, null);

        SubagentDeclaration declaration = map(source);

        assertThat(declaration.getMode()).isEqualTo(SubagentDeclaration.Mode.SUBAGENT);
        assertThat(declaration.getTools()).isEmpty();
        assertThat(declaration.getSkills()).isEmpty();
    }

    private static SubagentDeclaration map(AgentSpec.SubagentSpec source) throws Exception {
        Method m = AgentConfigurer.class.getDeclaredMethod("toSubagentDeclaration", AgentSpec.SubagentSpec.class);
        m.setAccessible(true);
        return (SubagentDeclaration) m.invoke(null, source);
    }
}
