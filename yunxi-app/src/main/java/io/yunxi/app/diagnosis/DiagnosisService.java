package io.yunxi.app.diagnosis;

import io.agentscope.core.formatter.ResponseFormat;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.model.ExecutionConfig;
import io.agentscope.core.model.GenerateOptions;
import io.yunxi.app.billing.AiBudgetExceededException;
import io.yunxi.app.billing.GovernedModelInvoker;
import io.yunxi.app.billing.GovernedModelRequest;
import io.yunxi.app.billing.GovernedModelResult;
import io.yunxi.app.billing.UsageAttributionResolver;
import io.yunxi.app.billing.UsageLedgerStore;
import io.yunxi.definition.ActorType;
import io.yunxi.definition.AiScenes;
import io.yunxi.observability.TraceRecord;
import io.yunxi.observability.TraceSummaryProjector;
import io.yunxi.observability.TraceStore;
import io.yunxi.runtime.Json;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * AI 故障诊断编排服务：先跑确定性规则，再在启用且配置模型时经受治理直调入口调用大模型。
 *
 * <p>大模型调用产物落平台自耗账本（scene=OPS_DIAGNOSIS，PLATFORM_ABSORBED）；模型未配置、超时、
 * 异常、输出 JSON 非法、预算超限或并发繁忙统一降级为 HTTP 200 可承载的 RULE_ONLY 结果，绝不向上抛裸 5xx。</p>
 */
@Service
public class DiagnosisService {

    private static final Logger log = LoggerFactory.getLogger(DiagnosisService.class);

    /** 允许跳转的管理端非参数化白名单路由（参数化 /applications/:appId/credentials 不在列）。 */
    private static final Set<String> ALLOWED_ROUTES = Set.of(
            "/model-catalog", "/model-bindings", "/model-routing", "/quota", "/prices", "/resilience",
            "/tenants", "/applications", "/database", "/workspace-config", "/identity-links", "/account");

    private final TraceStore traceStore;
    private final DiagnosisStore diagnosisStore;
    private final ObjectProvider<GovernedModelInvoker> invokerProvider;
    private final UsageLedgerStore usageLedgerStore;
    private final boolean enabled;
    private final String modelId;
    private final long timeoutSeconds;
    private final int maxOutputTokens;
    private final Semaphore concurrencyLimiter;
    private final DiagnosisEvidenceBuilder evidenceBuilder = new DiagnosisEvidenceBuilder();
    private final RuleDiagnosisEngine ruleEngine = new RuleDiagnosisEngine();

    public DiagnosisService(TraceStore traceStore, DiagnosisStore diagnosisStore,
            ObjectProvider<GovernedModelInvoker> invokerProvider, UsageLedgerStore usageLedgerStore,
            @Value("${yunxi.diagnosis.enabled:true}") boolean enabled,
            @Value("${yunxi.diagnosis.model-id:}") String modelId,
            @Value("${yunxi.diagnosis.timeout-seconds:45}") long timeoutSeconds,
            @Value("${yunxi.diagnosis.max-output-tokens:1600}") int maxOutputTokens,
            @Value("${yunxi.diagnosis.max-concurrency:8}") int maxConcurrency) {
        this.traceStore = Objects.requireNonNull(traceStore);
        this.diagnosisStore = Objects.requireNonNull(diagnosisStore);
        this.invokerProvider = Objects.requireNonNull(invokerProvider);
        this.usageLedgerStore = usageLedgerStore;
        this.enabled = enabled;
        this.modelId = modelId == null ? "" : modelId.trim();
        this.timeoutSeconds = timeoutSeconds <= 0 ? 45L : timeoutSeconds;
        this.maxOutputTokens = maxOutputTokens <= 0 ? 1600 : maxOutputTokens;
        this.concurrencyLimiter = new Semaphore(Math.max(1, maxConcurrency));
    }

