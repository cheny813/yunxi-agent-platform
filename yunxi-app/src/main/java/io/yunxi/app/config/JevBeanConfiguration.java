package io.yunxi.app.config;

import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ModelRegistry;
import io.agentscope.extensions.judge.jev.JevClient;
import io.agentscope.extensions.judge.jev.JevGuardrail;
import io.agentscope.extensions.judge.jev.SystemOneRequest;
import io.agentscope.extensions.judge.jev.SystemOneResult;
import io.yunxi.config.ConfigCenter;
import io.yunxi.config.ConfigFragment;
import io.yunxi.observability.AuditEvent;
import io.yunxi.observability.AuditSink;
import io.yunxi.runtime.jev.JevCallerAdapter;
import io.yunxi.runtime.jev.JevGovernanceMiddleware;
import io.yunxi.runtime.jev.JevPolicy;
import io.yunxi.runtime.jev.JevTraceEvaluationService;
import java.time.Duration;
import java.util.Map;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import reactor.core.publisher.Mono;

/**
 * JEV 治理装配：把配置中心策略、框架判定内核与判定 caller 接成单一 Middleware。
 *
 * <p>策略来自配置中心 {@code jev_policy} 片段（管理面 / 运维写入，热更新经失效广播后下次调用生效），
 * 读取失败回退保守默认。判定 caller 按 {@code yunxi.jev.judge-mode} 二选一：
 * {@code remote-systemone} 直连 SystemOne 判定服务（商业决策模型，判定内核不经 chat 契约），
 * {@code local-chat} 经 chat 契约用本地占位决策模型模拟（开发 / 无外发场景）。
 * 两种模式对框架 {@link JevGuardrail} 透明可替换（同一 SystemOne 契约）。模型不可用时判定记 ERROR、
 * 请求不阻断。所有判定事件发到统一审计出口，不新建审计通道。
 */
@Configuration
public class JevBeanConfiguration {

    /** JEV 策略读取降级日志入口。 */
    private static final Logger log = LoggerFactory.getLogger(JevBeanConfiguration.class);
    /** 配置中心中 JEV 策略片段的 ID。 */
    private static final String POLICY_FRAGMENT_ID = "jev_policy";
    /** 本地 chat 判定模型最大输出 token 数（限制输出长度）。 */
    private static final int JUDGE_MAX_OUTPUT_TOKENS = 256;
    /** 判定模式常量：直连 SystemOne 判定服务。 */
    private static final String MODE_REMOTE = "remote-systemone";

    /**
     * JEV 专用审计出口：装饰底层 sink，把判定事件额外写 PostgreSQL 决策表。
     *
     * <p>不作为 @Primary 注入主链路——业务侧注入的仍是原 sink（内存 / Redis），
     * 仅 JEV Middleware 与 TraceEval 注入本 bean，避免改变既有审计出口类型契约。
     */
    @Bean
    public io.yunxi.runtime.jev.JevDecisionSink jevDecisionAuditSink(
            ObjectProvider<AuditSink> delegateProvider,
            ObjectProvider<io.yunxi.app.observability.JdbcJevDecisionWriter> writerProvider) {
        AuditSink delegate = delegateProvider.getIfAvailable(
                io.yunxi.observability.InMemoryAuditSink::new);
        io.yunxi.app.observability.JdbcJevDecisionWriter writer = writerProvider.getIfAvailable();
        return new io.yunxi.runtime.jev.JevDecisionSink(
                delegate::emit,
                writer == null ? event -> {} : writer::write);
    }

    /**
     * JEV 决策持久化写入器：复用平台 DataSource，启动幂等建表。
     * 无 DataSource 的装配场景（手工上下文 / 部分 E2E）跳过，避免无数据源时启动失败。
     */
    @Bean
    public io.yunxi.app.observability.JdbcJevDecisionWriter jdbcJevDecisionWriter(
            ObjectProvider<javax.sql.DataSource> dataSourceProvider,
            com.fasterxml.jackson.databind.ObjectMapper mapper) {
        javax.sql.DataSource dataSource = dataSourceProvider.getIfAvailable();
        if (dataSource == null) {
            return null;
        }
        return new io.yunxi.app.observability.JdbcJevDecisionWriter(dataSource, mapper);
    }

