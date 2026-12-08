package io.yunxi.runtime.jev;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agentscope.extensions.judge.jev.Answer;
import io.agentscope.extensions.judge.jev.NoulAnswer;
import io.agentscope.extensions.judge.jev.Question;
import io.agentscope.extensions.judge.jev.ScoreAnswer;
import io.agentscope.extensions.judge.jev.SystemOneRequest;
import io.agentscope.extensions.judge.jev.SystemOneResult;
import io.agentscope.extensions.judge.jev.Usage;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;
import reactor.core.publisher.Mono;

/**
 * 把本地模型包装成 JEV System One protocol caller。
 *
 * <p>{@code JevJudge(Function<SystemOneRequest, Mono<SystemOneResult>>, Duration)} 是框架原生的可注入入口；
 * 本适配器实现这个 Function：把 state + 结构化 Question 序列化成 prompt 交给本地模型，
 * 再把模型的 JSON 输出解析成 {@link SystemOneResult}。判定逻辑（阈值 / PASS-FAIL / 状态机）全在框架
 * {@code JevJudge.evaluate} 里，本类不做任何判定，只做协议适配。
 *
 * <p>模型调用以 {@link Function<String, Mono<String>>} 注入，便于测试与替换 provider；生产装配时绑定到
 * yunxi 模型路由（{@code ModelResolver.resolve(id)} + {@code stream()}），调用失败/输出非法一律转成 error signal，
 * 由 JevJudge 的 {@code onErrorResume} 收敛为 ERROR 结果（fail-observable，不静默）。
 */
public final class JevCallerAdapter implements Function<SystemOneRequest, Mono<SystemOneResult>> {

    /** JSON 序列化器，用于把请求构造成 prompt 及解析模型 JSON 输出。 */
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** 本地模型调用器：入参 prompt、返回模型文本输出。 */
    private final Function<String, Mono<String>> llmInvoker;
    /** 判定超时预算，超时转 error signal（fail-observable）。 */
    private final java.time.Duration budget;

    /** 注入本地模型调用器：入参 prompt，返回模型文本输出；默认预算 3 秒。 */
    public JevCallerAdapter(Function<String, Mono<String>> llmInvoker) {
        this(llmInvoker, java.time.Duration.ofSeconds(3));
    }

    /** 注入调用器与超时预算：judge 模型慢/不可用时限时 fail-observable，不拖垮请求。 */
    public JevCallerAdapter(Function<String, Mono<String>> llmInvoker, java.time.Duration budget) {
        if (llmInvoker == null) {
            throw new IllegalArgumentException("llmInvoker must not be null");
        }
        this.llmInvoker = llmInvoker;
        this.budget = java.util.Objects.requireNonNull(budget, "budget");
    }

    /** 构造 prompt → 调模型 → 限时 → 解析输出；失败一律转 error signal 供 JevJudge 收敛。 */
    @Override
    public Mono<SystemOneResult> apply(SystemOneRequest request) {
        if (request == null) {
            return Mono.error(new IllegalArgumentException("request must not be null"));
        }
        return Mono.fromCallable(() -> buildPrompt(request))
                .flatMap(llmInvoker)
                .timeout(budget)
                .onErrorMap(java.util.concurrent.TimeoutException.class,
                        e -> new IllegalStateException("JEV judge model timed out after " + budget, e))
                .flatMap(this::parseResult);
    }

    /** 构造 prompt：把结构化请求以 JSON 呈现，要求模型只回同构 JSON；不夹带业务判定口径。 */
    private String buildPrompt(SystemOneRequest request) throws JsonProcessingException {
        ObjectNode payload = MAPPER.createObjectNode();
        payload.put("instruction", "你是结构化判定器。只输出一个 JSON 对象，不要解释、不要 markdown。");
        payload.put("response_format", "{\"model\":string,\"answers\":{<question_id>:{\"type\":\"noul\",\"noul\":0..1}或{\"type\":\"score\",\"score\":0..3}}}");
        if (request.state() != null) {
            payload.set("state", MAPPER.valueToTree(request.state()));
        }
        ObjectNode questions = payload.putObject("questions");
        for (Map.Entry<String, Question> entry : request.questions().entrySet()) {
            questions.set(entry.getKey(), MAPPER.valueToTree(entry.getValue()));
        }
        if (request.model() != null && !request.model().isBlank()) {
            payload.put("model", request.model());
        }
        return MAPPER.writeValueAsString(payload);
    }

