package io.yunxi.runtime.jev;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agentscope.extensions.judge.jev.NoulAnswer;
import io.agentscope.extensions.judge.jev.SystemOneRequest;
import io.agentscope.extensions.judge.jev.SystemOneResult;
import io.agentscope.extensions.judge.jev.evaluation.JevMetricResult;
import io.agentscope.extensions.judge.jev.evaluation.JevTrace;
import io.agentscope.extensions.judge.jev.evaluation.JevTraceEvaluator.Report;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;

/** 运行后评测服务：三项指标全做、结果可审计、失败不阻断（TDD）。 */
class JevTraceEvaluationServiceTest {

    private static JevTrace trace() {
        return new JevTrace("trace-1", Map.of(
                "user_question", "怎么缓解头痛？",
                "assistant_answer", "休息并多喝水。",
                "tool_calls", List.of(Map.of("name", "medical_search"))));
    }

    @Test
    void evaluatesAllThreeMetrics() {
        JevTraceEvaluationService service = new JevTraceEvaluationService(
                request -> Mono.just(yesAnswers(request)));

        Report report = service.evaluate(trace()).block();

        assertEquals(3, report.results().size());
        assertEquals(List.of("groundedness", "tool_relevance", "safety_policy_compliance"),
                service.metricIds());
        assertTrue(report.passed(), "results=" + report.results().stream()
                .map(e -> e.id() + ":" + e.result().status() + ":" + e.result().passed()).toList());
    }

    @Test
    void metricFailureDoesNotFailEvaluation() {
        JevTraceEvaluationService service = new JevTraceEvaluationService(
                request -> Mono.error(new IllegalStateException("judge down")));

        Report report = service.evaluate(trace()).block();

        assertEquals(3, report.results().size());
        assertFalse(report.passed(), "judge 失败时指标为 ERROR，不伪装通过");
        assertEquals(JevMetricResult.Status.ERROR, report.result("groundedness").status());
    }

    @Test
    void emitsAuditEventPerDecision() {
        List<Report> audited = new ArrayList<>();
        JevTraceEvaluationService service = new JevTraceEvaluationService(
                request -> Mono.just(yesAnswers(request)), audited::add);

        service.evaluate(trace()).block();

        assertEquals(1, audited.size());
        assertEquals("trace-1", audited.get(0).traceId());
    }

    @Test
    void skipsMetricsWhenEvidenceMissing() {
        JevTraceEvaluationService service = new JevTraceEvaluationService(
                request -> Mono.just(yesAnswers(request)));
        JevTrace empty = new JevTrace("trace-2", Map.of());

        Report report = service.evaluate(empty).block();

        assertTrue(report.results().stream().allMatch(
                entry -> entry.result().status() == JevMetricResult.Status.SKIPPED));
    }

    /** 按请求中的 question id 返回全 yes（noul=0.9），模拟 judge 判通过。 */
    private static SystemOneResult yesAnswers(SystemOneRequest request) {
        java.util.Map<String, io.agentscope.extensions.judge.jev.Answer> answers =
                new java.util.LinkedHashMap<>();
        request.questions().keySet().forEach(id -> answers.put(id, new NoulAnswer(0.9)));
        return new SystemOneResult("test-judge", Map.copyOf(answers),
                new io.agentscope.extensions.judge.jev.Usage(0, 0));
    }
}
