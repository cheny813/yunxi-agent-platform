package io.yunxi.app.billing;

import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.ChatUsage;
import io.agentscope.core.model.ExecutionConfig;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ModelRegistry;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.ModelCatalogEntry;
import io.yunxi.definition.UsageRecord;
import io.yunxi.runtime.tenant.InvocationContext;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Flux;

/**
 * 受治理模型直调入口（仅用于 Agent 洋葱链之外的模型调用）。
 *
 * <p>所有不经框架 Agent 执行的 AI 功能（AI 诊断、食谱辅助、决策辅助、报表等）统一经本入口：
 * 服务端裁定成本归因 → 预算预留 → 框架 {@link Model#stream} → 按「最后非 null usage」口径结算与落账
 * → 产出 OTel chat span（scope {@code io.yunxi.model-call}）。严禁作为 Agent 模型代理重复挂入 Agent 链。</p>
 */
public final class GovernedModelInvoker {

    /** 直调模型 span 的 instrumentation scope 名。 */
    public static final String TRACER_SCOPE = "io.yunxi.model-call";

    private static final Logger log = LoggerFactory.getLogger(GovernedModelInvoker.class);

    private final ConfigCenter configCenter;
    private final PriceService priceService;
    private final UsageLedgerWriter ledgerWriter;
    private final UsageAttributionResolver attributionResolver;
    private final AiBudgetGuard budgetGuard;
    private final OpenTelemetry openTelemetry;
    private final Function<String, Model> modelResolver;
    private final GovernedModelConfig config;

    public GovernedModelInvoker(ConfigCenter configCenter, PriceService priceService,
            UsageLedgerWriter ledgerWriter, UsageAttributionResolver attributionResolver,
            AiBudgetGuard budgetGuard, OpenTelemetry openTelemetry,
            Function<String, Model> modelResolver, GovernedModelConfig config) {
        this.configCenter = Objects.requireNonNull(configCenter, "configCenter");
        this.priceService = Objects.requireNonNull(priceService, "priceService");
        this.ledgerWriter = Objects.requireNonNull(ledgerWriter, "ledgerWriter");
        this.attributionResolver = Objects.requireNonNull(attributionResolver, "attributionResolver");
        this.budgetGuard = Objects.requireNonNull(budgetGuard, "budgetGuard");
        this.openTelemetry = openTelemetry != null ? openTelemetry : OpenTelemetry.noop();
        this.modelResolver = modelResolver != null ? modelResolver : ModelRegistry::resolve;
        this.config = Objects.requireNonNull(config, "config");
    }

