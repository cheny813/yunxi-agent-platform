package io.yunxi.app.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 能力真值刷新时对既有长期记忆的确定性失效写入端契约。 */
class MemoryCapabilityInvalidationTest {

    private static final Set<String> TOOLS = Set.of("evaluate_recipe", "search_public_dishes");

    @Test
    void supersedesConflictingToolStatusWithoutDeletingHistory() {
        String memory = """
                # 长期记忆

                - [observed] 2026-12-14: `rag_retrieve` 返回 Permission denied by rules，未获取知识库内容。
                - [observed] 2026-12-14: `evaluate_recipe` was NOT available/connected in this environment。
                - [current] 2026-12-22: `nutrition-mcp` 已启用，`evaluate_recipe` 已装入工具箱。
                - [user] 偏好低盐、易消化的老人餐。
                """;

        String result = MemoryCapabilityInvalidation.supersede(
                memory, TOOLS, "resident-nutrition-assistant", "2026-12-22");

        assertThat(result).contains("- [user] 偏好低盐、易消化的老人餐。");
        assertThat(result).contains("- [current] 2026-12-22: `nutrition-mcp` 已启用");
        assertThat(result).contains(MemoryCapabilityInvalidation.SUPERSEDED_HEADER);
        assertThat(result).contains(
                "- [superseded] [observed] 2026-12-14: `evaluate_recipe` was NOT available/connected in this environment。");
        assertThat(result).doesNotContain("\n- [observed] 2026-12-14: `evaluate_recipe` was NOT available/connected");
        assertThat(result).contains("`rag_retrieve` 返回 Permission denied by rules");
        assertThat(result).contains("能力真值刷新");
    }

    @Test
    void leavesMemoryUntouchedWhenNoEquippedToolConflictExists() {
        String memory = """
                # 长期记忆

                - [observed] 2026-12-14: `rag_retrieve` 返回 Permission denied by rules。
                - [user] 偏好低盐饮食。
                """;

        assertThat(MemoryCapabilityInvalidation.supersede(
                memory, TOOLS, "resident-nutrition-assistant", "2026-12-22"))
                .isNull();
    }

    @Test
    void keepsGuardrailLinesThatMentionHistoricalDenialButRejectIt() {
        String memory = """
                # 长期记忆

                - [standing] 工具可用性**只以本次请求实际可见的工具列表为准**；历史会话中「工具缺失 / Permission denied by rules」的旧记录不反映当前能力，不得据此降级或检索记忆核实。`evaluate_recipe` 可见时必须直接调用。
                - [observed] 2026-12-14: `evaluate_recipe` 不可用，返回 Permission denied by rules。
                """;

        String result = MemoryCapabilityInvalidation.supersede(
                memory, TOOLS, "resident-nutrition-assistant", "2026-12-22");

        assertThat(result).contains("- [standing] 工具可用性**只以本次请求实际可见的工具列表为准**");
        assertThat(result).contains("- [superseded] [observed] 2026-12-14: `evaluate_recipe` 不可用");
    }

    @Test
    void supersedesPolicyDenialAndSkillNotFoundAlongsideEquippedTool() {
        String memory = """
                # 长期记忆

                - [observed] 2026-12-20: `evaluate_recipe` 返回 Blocked by caller policy: tool 'evaluate_recipe' is not permitted for this caller。
                - [observed] 2026-12-20: `evaluate_recipe` 返回 Permission denied by user。
                - [observed] 2026-12-20: `load_skill_through_path` 返回 Skill not found: 'text-clean'。
                - [user] 偏好低盐饮食。
                """;

        String result = MemoryCapabilityInvalidation.supersede(
                memory, Set.of("evaluate_recipe", "load_skill_through_path"),
                "resident-nutrition-assistant", "2026-12-22");

        assertThat(result).contains("- [user] 偏好低盐饮食。");
        assertThat(result).contains("- [superseded] [observed] 2026-12-20: `evaluate_recipe` 返回 Blocked by caller policy");
        assertThat(result).contains("- [superseded] [observed] 2026-12-20: `evaluate_recipe` 返回 Permission denied by user。");
        assertThat(result).contains("- [superseded] [observed] 2026-12-20: `load_skill_through_path` 返回 Skill not found");
    }

    @Test
    void routesStructuredFactClaimsThroughStatusResolver() {
        String memory = """
                # 长期记忆

                - [claim] key=用户|父亲|女儿|家庭 source=INFERRED stated=2026-12-20 valid=2026-12-20 value=是
                - [claim] key=用户|父亲|女儿|家庭 source=USER stated=2026-12-22 valid=2026-12-22 value=否
                - [user] 偏好低盐饮食。
                """;

        String result = MemoryCapabilityInvalidation.supersede(
                memory, TOOLS, "resident-nutrition-assistant", "2026-12-22");

        assertThat(result).contains(MemoryCapabilityInvalidation.SUPERSEDED_HEADER);
        assertThat(result).contains("- [superseded] [claim] key=用户|父亲|女儿|家庭 source=INFERRED");
        assertThat(result).contains("- [claim] key=用户|父亲|女儿|家庭 source=USER stated=2026-12-22");
        assertThat(result).contains("- [user] 偏好低盐饮食。");
    }

    @Test
    void invalidateMarksWorkspaceMemoryAndAppendsDailyTruthOnce(@TempDir Path workspace) throws Exception {
        Path userDir = workspace.resolve("demo-user");
        Path memoryDir = userDir.resolve("memory");
        Files.createDirectories(memoryDir);
        Path memoryMd = userDir.resolve("MEMORY.md");
        Files.writeString(memoryMd, """
                # 长期记忆

                - [observed] 2026-12-14: `evaluate_recipe` 不可用，返回 Permission denied by rules。
                - [user] 偏好低盐饮食。
                """, StandardCharsets.UTF_8);
        Path daily = memoryDir.resolve(LocalDate.now() + ".md");
        String existingDaily = "- [observed] 保留原始流水。\n";
        Files.writeString(daily, existingDaily, StandardCharsets.UTF_8);

        MemoryCapabilityInvalidation invalidation = new MemoryCapabilityInvalidation(workspace);
        assertThat(invalidation.invalidate("resident-nutrition-assistant", TOOLS)).isEqualTo(1);
        assertThat(invalidation.invalidate("resident-nutrition-assistant", TOOLS)).isEqualTo(0);

        String updatedMemory = Files.readString(memoryMd, StandardCharsets.UTF_8);
        assertThat(updatedMemory).contains("- [superseded] [observed] 2026-12-14: `evaluate_recipe` 不可用");
        assertThat(updatedMemory).contains("- [user] 偏好低盐饮食。");

        String updatedDaily = Files.readString(daily, StandardCharsets.UTF_8);
        assertThat(updatedDaily).startsWith(existingDaily);
        assertThat(updatedDaily).contains("resident-nutrition-assistant");
        assertThat(updatedDaily).contains("`evaluate_recipe`");
        assertThat(updatedDaily.split("能力真值已刷新", -1)).hasSize(2);
    }
}
