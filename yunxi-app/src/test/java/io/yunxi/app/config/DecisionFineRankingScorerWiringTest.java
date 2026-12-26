package io.yunxi.app.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.mockito.Mockito.mock;

import io.agentscope.extensions.judge.jev.JevClient;
import io.yunxi.app.RuntimeConfiguration;
import io.yunxi.capability.RuleBasedFineRankingScorer;
import io.yunxi.capability.SystemOneFineRankingScorer;
import io.yunxi.capability.TaskSignals;
import io.yunxi.capability.Telev1FineRankingScorer;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/**
 * 自动选型精排装配契约：impl 与 JevClient 的组合必须显式可预期，
 * 不允许 systemone 通道在无 JevClient 时隐式切换到 chat 通道（会去调用未配置的本地决策模型）。
 */
class DecisionFineRankingScorerWiringTest {

    private final RuntimeConfiguration configuration = new RuntimeConfiguration();

    @Test
    @SuppressWarnings("unchecked")
    void systemoneImpl_withoutJevClient_degradesToIdentityRuleBased() {
        ObjectProvider<JevClient> provider = mock(ObjectProvider.class);

        var scorer = configuration.decisionFineRankingScorer("systemone", "ollama:tev1:0.8b", provider);

        assertInstanceOf(RuleBasedFineRankingScorer.class, scorer,
                "无 SystemOne 客户端时不得隐式切换到 chat 通道");
        List<String> candidates = List.of("model-a", "model-b");
        assertEquals(candidates, scorer.rank("agent-1",
                new TaskSignals(TaskSignals.MediaType.TEXT, 100, false, null), candidates));
    }

    @Test
    @SuppressWarnings("unchecked")
    void chatImpl_buildsTelev1ScorerExplicitly() {
        ObjectProvider<JevClient> provider = mock(ObjectProvider.class);

        var scorer = configuration.decisionFineRankingScorer("chat", "ollama:tev1:0.8b", provider);

        assertInstanceOf(Telev1FineRankingScorer.class, scorer);
    }

    @Test
    @SuppressWarnings("unchecked")
    void systemoneImpl_withJevClient_buildsSystemOneScorer() {
        ObjectProvider<JevClient> provider = mock(ObjectProvider.class);
        org.mockito.Mockito.when(provider.getIfAvailable()).thenReturn(mock(JevClient.class));

        var scorer = configuration.decisionFineRankingScorer("systemone", "ollama:tev1:0.8b", provider);

        assertInstanceOf(SystemOneFineRankingScorer.class, scorer);
    }
}