    /** 从配置中心读取策略的供应商；每次 get 重读片段以支持热更新，缺失或损坏回退保守默认。 */
    @Bean
    public java.util.function.Supplier<JevPolicy> jevPolicy(ConfigCenter configCenter) {
        return () -> readPolicy(configCenter);
    }

    /** JEV 治理 Middleware：输入/输出双防线，判定委托框架 JevGuardrail。 */
    @Bean
    public JevGovernanceMiddleware jevGovernanceMiddleware(
            java.util.function.Supplier<JevPolicy> jevPolicy,
            Function<SystemOneRequest, Mono<SystemOneResult>> jevCaller,
            io.yunxi.runtime.jev.JevDecisionSink auditSink) {
        // 每次检查按当前策略构造 guardrail：配置中心热更新后下一次调用即生效，无需重启。
        return new JevGovernanceMiddleware(
                jevPolicy,
                text -> guardrail(jevCaller, jevPolicy.get()).screen(text),
                (identity, verdict, phase) -> auditSink.accept(new AuditEvent(
                        "jev_screen",
                        identity == null ? null : identity.userId(),
                        java.time.Instant.now(),
                        Map.of(
                                "phase", phase,
                                "outcome", verdict == null ? "ERROR" : verdict.outcome().name(),
                                "tenant", identity == null ? null : String.valueOf(identity.tenantId()),
                                "trace", identity == null ? null : String.valueOf(identity.traceId())))));
    }

    /**
     * SystemOne 判定客户端（单一真相源）：仅 {@code judge-mode=remote-systemone} 时装配，
     * 判定内核（JEV 护栏）、意图 LLM 分类（impl=jev）与自动选型精排（impl=systemone）三类决策链路
     * 共用同一端点 / 部署 / 密钥配置，不在各自装配点重复构造。密钥缺失即启动失败（fail-closed）。
     */
    @Bean
    @ConditionalOnProperty(name = "yunxi.jev.judge-mode", havingValue = "remote-systemone", matchIfMissing = true)
    public JevClient systemOneJevClient(
            @Value("${yunxi.jev.systemone.base-url:https://llm-zcmgdecox0yio073.cn-beijing.maas.aliyuncs.com/compatible-mode/v1}")
            String systemOneBaseUrl,
            @Value("${yunxi.jev.systemone.model:decision-model}") String systemOneModel,
            @Value("${yunxi.jev.systemone.api-key:${DASHSCOPE_API_KEY:}}") String systemOneApiKey,
            @Value("${yunxi.jev.systemone.timeout-ms:5000}") String timeoutMillis) {
        if (systemOneBaseUrl == null || systemOneBaseUrl.isBlank()) {
            throw new IllegalArgumentException(
                    "yunxi.jev.systemone.base-url must not be blank in judge-mode=remote-systemone");
        }
        if (systemOneApiKey == null || systemOneApiKey.isBlank()) {
            throw new IllegalArgumentException(
                    "yunxi.jev.systemone.api-key / env DASHSCOPE_API_KEY must not be blank"
                            + " in judge-mode=remote-systemone");
        }
        return JevClient.builder()
                .baseUrl(systemOneBaseUrl.trim())
                .apiKey(systemOneApiKey.trim())
                .model(systemOneModel)
                .timeout(java.time.Duration.ofMillis(
                        Long.parseLong(timeoutMillis)))
                .build();
    }

    /**
     * JEV 判定 caller（双模式，按 {@code yunxi.jev.judge-mode} 二选一）。
     *
     * <p>{@code remote-systemone}：委托 {@link #systemOneJevClient} 直连 SystemOne 判定服务——商业决策模型
     * 只暴露 SystemOne 判定契约（choice / noul / score + 校准置信度），不经 chat 契约。
     * {@code local-chat}：chat 契约 + 本地占位决策模型模拟 SystemOne（判定内核同契约透明替换）。</p>
     */
    @Bean
    public Function<SystemOneRequest, Mono<SystemOneResult>> jevSystemOneCaller(
            @Value("${yunxi.jev.judge-mode:remote-systemone}") String judgeMode,
            @Value("${yunxi.jev.judge-model:ollama:tev1:0.8b}") String judgeModelId,
            ObjectProvider<JevClient> clientProvider) {
        if (MODE_REMOTE.equalsIgnoreCase(judgeMode)) {
            JevClient client = clientProvider.getObject();
            return client::systemOne;
        }
        return new JevCallerAdapter(chatInvoker(judgeModelId));
    }

