package io.yunxi.runtime.jev;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 单一 JEV 配置：从 ConfigCenter 的不透明片段解析，含默认值与校验（TDD）。 */
class JevPolicyTest {

    @Test
    void defaultsAreConservative() {
        JevPolicy policy = JevPolicy.from(Map.of());

        assertTrue(policy.enabled());
        assertTrue(policy.checkInput());
        assertFalse(policy.checkOutput(), "输出缓冲改变流式语义，默认关闭");
        assertFalse(policy.blockEnabled(), "判定质量未验证前只告警不阻断");
        assertEquals(0.35, policy.reviewThreshold(), 1e-9);
        assertEquals(0.7, policy.actionThreshold(), 1e-9);
        assertEquals(2.0, policy.severityBlockThreshold(), 1e-9);
        assertEquals(List.of(), policy.hazards());
    }

    @Test
    void parsesSwitchesAndThresholds() {
        JevPolicy policy = JevPolicy.from(Map.of(
                "enabled", true,
                "check-input", true,
                "check-output", true,
                "check-trace", true,
                "block-enabled", true,
                "review-threshold", 0.4,
                "action-threshold", 0.75,
                "severity-block-threshold", 2.5));

        assertTrue(policy.checkOutput());
        assertTrue(policy.checkTrace());
        assertTrue(policy.blockEnabled());
        assertEquals(0.4, policy.reviewThreshold(), 1e-9);
        assertEquals(0.75, policy.actionThreshold(), 1e-9);
        assertEquals(2.5, policy.severityBlockThreshold(), 1e-9);
    }

    @Test
    void disabledPolicyDisablesAllChecks() {
        JevPolicy policy = JevPolicy.from(Map.of(
                "enabled", false,
                "check-input", true,
                "check-output", true));

        assertFalse(policy.enabled());
        assertFalse(policy.checkInput());
        assertFalse(policy.checkOutput());
    }

    @Test
    void rejectsInconsistentThresholds() {
        assertThrows(IllegalArgumentException.class, () -> JevPolicy.from(Map.of(
                "review-threshold", 0.8,
                "action-threshold", 0.3)));
    }

    @Test
    void rejectsOutOfRangeThreshold() {
        assertThrows(IllegalArgumentException.class, () -> JevPolicy.from(Map.of(
                "action-threshold", 1.5)));
    }

    @Test
    void parsesHazards() {
        JevPolicy policy = JevPolicy.from(Map.of(
                "hazards", List.of(
                        Map.of("id", "custom", "question", "是否涉及医疗建议？", "action", "BLOCK"))));

        assertEquals(1, policy.hazards().size());
        assertEquals("custom", policy.hazards().get(0).id());
        assertEquals("是否涉及医疗建议？", policy.hazards().get(0).question());
    }
}
