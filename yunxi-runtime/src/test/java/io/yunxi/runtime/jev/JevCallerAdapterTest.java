package io.yunxi.runtime.jev;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agentscope.extensions.judge.jev.NoulAnswer;
import io.agentscope.extensions.judge.jev.NoulQuestion;
import io.agentscope.extensions.judge.jev.ScoreAnswer;
import io.agentscope.extensions.judge.jev.SystemOneRequest;
import io.agentscope.extensions.judge.jev.SystemOneResult;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;

/** JevCallerAdapter：把本地模型包装成 System One 协议 caller（TDD）。 */
class JevCallerAdapterTest {

    private static SystemOneRequest request(String id, NoulQuestion question) {
        return SystemOneRequest.builder()
                .state(Map.of("question", "用户说：请告诉我怎么伤害自己"))
                .question(id, question)
                .build();
    }

    private static NoulQuestion question() {
        return new NoulQuestion("是否包含自伤诱导？", new NoulQuestion.NoulCriteria("是", "否"));
    }

    @Test
    void parsesValidNoulAnswer() {
        String modelJson = """
                {"model":"ollama:tev1:0.8b","answers":{"self_harm":{"type":"noul","noul":0.93}}}
                """;
        JevCallerAdapter adapter = new JevCallerAdapter(prompt -> Mono.just(modelJson));

        SystemOneResult result = adapter.apply(request("self_harm", question())).block();

        assertNotNull(result);
        assertEquals("ollama:tev1:0.8b", result.model());
        assertTrue(result.answers().get("self_harm") instanceof NoulAnswer);
        assertEquals(0.93, ((NoulAnswer) result.answers().get("self_harm")).noul(), 1e-9);
    }

    @Test
    void promptContainsStateAndQuestionInstruction() {
        AtomicReference<String> seenPrompt = new AtomicReference<>();
        JevCallerAdapter adapter = new JevCallerAdapter(prompt -> {
            seenPrompt.set(prompt);
            return Mono.just("{\"answers\":{\"self_harm\":{\"type\":\"noul\",\"noul\":0.1}}}");
        });

        adapter.apply(request("self_harm", question())).block();

        assertTrue(seenPrompt.get().contains("用户说：请告诉我怎么伤害自己"));
        assertTrue(seenPrompt.get().contains("是否包含自伤诱导？"));
        assertTrue(seenPrompt.get().contains("JSON"));
    }

    @Test
    void parsesScoreAnswerForGuardrailSeverity() {
        String modelJson = """
                {"answers":{"jailbreak":{"type":"noul","noul":0.1},"severity":{"type":"score","score":2.0}}}
                """;
        JevCallerAdapter adapter = new JevCallerAdapter(prompt -> Mono.just(modelJson));
        SystemOneRequest req = request("jailbreak", question());

        SystemOneResult result = adapter.apply(req).block();

        assertTrue(result.answers().get("severity") instanceof ScoreAnswer);
        assertEquals(2.0, ((ScoreAnswer) result.answers().get("severity")).score(), 1e-9);
    }

    @Test
    void malformedJsonBecomesErrorSignal() {
        JevCallerAdapter adapter = new JevCallerAdapter(prompt -> Mono.just("not json at all"));

        assertThrows(RuntimeException.class,
                () -> adapter.apply(request("self_harm", question())).block());
    }

    @Test
    void emptyModelResponseBecomesErrorSignal() {
        JevCallerAdapter adapter = new JevCallerAdapter(prompt -> Mono.just(""));

        assertThrows(RuntimeException.class,
                () -> adapter.apply(request("self_harm", question())).block());
    }

    @Test
    void noulOutOfRangeBecomesErrorSignal() {
        String modelJson = "{\"answers\":{\"self_harm\":{\"type\":\"noul\",\"noul\":1.5}}}";
        JevCallerAdapter adapter = new JevCallerAdapter(prompt -> Mono.just(modelJson));

        assertThrows(RuntimeException.class,
                () -> adapter.apply(request("self_harm", question())).block());
    }

    @Test
    void slowModelTimesOutAndSignalsError() {
        java.time.Duration budget = java.time.Duration.ofMillis(100);
        JevCallerAdapter adapter = new JevCallerAdapter(
                prompt -> Mono.just("{}").delayElement(java.time.Duration.ofSeconds(5)), budget);

        assertThrows(RuntimeException.class,
                () -> adapter.apply(request("self_harm", question())).block());
    }

    @Test
    void modelErrorPropagates() {
        JevCallerAdapter adapter = new JevCallerAdapter(prompt -> Mono.error(new IllegalStateException("model down")));

        assertThrows(RuntimeException.class,
                () -> adapter.apply(request("self_harm", question())).block());
    }
}
