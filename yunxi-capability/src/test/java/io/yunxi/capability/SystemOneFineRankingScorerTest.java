package io.yunxi.capability;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.agentscope.extensions.judge.jev.ChoiceAnswer;
import io.agentscope.extensions.judge.jev.JevClient;
import io.agentscope.extensions.judge.jev.ScoreAnswer;
import io.agentscope.extensions.judge.jev.SystemOneResult;
import io.agentscope.extensions.judge.jev.Usage;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * SystemOne 精排器测试：把自动选型候选映射为 SystemOne 闭集单选（choice + 概率分布），
 * 按概率降序产出完整偏好序列。判定失败 / 结果缺失一律回退规则式（空列表），不阻断自动选型。
 */
class SystemOneFineRankingScorerTest {

    private final JevClient client = mock(JevClient.class);

    private final SystemOneFineRankingScorer scorer = new SystemOneFineRankingScorer(client);

    private static TaskSignals signals() {
        return new TaskSignals(TaskSignals.MediaType.TEXT, 1_000, false, null);
    }

    @Test
    void ranksByProbabilityAndKeepsAllCandidates() {
        stubResult(new ChoiceAnswer("c", Map.of("c", 0.5d, "a", 0.3d, "b", 0.2d), null));

        List<String> ranked = scorer.rank("agent-1", signals(), new ArrayList<>(List.of("a", "b", "c")));

        assertEquals(List.of("c", "a", "b"), ranked);
    }

    @Test
    void placesTopChoiceFirstThenMissingCandidatesByOriginalOrder() {
        // a 缺概率：top-1 提首，其余按概率降序，缺失候选按原序补位，保证不丢候选。
        stubResult(new ChoiceAnswer("b", Map.of("b", 0.6d, "c", 0.3d), null));

        List<String> ranked = scorer.rank("agent-1", signals(), new ArrayList<>(List.of("a", "b", "c")));

        assertEquals(List.of("b", "c", "a"), ranked);
    }

    @Test
    void fallsBackToRuleBasedOnJudgeFailure() {
        when(client.systemOneBlocking(any())).thenThrow(new IllegalStateException("service down"));

        assertTrue(scorer.rank("agent-1", signals(), new ArrayList<>(List.of("a", "b"))).isEmpty());
    }

    @Test
    void fallsBackToRuleBasedOnNullResult() {
        when(client.systemOneBlocking(any())).thenReturn(null);

        assertTrue(scorer.rank("agent-1", signals(), new ArrayList<>(List.of("a", "b"))).isEmpty());
    }

    @Test
    void fallsBackWhenAnswerMissingOrNotChoice() {
        SystemOneResult noAnswer = new SystemOneResult("decision-model", Map.of(), new Usage(1, 1));
        when(client.systemOneBlocking(any())).thenReturn(noAnswer);
        assertTrue(scorer.rank("agent-1", signals(), new ArrayList<>(List.of("a", "b"))).isEmpty(),
                "缺少选择答案须回退");

        SystemOneResult wrongType = new SystemOneResult("decision-model",
                Map.of("selection", new ScoreAnswer(2.0d, Map.of(), Map.of(), null)), new Usage(1, 1));
        when(client.systemOneBlocking(any())).thenReturn(wrongType);
        assertTrue(scorer.rank("agent-1", signals(), new ArrayList<>(List.of("a", "b"))).isEmpty(),
                "非选择答案须回退");
    }

    @Test
    void skipsRankingForSingleCandidate() {
        List<String> candidates = new ArrayList<>(List.of("a"));
        assertEquals(candidates, scorer.rank("agent-1", signals(), candidates));
    }

    @Test
    void fallsBackWhenCandidatesExceedClosedSetLimit() {
        // SystemOne 闭集选项上限 255：超出即回退规则式，不截断候选（截断会误导判定）。
        List<String> many = new ArrayList<>();
        for (int i = 0; i < 256; i++) {
            many.add("m" + i);
        }
        assertTrue(scorer.rank("agent-1", signals(), many).isEmpty());
    }

    private void stubResult(ChoiceAnswer answer) {
        when(client.systemOneBlocking(any())).thenReturn(
                new SystemOneResult("decision-model", Map.of("selection", answer), new Usage(10, 5)));
    }
}