    /** System One caller（chat 模拟路径）：把 judge 模型的流式输出包装成 SystemOneResult。 */
    private Function<String, Mono<String>> chatInvoker(String judgeModelId) {
        return prompt -> {
            Model model;
            try {
                model = ModelRegistry.resolve(judgeModelId);
            } catch (RuntimeException e) {
                return Mono.error(new IllegalStateException("JEV judge model unavailable: " + judgeModelId, e));
            }
            if (model == null) {
                return Mono.error(new IllegalStateException("JEV judge model not configured: " + judgeModelId));
            }
            Msg msg = Msg.builder().role(MsgRole.USER).textContent(prompt).build();
            GenerateOptions options = GenerateOptions.builder()
                    .temperature(0.0)
                    .maxTokens(JUDGE_MAX_OUTPUT_TOKENS)
                    .additionalBodyParam("think", false)
                    .build();
            StringBuilder response = new StringBuilder();
            return model.stream(java.util.List.of(msg), null, options)
                    .doOnNext(resp -> appendText(resp, response))
                    .then(Mono.fromSupplier(response::toString));
        };
    }

    /** 运行后评测服务：三项指标，结果按 trace 审计；默认装配，由配置开关控制是否调用。 */
    @Bean
    public JevTraceEvaluationService jevTraceEvaluationService(
            Function<SystemOneRequest, Mono<SystemOneResult>> jevCaller,
            io.yunxi.runtime.jev.JevDecisionSink auditSink) {
        return new JevTraceEvaluationService(jevCaller, report -> auditSink.accept(new AuditEvent(
                "jev_trace_eval",
                null,
                java.time.Instant.now(),
                Map.of(
                        "trace", report.traceId(),
                        "passed", report.passed(),
                        "requests", report.requests(),
                        "results", report.results().stream()
                                .map(e -> e.id() + ":" + e.result().status()).toList()))));
    }

    /** 按策略构造框架 Guardrail：自定义 hazards 为空时用框架默认集。 */
    private static JevGuardrail guardrail(
            Function<SystemOneRequest, Mono<SystemOneResult>> caller, JevPolicy policy) {
        java.util.List<JevGuardrail.Hazard> hazards = (policy.useDefaultHazards()
                ? JevPolicy.DEFAULT_HAZARDS
                : policy.hazards()).stream()
                .map(JevPolicy.HazardSpec::toFrameworkHazard)
                .toList();
        return new JevGuardrail(
                caller,
                hazards,
                policy.reviewThreshold(),
                policy.actionThreshold(),
                policy.severityBlockThreshold());
    }

    /** 每次调用重读配置中心策略片段；读取/解析失败回退 JevPolicy 保守默认。 */
    private JevPolicy readPolicy(ConfigCenter configCenter) {
        try {
            ConfigFragment fragment = configCenter.getFragment(POLICY_FRAGMENT_ID);
            @SuppressWarnings("unchecked")
            Map<String, Object> content = (Map<String, Object>) fragment.content();
            return JevPolicy.from(content);
        } catch (RuntimeException e) {
            log.debug("JEV 策略片段[{}]不可用，使用保守默认：{}", POLICY_FRAGMENT_ID, e.toString());
            return JevPolicy.from(Map.of());
        }
    }

    /** 从 ChatResponse 中提取所有 TextBlock 文本追加到响应缓冲区（忽略非文本内容）。 */
    private static void appendText(ChatResponse resp, StringBuilder response) {
        if (resp == null || resp.getContent() == null) {
            return;
        }
        for (var block : resp.getContent()) {
            if (block instanceof TextBlock text) {
                response.append(text.getText());
            }
        }
    }
}
