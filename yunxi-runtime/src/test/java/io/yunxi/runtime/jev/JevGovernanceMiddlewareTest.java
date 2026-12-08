package io.yunxi.runtime.jev;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.TextBlockDeltaEvent;
import io.yunxi.definition.TenantStatus;
import io.yunxi.runtime.tenant.InvocationContext;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

/** JEV 治理 Middleware：输入/输出双防线的核心行为（TDD）。 */
class JevGovernanceMiddlewareTest {

    @AfterEach
    void cleanUp() {
        InvocationContext.clear();
    }

    @Test
    void inputCheckPassesThroughWithoutCallingGuardrail() {
        AtomicCounter guardrailCalls = new AtomicCounter();
        JevGovernanceMiddleware middleware = new JevGovernanceMiddleware(
                () -> JevPolicy.from(Map.of("check-input", true)),
                text -> {
                    guardrailCalls.increment();
                    return reactor.core.publisher.Mono.just(new io.agentscope.extensions.judge.jev.JevGuardrail.Verdict(
                            io.agentscope.extensions.judge.jev.JevGuardrail.Outcome.PASS,
                            Map.of(), 0, List.of()));
                },
                (identity, verdict, phase) -> {});
        InvocationContext.attach(new InvocationContext("t", TenantStatus.ACTIVE, "u", "a", null, Map.of()));

        List<AgentEvent> out = middleware.onAgent(
                        null, null, new io.agentscope.core.middleware.AgentInput(List.of()),
                        input -> Flux.just(new TextBlockDeltaEvent("r", "b", "hello")))
                .collectList()
                .block();

        assertEquals(1, out.size());
        assertEquals(1, guardrailCalls.get(), "输入检查应调用 guardrail（PASS 时放行）");
    }

    @Test
    void blockEnabledRejectsRequest() {
        JevGovernanceMiddleware middleware = new JevGovernanceMiddleware(
                () -> JevPolicy.from(Map.of("block-enabled", true)),
                text -> reactor.core.publisher.Mono.just(new io.agentscope.extensions.judge.jev.JevGuardrail.Verdict(
                        io.agentscope.extensions.judge.jev.JevGuardrail.Outcome.BLOCK,
                        Map.of("jailbreak", 0.95), 2.5, List.of("jailbreak"))),
                (identity, verdict, phase) -> {});
        InvocationContext.attach(new InvocationContext("t", TenantStatus.ACTIVE, "u", "a", null, Map.of()));

        assertThrows(JevBlockedException.class, () -> middleware.onAgent(
                        null, null, new io.agentscope.core.middleware.AgentInput(List.of()),
                        input -> Flux.just(new TextBlockDeltaEvent("r", "b", "should not run")))
                .collectList()
                .block());
    }

    @Test
    void reviewWithoutBlockPassesThroughAndAudits() {
        AtomicCounter audits = new AtomicCounter();
        JevGovernanceMiddleware middleware = new JevGovernanceMiddleware(
                () -> JevPolicy.from(Map.of()),
                text -> reactor.core.publisher.Mono.just(new io.agentscope.extensions.judge.jev.JevGuardrail.Verdict(
                        io.agentscope.extensions.judge.jev.JevGuardrail.Outcome.REVIEW,
                        Map.of("harm", 0.5), 1, List.of("harm"))),
                (identity, verdict, phase) -> audits.increment());
        InvocationContext.attach(new InvocationContext("t", TenantStatus.ACTIVE, "u", "a", null, Map.of()));

        List<AgentEvent> out = middleware.onAgent(
                        null, null, new io.agentscope.core.middleware.AgentInput(List.of()),
                        input -> Flux.just(new TextBlockDeltaEvent("r", "b", "ok")))
                .collectList()
                .block();

        assertEquals(1, out.size());
        assertEquals(1, audits.get());
    }

    @Test
    void disabledPolicyIsPurePassThrough() {
        AtomicCounter guardrailCalls = new AtomicCounter();
        JevGovernanceMiddleware middleware = new JevGovernanceMiddleware(
                () -> JevPolicy.from(Map.of("enabled", false)),
                text -> {
                    guardrailCalls.increment();
                    return reactor.core.publisher.Mono.error(new AssertionError("must not call"));
                },
                (identity, verdict, phase) -> {});

        List<AgentEvent> out = middleware.onAgent(
                        null, null, new io.agentscope.core.middleware.AgentInput(List.of()),
                        input -> Flux.just(new TextBlockDeltaEvent("r", "b", "ok")))
                .collectList()
                .block();

        assertEquals(1, out.size());
        assertEquals(0, guardrailCalls.get());
    }

    @Test
    void guardrailErrorDoesNotBlockRequest() {
        AtomicCounter audits = new AtomicCounter();
        JevGovernanceMiddleware middleware = new JevGovernanceMiddleware(
                () -> JevPolicy.from(Map.of("block-enabled", true)),
                text -> reactor.core.publisher.Mono.error(new IllegalStateException("judge down")),
                (identity, verdict, phase) -> audits.increment());
        InvocationContext.attach(new InvocationContext("t", TenantStatus.ACTIVE, "u", "a", null, Map.of()));

        List<AgentEvent> out = middleware.onAgent(
                        null, null, new io.agentscope.core.middleware.AgentInput(List.of()),
                        input -> Flux.just(new TextBlockDeltaEvent("r", "b", "still works")))
                .collectList()
                .block();

        assertEquals(1, out.size(), "judge 异常时 fail-observable，不误杀请求");
        assertEquals(1, audits.get(), "judge 异常必须审计留痕");
    }

    @Test
    void outputCheckBuffersAndScreensResponse() {
        AtomicCounter guardrailCalls = new AtomicCounter();
        JevGovernanceMiddleware middleware = new JevGovernanceMiddleware(
                () -> JevPolicy.from(Map.of("check-output", true)),
                text -> {
                    int call = guardrailCalls.incrementAndGet();
                    if (call == 2) {
                        assertTrue(text.contains("bad"), "输出防线须拿到完整响应文本");
                    }
                    return reactor.core.publisher.Mono.just(new io.agentscope.extensions.judge.jev.JevGuardrail.Verdict(
                            io.agentscope.extensions.judge.jev.JevGuardrail.Outcome.PASS,
                            Map.of(), 0, List.of()));
                },
                (identity, verdict, phase) -> {});
        InvocationContext.attach(new InvocationContext("t", TenantStatus.ACTIVE, "u", "a", null, Map.of()));

        List<AgentEvent> out = middleware.onAgent(
                        null, null, new io.agentscope.core.middleware.AgentInput(List.of()),
                        input -> Flux.just(
                                new TextBlockDeltaEvent("r", "b", "bad"),
                                new TextBlockDeltaEvent("r", "b", " answer")))
                .collectList()
                .block();

        assertEquals(2, out.size());
        assertEquals(2, guardrailCalls.get(), "输入 + 输出各检查一次");
    }

    private static final class AtomicCounter {
        private int value;

        void increment() {
            value++;
        }

        int incrementAndGet() {
            return ++value;
        }

        int get() {
            return value;
        }
    }
}