    /** 诊断指定租户下的一条轨迹；轨迹不存在或 tenantId 归属不一致返回 null（由控制器映射 404）。 */
    public DiagnosisResult diagnose(String tenantId, String traceId, boolean forceRefresh) {
        TraceRecord record = traceStore.read(traceId);
        if (record == null || !Objects.equals(tenantId, record.tenantId())) {
            return null;
        }
        DiagnosisEvidenceBuilder.Evidence evidence =
                withLedgerUsages(record.tenantId(), traceId, evidenceBuilder.build(record));
        List<RuleDiagnosisEngine.RuleFinding> rules = ruleEngine.evaluate(record.spans());
        DiagnosisResult ruleBase = buildRuleResult(record, rules, "");

        if (!forceRefresh) {
            DiagnosisResult cached = readCached(record.traceId(), tenantId, evidence.traceHash());
            if (cached != null) {
                return cached.withCached(true);
            }
        }

        String disableReason = disabledReason();
        if (disableReason != null) {
            DiagnosisResult result = withFallback(ruleBase, disableReason);
            persistSnapshotIfCacheable(result, evidence.traceHash(), operatorName());
            return result;
        }

        boolean acquired = false;
        try {
            acquired = concurrencyLimiter.tryAcquire(3, TimeUnit.SECONDS);
            if (!acquired) {
                DiagnosisResult result = withFallback(ruleBase, "diagnosis_busy");
                persistSnapshotIfCacheable(result, evidence.traceHash(), operatorName());
                return result;
            }
            GovernedModelInvoker invoker = invokerProvider.getIfAvailable();
            GovernedModelResult modelResult = invoker.invoke(new GovernedModelRequest(
                    modelId, buildMessages(evidence, rules), AiScenes.OPS_DIAGNOSIS,
                    llmOptions(), new UsageAttributionResolver.ContextHints(tenantId, null, operatorName(), ActorType.STAFF)));

            TraceDiagnosisParsed parsed = parseLlmOutput(modelResult.text(), evidence.spanIds(), rules);
            DiagnosisResult result = new DiagnosisResult(record.traceId(), tenantId, "LLM_ASSISTED", false,
                    "", parsed.problemLocation(), parsed.summary(), parsed.rootCause(), parsed.confidence(),
                    parsed.evidenceSpanIds(), ruleBase.ruleFindings(), parsed.solutions(), modelResult.modelId(),
                    modelResult.inputTokens(), modelResult.outputTokens(), modelResult.costMicros(),
                    io.yunxi.observability.IsoTimestamps.fixedWidth(Instant.now()));
            persistSnapshotIfCacheable(result, evidence.traceHash(), operatorName());
            return result;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            DiagnosisResult result = withFallback(ruleBase, "diagnosis_busy");
            persistSnapshotIfCacheable(result, evidence.traceHash(), operatorName());
            return result;
        } catch (RuntimeException e) {
            String reason = e instanceof AiBudgetExceededException
                    ? "ai_budget_exceeded" : "llm_error_or_invalid_output";
            log.info("[Diagnosis] LLM 诊断降级为规则模式 trace={} reason={}", traceId, reason);
            DiagnosisResult result = withFallback(ruleBase, reason);
            persistSnapshotIfCacheable(result, evidence.traceHash(), operatorName());
            return result;
        } finally {
            if (acquired) {
                concurrencyLimiter.release();
            }
        }
    }

    private DiagnosisEvidenceBuilder.Evidence withLedgerUsages(String tenantId, String traceId,
            DiagnosisEvidenceBuilder.Evidence base) {
        if (usageLedgerStore == null) {
            return base;
        }
        try {
            return evidenceBuilder.withLedgerUsages(base, usageLedgerStore.findByTraceId(tenantId, traceId, 30));
        } catch (RuntimeException e) {
            log.warn("[Diagnosis] 旁路账本证据读取失败已跳过 trace={} err={}", traceId, e.getMessage());
            return base;
        }
    }

    private String disabledReason() {
        if (!enabled) {
            return "diagnosis_disabled";
        }
        if (modelId.isBlank()) {
            return "diagnosis_model_not_configured";
        }
        if (invokerProvider.getIfAvailable() == null) {
            return "model_invoker_unavailable";
        }
        return null;
    }

