package io.yunxi.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import io.agentscope.harness.agent.memory.MemoryConfig;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** 记忆治理接线契约：能力真值必须经框架原生扩展点注入 flush / consolidation 提示词。 */
class AgentConfigurerMemoryTest {

    @Test
    void memoryConfigInjectsCapabilityTruthIntoFrameworkPrompts() {
        MemoryConfig config = AgentConfigurer.toMemoryConfig(
                new MemoryProperties(), Set.of("evaluate_recipe", "search_public_dishes"));

        assertThat(config.flushPrompt())
                .as("flush 阶段须禁止把工具被拒写成长期事实")
                .contains("evaluate_recipe", "瞬时", "Permission denied by rules");
        assertThat(config.consolidationPrompt())
                .as("consolidation 阶段须按能力真值裁决过期条目")
                .contains("evaluate_recipe", "[superseded]", "新事实覆盖旧事实");
        assertThat(String.format(config.consolidationPrompt(), 4000, 16000))
                .doesNotContain("%d");
    }
}
