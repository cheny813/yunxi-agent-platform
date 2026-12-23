package io.yunxi.runtime.memory;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import org.junit.jupiter.api.Test;

/** 记忆治理提示词契约：能力真值注入、过期断言失效、瞬时状态不落长期记忆。 */
class MemoryGovernancePromptsTest {

    @Test
    void flushPromptRecordsCapabilityTruthAndRejectsEphemeralToolStatus() {
        String prompt = MemoryGovernancePrompts.flushPrompt(
                Set.of("evaluate_recipe", "search_public_dishes"));

        assertThat(prompt).contains("evaluate_recipe", "search_public_dishes");
        assertThat(prompt).contains("本次请求实际可见的工具列表");
        assertThat(prompt).contains("瞬时");
        assertThat(prompt).contains("Permission denied by rules");
    }

    @Test
    void consolidationPromptKeepsFrameworkPlaceholdersAndSupersedesStaleCapabilityClaims() {
        String prompt = MemoryGovernancePrompts.consolidationPrompt(
                Set.of("evaluate_recipe", "search_public_dishes"));

        assertThat(String.format(prompt, 4000, 16000)).doesNotContain("%d");
        assertThat(prompt).contains("evaluate_recipe", "search_public_dishes");
        assertThat(prompt).contains("[superseded]");
        assertThat(prompt).contains("新事实覆盖旧事实");
        assertThat(prompt).contains("不删除原始每日流水");
    }

    @Test
    void emptyCapabilityListDoesNotClaimAnyToolIsAvailable() {
        String prompt = MemoryGovernancePrompts.consolidationPrompt(Set.of());

        assertThat(prompt).contains("当前工具清单为空");
        assertThat(prompt).doesNotContain("evaluate_recipe");
    }

    @Test
    void forbidsAllEphemeralCapabilityStatesIncludingPolicySkillAndModelFailures() {
        String flush = MemoryGovernancePrompts.flushPrompt(Set.of("evaluate_recipe"));
        String consolidation = MemoryGovernancePrompts.consolidationPrompt(Set.of("evaluate_recipe"));

        for (String prompt : new String[] {flush, consolidation}) {
            assertThat(prompt).contains("Blocked by caller policy");
            assertThat(prompt).contains("Permission denied by user");
            assertThat(prompt).contains("Skill not found");
            assertThat(prompt).contains("<available_skills>");
            assertThat(prompt).contains("配额");
        }
    }

    @Test
    void governsIdentityAndRelationshipFactsWithContextAndCorrection() {
        String flush = MemoryGovernancePrompts.flushPrompt(Set.of("memory_search"));
        String consolidation = MemoryGovernancePrompts.consolidationPrompt(Set.of("memory_search"));

        for (String prompt : new String[] {flush, consolidation}) {
            assertThat(prompt).contains("主体", "关系", "对象");
            assertThat(prompt).contains("认证身份");
            assertThat(prompt).contains("[correction]");
            assertThat(prompt).contains("角色扮演");
        }
    }
}
