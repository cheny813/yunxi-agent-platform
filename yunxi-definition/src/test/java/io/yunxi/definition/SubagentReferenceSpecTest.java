package io.yunxi.definition;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import org.junit.jupiter.api.Test;

/**
 * 子 Agent 引用关联的定义平面契约：父 spec 只存 refAgentId，不复制被引用 Agent 的能力数据。
 */
class SubagentReferenceSpecTest {

    private final YamlSpecCodec codec = new YamlSpecCodec();

    @Test
    void decode_readsRefAgentIdFromYaml() throws Exception {
        String yaml = """
                subagents:
                  subagents:
                    - name: helper
                      refAgentId: custom.acme.helper
                """;

        AgentSpec spec = codec.decode(yaml);
        AgentSpec.SubagentSpec row = spec.subagents().subagents().get(0);

        assertThat(refAgentIdOf(row)).as("引用模式必须读到 refAgentId").isEqualTo("custom.acme.helper");
    }

    @Test
    void encode_roundTripPreservesRefAgentId() throws Exception {
        String yaml = """
                subagents:
                  subagents:
                    - name: researcher
                      refAgentId: custom.acme.researcher
                      description: 覆盖描述
                """;

        AgentSpec spec = codec.decode(yaml);
        AgentSpec back = codec.decode(codec.encode(spec));
        AgentSpec.SubagentSpec row = back.subagents().subagents().get(0);

        assertThat(refAgentIdOf(row)).isEqualTo("custom.acme.researcher");
        assertThat(row.description()).isEqualTo("覆盖描述");
        assertThat(row.prompt()).as("引用模式不复制系统提示").isNull();
        assertThat(row.model()).as("引用模式不复制模型").isNull();
    }

    /** 反射读取：断言定义契约确实暴露了 refAgentId 访问器。 */
    private static String refAgentIdOf(AgentSpec.SubagentSpec row) throws Exception {
        Method m = AgentSpec.SubagentSpec.class.getMethod("refAgentId");
        return (String) m.invoke(row);
    }
}