    private DiagnosisResult readCached(String traceId, String tenantId, String traceHash) {
        try {
            DiagnosisStoreRow row = diagnosisStore.find(traceId, tenantId);
            if (row == null || !traceHash.equals(row.traceHash())) {
                return null;
            }
            return Json.objectMapper().readValue(row.resultJson(), DiagnosisResult.class);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** 只缓存确定性结果与 LLM 成功结果：瞬时降级（超时/繁忙/超预算）不落库，且绝不覆盖已有 LLM 成功快照。 */
    private void persistSnapshotIfCacheable(DiagnosisResult result, String traceHash, String operator) {
        try {
            if ("RULE_ONLY".equals(result.mode())) {
                Set<String> cacheableReasons = Set.of("diagnosis_disabled", "diagnosis_model_not_configured",
                        "model_invoker_unavailable");
                if (!cacheableReasons.contains(result.fallbackReason())) {
                    return;
                }
            }
            DiagnosisStoreRow existing = diagnosisStore.find(result.traceId(), result.tenantId());
            if (existing != null && "LLM_ASSISTED".equals(existing.mode()) && "RULE_ONLY".equals(result.mode())) {
                return;
            }
            String json = Json.objectMapper().writeValueAsString(result.withCached(false));
            diagnosisStore.upsert(new DiagnosisStoreRow(result.traceId(), result.tenantId(), result.mode(),
                    json, result.modelId(), result.inputTokens(), result.outputTokens(), result.costMicros(),
                    traceHash, operator, result.createdAt()));
        } catch (RuntimeException e) {
            log.warn("[Diagnosis] 诊断快照落库失败（不阻断返回）trace={}：{}", result.traceId(), e.getMessage());
        }
    }

    private DiagnosisResult buildRuleResult(TraceRecord record, List<RuleDiagnosisEngine.RuleFinding> rules,
            String reason) {
        TraceSummaryProjector.Fields fields = TraceSummaryProjector.summarize(record.spans());
        String location = rules.isEmpty() ? "UNKNOWN" : rules.get(0).location();
        String summary = rules.isEmpty() ? (fields.rootError().isBlank() ? "轨迹存在异常节点" : fields.rootError())
                : rules.get(0).finding();
        String rootCause = fields.rootError().isBlank() ? summary : fields.rootError();
        List<String> evidenceIds = rules.stream().flatMap(r -> r.evidenceSpanIds().stream())
                .distinct().limit(20).toList();
        List<DiagnosisResult.RuleItem> ruleItems = rules.stream()
                .map(r -> new DiagnosisResult.RuleItem(r.code(), r.finding(), r.evidenceSpanIds())).toList();
        List<DiagnosisResult.SolutionItem> solutions = defaultSolutions(rules);
        return new DiagnosisResult(record.traceId(), record.tenantId(), "RULE_ONLY", false, reason,
                location, truncate(summary, 200), truncate(rootCause, 600),
                rules.isEmpty() ? 0.3 : 0.8, evidenceIds, ruleItems, solutions,
                "", 0L, 0L, 0L, io.yunxi.observability.IsoTimestamps.fixedWidth(Instant.now()));
    }

    private static DiagnosisResult withFallback(DiagnosisResult base, String reason) {
        return new DiagnosisResult(base.traceId(), base.tenantId(), "RULE_ONLY", false, reason,
                base.problemLocation(), base.summary(), base.rootCause(), base.confidence(),
                base.evidenceSpanIds(), base.ruleFindings(), base.solutions(), "", 0L, 0L, 0L, base.createdAt());
    }

    private static List<DiagnosisResult.SolutionItem> defaultSolutions(List<RuleDiagnosisEngine.RuleFinding> rules) {
        List<DiagnosisResult.SolutionItem> out = new ArrayList<>();
        Set<String> added = new java.util.HashSet<>();
        for (RuleDiagnosisEngine.RuleFinding rule : rules) {
            String code = rule.code();
            if (!added.add(code)) continue;
            switch (code) {
                case "QUOTA_OR_BUDGET_EXCEEDED" -> out.add(new DiagnosisResult.SolutionItem(
                        "核对租户配额与场景预算", "到配额管理检查每日 token/金额上限与当日已用量，确认是否需扩容或调整预算。",
                        "NAVIGATE", "/quota", "LOW", List.of("打开配额管理", "核对当日用量与限额")));
                case "TENANT_OR_APP_INACTIVE" -> out.add(new DiagnosisResult.SolutionItem(
                        "检查租户或应用状态", "确认目标租户或调用应用是否被停用或归档，恢复正常状态后重试。",
                        "NAVIGATE", "/tenants", "LOW", List.of("查看租户状态", "恢复为 ACTIVE 后重试")));
                case "AUTH_REJECTED" -> out.add(new DiagnosisResult.SolutionItem(
                        "检查凭证与模型密钥", "确认调用方登录凭证有效，并到模型目录检查模型 API Key 是否过期或权限不足。",
                        "NAVIGATE", "/model-catalog", "LOW", List.of("使用模型连通性测试验证密钥", "必要时在凭证管理轮换密钥")));
                case "MODEL_TIMEOUT_OR_UNREACHABLE" -> out.add(new DiagnosisResult.SolutionItem(
                        "检查模型端点连通性", "在模型目录执行连通性测试，核实 baseUrl、网络出口与超时时间配置。",
                        "NAVIGATE", "/model-catalog", "LOW", List.of("运行模型测试", "确认端点可达")));
                case "CIRCUIT_OR_FAILOVER" -> out.add(new DiagnosisResult.SolutionItem(
                        "检查韧性熔断与兜底模型", "到韧性阈值与模型路由页检查熔断状态与兜底模型可用性。",
                        "NAVIGATE", "/resilience", "LOW", List.of("查看熔断阈值", "确认下游模型恢复或切换兜底模型")));
                case "MCP_TOOL_FAILURE" -> out.add(new DiagnosisResult.SolutionItem(
                        "检查 MCP 工具与配置", "到工作区配置确认工具是否已挂载、对应 MCP 服务是否在线。",
                        "NAVIGATE", "/workspace-config", "LOW", List.of("检查工具列表", "确认 MCP 服务在线")));
                case "DB_POOL_OR_DB_ERROR" -> out.add(new DiagnosisResult.SolutionItem(
                        "检查数据库连接池", "到数据库连接池页面查看活跃连接、等待线程与池容量配置。",
                        "NAVIGATE", "/database", "LOW", List.of("查看池占用率", "排查慢查询或扩容连接池")));
                default -> { }
            }
        }
        return out;
    }

    private List<Msg> buildMessages(DiagnosisEvidenceBuilder.Evidence evidence,
            List<RuleDiagnosisEngine.RuleFinding> rules) {
        String system = "你是企业 Agent 平台运维诊断专家。只依据给定脱敏证据判断故障位置与根因，区分已确认事实与推测，"
                + "严禁编造不存在的 spanId、路由或配置项；解决方案只给人工操作与页面跳转建议，绝不自动执行写操作。"
                + "problemLocation 取值限定 BROWSER/AUTH/QUOTA/PLATFORM/MODEL/MCP_TOOL/DATABASE/NETWORK/UNKNOWN。"
                + "actionType 只能是 NAVIGATE/MANUAL/CHECK，NAVIGATE 的 targetRoute 只能取："
                + String.join(",", ALLOWED_ROUTES) + "。"
                + "输出 JSON 对象，字段：problemLocation, summary, rootCause, confidence(0-1), evidenceSpanIds(数组), "
                + "solutions(数组，每项含 title, detail, actionType, targetRoute, riskLevel, steps 字符串数组)。使用中文。";
        Map<String, Object> userBody = new LinkedHashMap<>();
        userBody.put("evidence", evidence.payload());
        userBody.put("ruleFindings", rules.stream()
                .map(r -> Map.of("code", r.code(), "finding", r.finding(), "spanIds", r.evidenceSpanIds())).toList());
        String user;
        try {
            user = Json.objectMapper().writeValueAsString(userBody);
        } catch (RuntimeException e) {
            user = "{\"error\":\"evidence serialization failed\"}";
        }
        return List.of(
                Msg.builder().role(MsgRole.SYSTEM).textContent(system).build(),
                Msg.builder().role(MsgRole.USER).textContent(user).build());
    }

    private GenerateOptions llmOptions() {
        return GenerateOptions.builder()
                .temperature(0.0)
                .maxTokens(maxOutputTokens)
                .responseFormat(ResponseFormat.jsonObject())
                .executionConfig(ExecutionConfig.builder()
                        .timeout(Duration.ofSeconds(timeoutSeconds)).maxAttempts(1).build())
                .build();
    }

    private TraceDiagnosisParsed parseLlmOutput(String rawText, Set<String> validSpanIds,
            List<RuleDiagnosisEngine.RuleFinding> rules) {
        if (rawText == null || rawText.isBlank()) {
            throw new IllegalArgumentException("empty model output");
        }
        String text = rawText.trim();
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start < 0 || end <= start) {
            throw new IllegalArgumentException("no json object in model output");
        }
        Map<?, ?> map;
        try {
            map = Json.objectMapper().readValue(text.substring(start, end + 1), Map.class);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("invalid json from model");
        }
        String summary = str(map.get("summary"));
        String rootCause = str(map.get("rootCause"));
        if (summary.isBlank() && rootCause.isBlank()) {
            throw new IllegalArgumentException("model output missing summary/rootCause");
        }

        List<String> evidenceIds = new ArrayList<>();
        int requestedCount = 0;
        if (map.get("evidenceSpanIds") instanceof List<?> rawIds) {
            requestedCount = rawIds.size();
            for (Object item : rawIds) {
                String id = str(item);
                if (validSpanIds.contains(id) && !evidenceIds.contains(id) && evidenceIds.size() < 20) {
                    evidenceIds.add(id);
                }
            }
        }
        double confidence = map.get("confidence") instanceof Number n ? n.doubleValue() : 0.7;
        confidence = Math.max(0.0, Math.min(1.0, confidence));
        if (requestedCount > evidenceIds.size()) {
            confidence = Math.min(confidence, 0.5);
        }

        List<DiagnosisResult.SolutionItem> solutions = new ArrayList<>();
        if (map.get("solutions") instanceof List<?> rawSolutions) {
            for (Object item : rawSolutions) {
                if (solutions.size() >= 5) break;
                if (!(item instanceof Map<?, ?> m)) continue;
                String title = truncate(str(m.get("title")), 100);
                String detail = truncate(str(m.get("detail")), 500);
                if (title.isBlank() && detail.isBlank()) continue;
                String actionType = str(m.get("actionType"));
                if (!Set.of("NAVIGATE", "MANUAL", "CHECK").contains(actionType)) {
                    actionType = "MANUAL";
                }
                String route = str(m.get("targetRoute"));
                if (!ALLOWED_ROUTES.contains(route)) {
                    route = "";
                    if ("NAVIGATE".equals(actionType)) {
                        actionType = "MANUAL";
                    }
                }
                String risk = str(m.get("riskLevel"));
                if (!Set.of("LOW", "MEDIUM", "HIGH").contains(risk)) {
                    risk = "LOW";
                }
                List<String> steps = new ArrayList<>();
                if (m.get("steps") instanceof List<?> rawSteps) {
                    for (Object s : rawSteps) {
                        if (steps.size() >= 6) break;
                        String step = truncate(str(s), 300);
                        if (!step.isBlank()) steps.add(step);
                    }
                }
                solutions.add(new DiagnosisResult.SolutionItem(title, detail, actionType, route, risk, steps));
            }
        }
        String location = str(map.get("problemLocation"));
        if (!Set.of("BROWSER", "AUTH", "QUOTA", "PLATFORM", "MODEL", "MCP_TOOL", "DATABASE", "NETWORK", "UNKNOWN")
                .contains(location)) {
            location = rules.isEmpty() ? "UNKNOWN" : rules.get(0).location();
        }
        return new TraceDiagnosisParsed(location, truncate(summary, 1000), truncate(rootCause, 1000),
                confidence, evidenceIds, solutions);
    }

    private String operatorName() {
        var invocation = io.yunxi.runtime.tenant.InvocationContext.current();
        return invocation != null && invocation.userId() != null && !invocation.userId().isBlank()
                ? invocation.userId() : "admin";
    }

    private static String str(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    private static String truncate(String text, int max) {
        return text == null ? "" : (text.length() > max ? text.substring(0, max) : text);
    }

    private record TraceDiagnosisParsed(String problemLocation, String summary, String rootCause,
            double confidence, List<String> evidenceSpanIds, List<DiagnosisResult.SolutionItem> solutions) {
    }
}
