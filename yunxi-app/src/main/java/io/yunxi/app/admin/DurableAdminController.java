package io.yunxi.app.admin;

import com.fasterxml.jackson.databind.JsonNode;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolResultState;
import io.agentscope.durable.DurableException;
import io.agentscope.durable.DurableJson;
import io.agentscope.durable.DurableRuntime;
import io.agentscope.durable.DurableTypes.ControlCommand;
import io.agentscope.durable.DurableTypes.ControlKind;
import io.agentscope.durable.DurableTypes.Interaction;
import io.agentscope.durable.DurableTypes.SessionKey;
import io.agentscope.durable.DurableTypes.SessionPage;
import io.agentscope.durable.DurableTypes.SessionView;
import io.agentscope.durable.DurableTypes.ThreadKey;
import io.agentscope.durable.agentscope.NativeToolReconciliation;
import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.AgentPermissionRule;
import io.yunxi.definition.AgentPermissionRuleset;
import io.yunxi.definition.PermissionRuleBehavior;
import io.yunxi.observability.AdminAuditEvent;
import io.yunxi.observability.AdminAuditSink;
import io.yunxi.observability.MetricRegistry;
import io.yunxi.runtime.AgentLookup;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 控制平面：Durable 执行内核的只读查询与 UNKNOWN 证据对账。
 *
 * <p>复用平台认证与 RBAC（{@code /v1/admin/**} 仅 ROLE_PLATFORM_ADMIN）与租户隔离：namespace 即租户，
 * tenantId 必填，所有会话/线程/轮次读取都落在 {@code (tenantId, sessionId)} 键空间内，
 * 不存在跨租户无过滤入口。证据对账是 {@code NativeToolReconciliation.submit} 的唯一宿主入口，
 * 只向 WAITING（等待证据）的 Turn 提交，非法证据由框架契约拒绝并映射为 400/409。
 * 对账是管理面操作：每次提交（含拒绝）落 admin 审计（tenantId / sessionId / threadId / turnId /
 * requestId 关联键）与平台计数器，供既有 /v1/admin/audit、/v1/admin/metrics 查询面关联。</p>
 */
@RestController
@RequestMapping("/v1/admin/durable")
public class DurableAdminController {

    /** 待审扫描的线程 / Turn 分页内部界限：每批读取行数，游标循环直到取尽。 */
    private static final int PAGE_LIMIT = 100;

    private final ObjectProvider<DurableRuntime> runtimeProvider;
    private final ObjectProvider<MetricRegistry> metricsProvider;
    private final ObjectProvider<AdminAuditSink> auditSinkProvider;
    private final ConfigCenter configCenter;
    private final AgentLookup agentLookup;
    private final io.yunxi.app.AgentCapabilityChangeNotifier capabilityNotifier;

    /**
     * 规则集读-改-写的 per-agentId 串行化锁条（懒创建）。键空间 = 已沉淀规则的 Agent 集合，
     * 与 Agent 数量同阶、有界；进程内并发裁决同一 Agent 时串行执行读-改-写段，防止整份覆盖写丢。
     */
    private final java.util.concurrent.ConcurrentHashMap<String, Object> ruleSetLocks =
            new java.util.concurrent.ConcurrentHashMap<>();

    public DurableAdminController(ObjectProvider<DurableRuntime> runtimeProvider,
            ObjectProvider<MetricRegistry> metricsProvider,
            ObjectProvider<AdminAuditSink> auditSinkProvider,
            ConfigCenter configCenter,
            AgentLookup agentLookup,
            io.yunxi.app.AgentCapabilityChangeNotifier capabilityNotifier) {
        this.runtimeProvider = runtimeProvider;
        this.metricsProvider = metricsProvider;
        this.auditSinkProvider = auditSinkProvider;
        this.configCenter = configCenter;
        this.agentLookup = agentLookup;
        this.capabilityNotifier = capabilityNotifier;
    }

    /** 按租户（namespace）分页列出 Durable 会话。 */
    @GetMapping
    public ResponseEntity<?> sessions(
            @RequestParam(name = "tenantId") String tenantId,
            @RequestParam(name = "cursor", required = false) String cursor,
            @RequestParam(name = "limit", defaultValue = "50") int limit) {
        DurableRuntime runtime = requireRuntime();
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("tenantId 必填");
        }
        return ResponseEntity.ok(runtime.backend().listSessions(tenantId, cursor, limit));
    }

    /**
     * 待审工作台：列出指定租户（或指定会话）下 WAITING 且存在 pending 交互的 Turn，
     * 每行携带 waitingSince（框架 turn.waiting 事件的 occurredAt，即本轮等待起点）。
     * 待审状态唯一真相源是 SessionBackend，本端点只做实时投影，不持有任何状态副本。
     * 交互过滤掉 automatic（Worker 托管）与已应答项；框架未提供跨会话 WAITING 索引，
     * 租户级查询按 会话→线程→Turn 逐级枚举（游标有界），可用 sessionId 收窄到单会话。
     */
    @GetMapping("/pending-interactions")
    public ResponseEntity<?> pendingInteractions(
            @RequestParam(name = "tenantId") String tenantId,
            @RequestParam(name = "sessionId", required = false) String sessionId,
            @RequestParam(name = "cursor", required = false) String cursor,
            @RequestParam(name = "limit", defaultValue = "50") int limit) {
        DurableRuntime runtime = requireRuntime();
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("tenantId 必填");
        }
        List<WaitingInteractions.Candidate> candidates = new ArrayList<>();
        String nextCursor = null;
        if (sessionId != null && !sessionId.isBlank()) {
            candidates = WaitingInteractions.collect(runtime.backend(),
                    sessionKey(tenantId, sessionId));
        } else {
            SessionPage page = runtime.backend().listSessions(tenantId, cursor, limit);
            nextCursor = page.cursor();
            for (SessionView view : page.items()) {
                candidates.addAll(WaitingInteractions.collect(runtime.backend(), view.key()));
            }
        }
        List<Map<String, Object>> items = new ArrayList<>();
        for (WaitingInteractions.Candidate candidate : candidates) {
            items.add(candidateView(candidate));
        }
        return ResponseEntity.ok(new PendingInteractionsView(items, nextCursor));
    }

    /**
     * 提交人工裁决：经框架 {@code SessionBackend.control}（kind=RESPOND）持久回写，
     * requestId 幂等、已应答拒绝、automatic 拒绝均由框架契约保证，裁决值原样透传。
     * 每次（含拒绝）落 admin 审计与计数器。
     *
     * <p>请求体可选 {@code saveRule=true} 把本次裁决沉淀为该 Agent 的长期权限规则
     * （批准→ALLOW、拒绝→DENY）：agentId 从框架 thread binding 解析、工具名取自交互自身的
     * 工具调用证据（不接受请求指定），且必须为该 Agent 工具箱内已注册工具；全部前置校验通过
     * 才提交裁决，裁决被框架接受后才写规则（整体原子替换 upsert）、落
     * {@code permission.rule.change} 审计并触发热重建。</p>
     */
    @PostMapping("/{sessionId}/threads/{threadId}/turns/{turnId}/interactions/{interactionId}/respond")
    public ResponseEntity<?> respond(
            @PathVariable String sessionId,
            @PathVariable String threadId,
            @PathVariable String turnId,
            @PathVariable String interactionId,
            @RequestParam(name = "tenantId") String tenantId,
            @RequestBody RespondRequest request) {
        DurableRuntime runtime = requireRuntime();
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("tenantId 必填");
        }
        if (request.requestId() == null || request.requestId().isBlank()) {
            throw new IllegalArgumentException("requestId 必填（幂等键，同一裁决重试沿用原值）");
        }
        if (request.approved() == null) {
            throw new IllegalArgumentException("approved 必填（confirmation 裁决为 boolean）");
        }
        ThreadKey thread = threadKey(tenantId, sessionId, threadId);
        boolean persistRule = Boolean.TRUE.equals(request.saveRule());
        String agentId = null;
        String toolName = null;
        if (persistRule) {
            // 前置校验先于裁决提交：校验失败不产生半截裁决；agentId 由框架 thread binding 承载。
            agentId = resolveAgentId(thread);
            toolName = resolveConfirmationToolName(thread, turnId, interactionId);
            requireRegisteredTool(agentId, toolName);
        }
        ControlCommand command = new ControlCommand(turnId, request.requestId(), ControlKind.RESPOND,
                interactionId, DurableJson.value(request.approved()), 0);
        try {
            runtime.backend().control(thread, command);
        } catch (RuntimeException rejected) {
            count("durable.interaction.respond.rejected");
            emitRespondAudit(tenantId, sessionId, threadId, turnId, interactionId,
                    request.requestId(), "FAILURE");
            throw rejected;
        }
        count("durable.interaction.respond.accepted");
        emitRespondAudit(tenantId, sessionId, threadId, turnId, interactionId,
                request.requestId(), "SUCCESS");
        if (persistRule) {
            saveRule(tenantId, agentId, toolName, request.approved(), request.requestId());
        }
        return ResponseEntity.ok(Map.of("submitted", true));
    }

    /** 从框架 thread binding 解析 agentId（definitionVersion 即平台 canonical agentId）。 */
    private String resolveAgentId(ThreadKey thread) {
        return requireRuntime().backend().thread(thread).definition().definitionVersion();
    }

    /**
     * 从交互自身的工具调用证据解析工具名：交互必须存在且 kind=confirmation，
     * 工具名取其 call 载荷（ToolUseBlock 形状）的 {@code name} 字段——它只可能是执行时真实
     * 注册过的工具。缺失即拒绝，不猜测。
     */
    private String resolveConfirmationToolName(ThreadKey thread, String turnId, String interactionId) {
        Interaction target = requireRuntime().backend().interactions(thread, turnId).stream()
                .filter(item -> interactionId.equals(item.id()))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException(
                        "交互不存在，无法沉淀规则（interactionId=" + interactionId + "）"));
        if (!"confirmation".equals(target.kind())) {
            throw new IllegalArgumentException("仅 confirmation 交互可沉淀长期规则");
        }
        String toolName = target.call() == null ? "" : target.call().path("name").asText("");
        if (toolName.isBlank()) {
            throw new IllegalArgumentException("交互缺少工具调用证据，无法沉淀规则");
        }
        return toolName;
    }

    /** 工具名必须为该 Agent 工具箱内已注册工具（装配期工具清单单一真相源），未知工具拒绝写入。 */
    private void requireRegisteredTool(String agentId, String toolName) {
        io.agentscope.harness.agent.HarnessAgent provisioned = agentLookup.get(agentId);
        if (provisioned == null) {
            throw new IllegalArgumentException(
                    "Agent 未在本实例装配，无法校验工具归属（agentId=" + agentId + "）");
        }
        if (!provisioned.getToolkit().getToolNames().contains(toolName)) {
            throw new IllegalArgumentException(
                    "未知工具，不在 Agent 工具箱内（agentId=" + agentId + "，toolName=" + toolName + "）");
        }
    }

    /**
     * 规则沉淀：行为由裁决方向推导，整体原子替换 upsert；落 {@code permission.rule.change} 审计
     * 并触发热重建使规则在构建期合并生效。
     *
     * <p>合并语义两条：① 同工具旧规则（无论异向同向）整条移除后写入新规则——最新裁决胜出，
     * 避免"先拒后批"时框架判定顺序 deny 最优先使批准沉淀静默无效、且模板 ASK 已被账本 ALLOW
     * 抑制而失去人工闸门；② 读-改-写段按 agentId 进程内串行化，消除并发裁决互相整份覆盖
     * 导致的写丢；跨实例并发由 ConfigCenter 失效广播与镜像重载按最新胜出最终一致（与既有
     * 配置类 kind 同语义）。</p>
     */
    private void saveRule(String tenantId, String agentId, String toolName,
            boolean approved, String requestId) {
        PermissionRuleBehavior behavior =
                approved ? PermissionRuleBehavior.ALLOW : PermissionRuleBehavior.DENY;
        AgentPermissionRule rule = new AgentPermissionRule(tenantId, agentId, toolName, behavior,
                null, Instant.now().toString(), "admin");
        List<AgentPermissionRule> rules;
        synchronized (ruleSetLocks.computeIfAbsent(agentId, key -> new Object())) {
            AgentPermissionRuleset existing = configCenter.getPermissionRuleset(agentId).orElse(null);
            rules = new ArrayList<>();
            if (existing != null) {
                for (AgentPermissionRule entry : existing.rules()) {
                    if (!entry.toolName().equals(rule.toolName())) {
                        rules.add(entry);
                    }
                }
            }
            rules.add(rule);
            configCenter.registerPermissionRuleset(
                    new AgentPermissionRuleset(agentId, rules, Instant.now().toString()));
        }
        emitRuleChangeAudit(tenantId, agentId, toolName, behavior.name(), requestId, "SUCCESS");
        capabilityNotifier.notifyChanged(agentId);
    }

    /** 规则变更的 admin 审计：tenantId / agentId / toolName / behavior / 关联 requestId 进 payload。 */
    private void emitRuleChangeAudit(String tenantId, String agentId, String toolName,
            String behavior, String requestId, String outcome) {
        AdminAuditSink sink = auditSinkProvider.getIfAvailable();
        if (sink != null) {
            sink.emit(new AdminAuditEvent(Instant.now(), "admin", tenantId,
                    "permission.rule.change", agentId + "/" + toolName, outcome,
                    Map.of("agentId", agentId, "toolName", toolName,
                            "behavior", behavior, "requestId", requestId)));
        }
    }

    /** 待审候选投影：定位键、等待起点与交互清单。 */
    private static Map<String, Object> candidateView(WaitingInteractions.Candidate candidate) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("sessionId", candidate.thread().session().sessionId());
        row.put("threadId", candidate.thread().threadId());
        row.put("turnId", candidate.turnId());
        row.put("waitingKey", candidate.waitingKey());
        row.put("waitingSince", candidate.waitingSince());
        row.put("interactions", candidate.pending().stream()
                .map(DurableAdminController::interactionView).toList());
        return row;
    }

    /** 待审交互投影：裁决提交所需的定位与语义字段。 */
    private static Map<String, Object> interactionView(Interaction interaction) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("interactionId", interaction.id());
        view.put("kind", interaction.kind());
        view.put("status", interaction.status());
        view.put("key", interaction.key());
        view.put("call", interaction.call());
        return view;
    }

    /** 裁决事件的 admin 审计：关联键进 payload，与对账审计同构。 */
    private void emitRespondAudit(String tenantId, String sessionId, String threadId,
            String turnId, String interactionId, String requestId, String outcome) {
        AdminAuditSink sink = auditSinkProvider.getIfAvailable();
        if (sink != null) {
            sink.emit(new AdminAuditEvent(Instant.now(), "admin", tenantId,
                    "durable.interaction.respond", sessionId + "/" + threadId + "/" + turnId,
                    outcome,
                    Map.of("sessionId", sessionId, "threadId", threadId,
                            "turnId", turnId, "interactionId", interactionId,
                            "requestId", requestId)));
        }
    }

    /** 列出会话下的线程（键含 tenantId，跨租户键不存在）。 */
    @GetMapping("/{sessionId}/threads")
    public ResponseEntity<?> threads(
            @PathVariable String sessionId,
            @RequestParam(name = "tenantId") String tenantId,
            @RequestParam(name = "cursor", required = false) String cursor,
            @RequestParam(name = "limit", defaultValue = "50") int limit) {
        DurableRuntime runtime = requireRuntime();
        return ResponseEntity.ok(runtime.backend().threads(sessionKey(tenantId, sessionId), cursor, limit));
    }

    /** 列出线程下的 Turn。 */
    @GetMapping("/{sessionId}/threads/{threadId}/turns")
    public ResponseEntity<?> turns(
            @PathVariable String sessionId,
            @PathVariable String threadId,
            @RequestParam(name = "tenantId") String tenantId,
            @RequestParam(name = "cursor", required = false) String cursor,
            @RequestParam(name = "limit", defaultValue = "50") int limit) {
        DurableRuntime runtime = requireRuntime();
        return ResponseEntity.ok(runtime.backend().turns(threadKey(tenantId, sessionId, threadId), cursor, limit));
    }

    /** 读取单个 Turn 的当前状态（含 WAITING 等待条件与恢复视图）。 */
    @GetMapping("/{sessionId}/threads/{threadId}/turns/{turnId}")
    public ResponseEntity<?> turn(
            @PathVariable String sessionId,
            @PathVariable String threadId,
            @PathVariable String turnId,
            @RequestParam(name = "tenantId") String tenantId) {
        DurableRuntime runtime = requireRuntime();
        return ResponseEntity.ok(runtime.backend().turn(threadKey(tenantId, sessionId, threadId), turnId));
    }

    /** 按游标分页读取会话事件流。 */
    @GetMapping("/{sessionId}/events")
    public ResponseEntity<?> events(
            @PathVariable String sessionId,
            @RequestParam(name = "tenantId") String tenantId,
            @RequestParam(name = "cursor", required = false) String cursor,
            @RequestParam(name = "limit", defaultValue = "100") int limit) {
        DurableRuntime runtime = requireRuntime();
        return ResponseEntity.ok(runtime.backend().events(sessionKey(tenantId, sessionId), cursor, limit));
    }

    /**
     * 提交 UNKNOWN 工具执行的宿主证据对账。仅命中等待原生对账的 Turn；
     * 证据不匹配或 Turn 非等待态由框架拒绝（400/409），不静默成功。
     */
    @PostMapping("/{sessionId}/threads/{threadId}/turns/{turnId}/reconciliation")
    public ResponseEntity<?> reconcile(
            @PathVariable String sessionId,
            @PathVariable String threadId,
            @PathVariable String turnId,
            @RequestParam(name = "tenantId") String tenantId,
            @RequestBody ReconciliationRequest request) {
        DurableRuntime runtime = requireRuntime();
        ThreadKey thread = threadKey(tenantId, sessionId, threadId);
        try {
            List<ToolResultBlock> outcomes = request.outcomes().stream()
                    .map(outcome -> ToolResultBlock.text(outcome.text())
                            .withIdAndName(outcome.callId(), outcome.toolName())
                            .withState(ToolResultState.valueOf(outcome.state())))
                    .toList();
            new NativeToolReconciliation(request.requestId(), request.evidenceRef(), outcomes)
                    .submit(runtime.backend(), thread, turnId);
        } catch (RuntimeException rejected) {
            count("durable.reconciliation.rejected");
            emitAudit(tenantId, sessionId, threadId, turnId, request.requestId(), "FAILURE");
            throw rejected;
        }
        count("durable.reconciliation.accepted");
        emitAudit(tenantId, sessionId, threadId, turnId, request.requestId(), "SUCCESS");
        return ResponseEntity.accepted().build();
    }

    /** 对账提交的平台计数（对账接受 / 拒绝）。 */
    private void count(String name) {
        MetricRegistry metrics = metricsProvider.getIfAvailable();
        if (metrics != null) {
            metrics.incrementCounter(name);
        }
    }

    /** 对账事件的 admin 审计：关联键进 payload，供 /v1/admin/audit 按租户与对象关联查询。 */
    private void emitAudit(String tenantId, String sessionId, String threadId, String turnId,
            String requestId, String outcome) {
        AdminAuditSink sink = auditSinkProvider.getIfAvailable();
        if (sink != null) {
            sink.emit(new AdminAuditEvent(Instant.now(), "admin", tenantId,
                    "durable.reconciliation", sessionId + "/" + threadId + "/" + turnId, outcome,
                    Map.of("sessionId", sessionId, "threadId", threadId,
                            "turnId", turnId, "requestId", requestId)));
        }
    }

    /** Durable 未启用时端点不可用（404），不暴露半功能查询面。 */
    private DurableRuntime requireRuntime() {
        DurableRuntime runtime = runtimeProvider.getIfAvailable();
        if (runtime == null) {
            throw new DurableNotEnabledException();
        }
        return runtime;
    }

    private static SessionKey sessionKey(String tenantId, String sessionId) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("tenantId 必填");
        }
        return new SessionKey(tenantId, sessionId);
    }

    private static ThreadKey threadKey(String tenantId, String sessionId, String threadId) {
        return new ThreadKey(sessionKey(tenantId, sessionId), threadId);
    }

    /** 对账请求体：宿主已独立核验的工具终态证据。 */
    public record ReconciliationRequest(String requestId, String evidenceRef, List<Outcome> outcomes) {

        public record Outcome(String callId, String toolName, String state, String text) {}
    }

    /** 裁决请求体：requestId 为幂等键；confirmation 交互要求 boolean 裁决；saveRule 可选，沉淀长期规则。 */
    public record RespondRequest(String requestId, Boolean approved, Boolean saveRule) {}

    /** 待审工作台投影：nextCursor 为会话分页游标（未提供 sessionId 时返回）。 */
    public record PendingInteractionsView(List<Map<String, Object>> items, String nextCursor) {}

    /** Durable 关闭时 404（端点面不存在）。 */
    static final class DurableNotEnabledException extends RuntimeException {
    }

    @ExceptionHandler(DurableNotEnabledException.class)
    ResponseEntity<?> durableNotEnabled() {
        return ResponseEntity.notFound().build();
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<?> invalidRequest(IllegalArgumentException error) {
        return ResponseEntity.badRequest().body(java.util.Map.of("error", String.valueOf(error.getMessage())));
    }

    /** 框架 Durable 异常到 HTTP 语义映射：NOT_FOUND→404、INVALID→400、CONFLICT→409、INCOMPATIBLE→400。 */
    @ExceptionHandler(DurableException.class)
    ResponseEntity<?> durableError(DurableException error) {
        return switch (error.code()) {
            case NOT_FOUND -> ResponseEntity.notFound().build();
            case INVALID, INCOMPATIBLE -> ResponseEntity.badRequest()
                    .body(java.util.Map.of("error", String.valueOf(error.getMessage())));
            case CONFLICT -> org.springframework.http.ResponseEntity.status(409)
                    .body(java.util.Map.of("error", String.valueOf(error.getMessage())));
            default -> org.springframework.http.ResponseEntity.status(500)
                    .body(java.util.Map.of("error", String.valueOf(error.getMessage())));
        };
    }
}