    /** 解析模型 JSON 输出：接受 noul（[0,1]）与 score（[0,3]）两类答案；未知类型/越界/空输出一律 error signal。 */
    private Mono<SystemOneResult> parseResult(String raw) {
        if (raw == null || raw.isBlank()) {
            return Mono.error(new IllegalArgumentException("empty JEV model response"));
        }
        JsonNode root;
        try {
            root = MAPPER.readTree(stripFences(raw));
        } catch (JsonProcessingException e) {
            return Mono.error(new IllegalArgumentException("invalid JEV model JSON", e));
        }
        if (root == null || !root.isObject() || !root.has("answers") || !root.get("answers").isObject()) {
            return Mono.error(new IllegalArgumentException("JEV model response missing answers object"));
        }
        Map<String, Answer> answers = new LinkedHashMap<>();
        JsonNode answersNode = root.get("answers");
        var fields = answersNode.fields();
        while (fields.hasNext()) {
            var field = fields.next();
            JsonNode answer = field.getValue();
            if (answer == null) {
                return Mono.error(new IllegalArgumentException("null answer for question: " + field.getKey()));
            }
            String type = answer.path("type").asText();
            if ("noul".equals(type)) {
                if (!answer.has("noul") || !answer.get("noul").isNumber()) {
                    return Mono.error(new IllegalArgumentException(
                            "missing noul value for question: " + field.getKey()));
                }
                double noul = answer.get("noul").asDouble();
                if (!Double.isFinite(noul) || noul < 0 || noul > 1) {
                    return Mono.error(new IllegalArgumentException(
                            "noul out of range [0,1] for question: " + field.getKey()));
                }
                answers.put(field.getKey(), new NoulAnswer(noul));
            } else if ("score".equals(type)) {
                if (!answer.has("score") || !answer.get("score").isNumber()) {
                    return Mono.error(new IllegalArgumentException(
                            "missing score value for question: " + field.getKey()));
                }
                double score = answer.get("score").asDouble();
                if (!Double.isFinite(score) || score < 0 || score > 3) {
                    return Mono.error(new IllegalArgumentException(
                            "score out of range [0,3] for question: " + field.getKey()));
                }
                answers.put(field.getKey(), new ScoreAnswer(score, null, null, null));
            } else {
                return Mono.error(new IllegalArgumentException(
                        "unsupported answer type: " + type + " for question: " + field.getKey()));
            }
        }
        if (answers.isEmpty()) {
            return Mono.error(new IllegalArgumentException("JEV model response has no answers"));
        }
        String model = root.path("model").isTextual() ? root.path("model").asText() : null;
        // 框架 JevClient.validateResponse 要求 usage 非 null；本地模型未回传 token 计数时用 0（不伪造成本）。
        return Mono.just(new SystemOneResult(model, Map.copyOf(answers), new Usage(0, 0)));
    }

    /** 容忍模型把 JSON 包在 ```json ... ``` 代码块里（本地小模型常见）。 */
    private static String stripFences(String raw) {
        String text = raw.trim();
        if (text.startsWith("```")) {
            int firstNewline = text.indexOf('\n');
            if (firstNewline >= 0) {
                text = text.substring(firstNewline + 1);
            }
            int fenceEnd = text.lastIndexOf("```");
            if (fenceEnd >= 0) {
                text = text.substring(0, fenceEnd);
            }
        }
        return text.trim();
    }
}