    /** 同步执行一次受治理模型调用并落账；模型异常在结算后原样向上抛，预算超限在订阅前抛。 */
    public GovernedModelResult invoke(GovernedModelRequest request) {
        Objects.requireNonNull(request, "request");
        long startMillis = System.currentTimeMillis();
        String modelIdInput = request.modelId().trim();
        ModelCatalogEntry catalogEntry = configCenter.getModelCatalogEntry(modelIdInput).orElse(null);
        String frameworkModelId = catalogEntry != null
                ? io.yunxi.app.config.ModelCatalogRegistryBridge.frameworkModelId(catalogEntry)
                : modelIdInput;

        InvocationContext invocation = InvocationContext.current();
        UsageAttribution attribution = attributionResolver.resolve(
                request.sceneCode(), invocation, request.contextHints());
        GenerateOptions options = mergeOptions(request.options());

        Model model = modelResolver.apply(frameworkModelId);
        if (model == null) {
            throw new IllegalArgumentException("model not found: " + frameworkModelId);
        }

        AiBudgetReservation reservation = budgetGuard.reserve(attribution);
        Tracer tracer = openTelemetry.getTracer(TRACER_SCOPE);
        Context parentContext = Context.current();
        Span span = tracer.spanBuilder("chat " + model.getModelName())
                .setParent(parentContext)
                .setSpanKind(SpanKind.CLIENT)
                .setAttribute("gen_ai.operation.name", "chat")
                .setAttribute("gen_ai.request.model", frameworkModelId)
                .setAttribute("yunxi.ai.scene", attribution.sceneCode())
                .startSpan();

        AtomicReference<ChatUsage> lastUsage = new AtomicReference<>();
        StringBuilder text = new StringBuilder();
        AtomicReference<String> replyId = new AtomicReference<>("");
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Flux<ChatResponse> stream;
        try {
            stream = model.stream(request.messages(), null, options);
        } catch (RuntimeException e) {
            span.setStatus(StatusCode.ERROR, String.valueOf(e.getMessage()));
            span.recordException(e);
            span.end();
            budgetGuard.rollback(reservation);
            throw e;
        }

        Context spanContext = span.storeInContext(parentContext);
        try (Scope scope = spanContext.makeCurrent()) {
            try {
                stream.doOnNext(chunk -> collectChunk(chunk, lastUsage, text, replyId))
                        .doOnError(failure::set)
                        .then()
                        .block();
            } catch (Throwable t) {
                failure.compareAndSet(null, t);
            }
        }

        Throwable error = failure.get();
        ChatUsage usage = lastUsage.get();
        boolean hasUsage = usage != null;
        long inputTokens = hasUsage ? usage.getInputTokens() : 0L;
        long outputTokens = hasUsage ? (long) usage.getOutputTokens() : 0L;
        String occurredAt = UsageLedgerStore.fixedWidth(Instant.now());

        long platformCostMicros = 0L;
        long customerCostMicros = 0L;
        if (hasUsage) {
            platformCostMicros = safeCostMicros(config.platformPriceTenantId(), frameworkModelId,
                    inputTokens, outputTokens, occurredAt);
            customerCostMicros = safeCostMicros(attribution.tenantId(), frameworkModelId,
                    inputTokens, outputTokens, occurredAt);
        }

        try {
            if (hasUsage) {
                budgetGuard.settle(reservation, customerCostMicros, platformCostMicros,
                        inputTokens + outputTokens);
                ledgerWriter.appendSafely(new UsageRecord(
                        attribution.tenantId(),
                        invocation != null && invocation.appId() != null ? invocation.appId() : "",
                        attribution.orgId(),
                        invocation != null ? invocation.regionId() : "",
                        invocation != null && invocation.siteId() != null ? invocation.siteId() : "",
                        resolveUserId(invocation, request.contextHints()),
                        frameworkModelId,
                        preview(request.messages()),
                        inputTokens, outputTokens, occurredAt,
                        resolveTraceId(span, invocation, parentContext), replyId.get(),
                        attribution.actorType(), attribution.sceneCode(), attribution.costBearerType(),
                        attribution.costBearerId(), attribution.chargeMode()));
            } else {
                budgetGuard.rollback(reservation);
            }
        } catch (RuntimeException e) {
            log.warn("[GovernedModel] 结算/落账异常：{}", e.getMessage());
        } finally {
            if (hasUsage) {
                span.setAttribute(AttributeKey.longKey("gen_ai.usage.input_tokens"), inputTokens);
                span.setAttribute(AttributeKey.longKey("gen_ai.usage.output_tokens"), outputTokens);
            }
            if (error != null) {
                String message = error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
                span.setStatus(StatusCode.ERROR, message);
                span.recordException(error);
            } else {
                span.setStatus(StatusCode.OK);
            }
            span.end();
        }

        if (error != null) {
            if (error instanceof Error fatal) {
                throw fatal;
            }
            if (error instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            throw new IllegalStateException(error);
        }
        String traceId = span.getSpanContext().isValid()
                ? span.getSpanContext().getTraceId()
                : (invocation != null && invocation.traceId() != null ? invocation.traceId() : "");
        return new GovernedModelResult(text.toString(), inputTokens, outputTokens, hasUsage,
                frameworkModelId, attribution.chargeMode() == io.yunxi.definition.ChargeMode.CUSTOMER_BILLABLE
                        ? customerCostMicros : platformCostMicros,
                traceId, replyId.get(), System.currentTimeMillis() - startMillis, attribution);
    }

    private static void collectChunk(ChatResponse chunk, AtomicReference<ChatUsage> lastUsage,
            StringBuilder text, AtomicReference<String> replyId) {
        if (chunk == null) {
            return;
        }
        if (chunk.getUsage() != null) {
            lastUsage.set(chunk.getUsage());
        }
        if (chunk.getContent() != null) {
            for (var block : chunk.getContent()) {
                if (block instanceof TextBlock textBlock && textBlock.getText() != null) {
                    text.append(textBlock.getText());
                }
            }
        }
        if (chunk.getId() != null) {
            replyId.set(chunk.getId());
        }
    }

    private GenerateOptions mergeOptions(GenerateOptions caller) {
        ExecutionConfig defaultExec = ExecutionConfig.builder()
                .timeout(Duration.ofSeconds(config.defaultTimeoutSeconds()))
                .maxAttempts(1)
                .build();
        GenerateOptions defaults = GenerateOptions.builder()
                .temperature(0.0)
                .maxTokens(config.defaultMaxTokens())
                .executionConfig(defaultExec)
                .build();
        return GenerateOptions.mergeOptions(caller, defaults);
    }

    private long safeCostMicros(String priceTenantId, String modelId, long in, long out, String occurredAt) {
        try {
            return priceService.resolveCostMicros(priceTenantId, modelId, in, out, occurredAt);
        } catch (RuntimeException e) {
            log.warn("[GovernedModel] 价目换算失败按 0 计：tenant={} model={} {}", priceTenantId, modelId, e.getMessage());
            return 0L;
        }
    }

    private static String resolveTraceId(Span span, InvocationContext invocation, Context parentContext) {
        Span currentInContext = Span.fromContext(parentContext);
        if (currentInContext.getSpanContext().isValid()) {
            return currentInContext.getSpanContext().getTraceId();
        }
        if (span.getSpanContext().isValid()) {
            return span.getSpanContext().getTraceId();
        }
        return invocation != null && invocation.traceId() != null ? invocation.traceId() : "";
    }

    private static String resolveUserId(InvocationContext invocation,
            UsageAttributionResolver.ContextHints hints) {
        if (invocation != null && invocation.userId() != null && !invocation.userId().isBlank()) {
            return invocation.userId();
        }
        return hints != null && hints.userId() != null ? hints.userId() : "";
    }

    private static String preview(List<Msg> messages) {
        for (int i = messages.size() - 1; i >= 0; i--) {
            StringBuilder sb = new StringBuilder();
            for (TextBlock block : messages.get(i).getContentBlocks(TextBlock.class)) {
                if (block.getText() != null) {
                    sb.append(block.getText());
                }
            }
            String trimmed = sb.toString().strip();
            if (!trimmed.isEmpty()) {
                return trimmed.length() <= 200 ? trimmed : trimmed.substring(0, 200);
            }
        }
        return "";
    }
}
