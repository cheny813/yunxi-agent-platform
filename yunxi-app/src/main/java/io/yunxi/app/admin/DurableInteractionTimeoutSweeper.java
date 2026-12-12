package io.yunxi.app.admin;

import io.agentscope.durable.DurableException;
import io.agentscope.durable.DurableJson;
import io.agentscope.durable.DurableRuntime;
import io.agentscope.durable.DurableTypes.ControlCommand;
import io.agentscope.durable.DurableTypes.ControlKind;
import io.agentscope.durable.DurableTypes.Interaction;
import io.yunxi.config.ConfigCenter;
import io.yunxi.observability.AdminAuditEvent;
import io.yunxi.observability.AdminAuditSink;
import io.yunxi.observability.MetricRegistry;
import java.time.Instant;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * HITL 待审交互超时兜底：周期扫描 WAITING 且存在 pending 人工交互的 Turn，等待起点超过
 * SLA 即经框架 {@code SessionBackend.control}（RESPOND，approved=false）自动拒绝。
 *
 * <p>等待起点唯一来源是框架事件日志最新 {@code turn.waiting} 事件的 occurredAt（见
 * {@link WaitingInteractions#waitingSince}）；待审状态唯一真相源是框架 SessionBackend，
 * 本组件不持久化任何状态。requestId 对同一 (turnId, interactionId) 稳定派生，多实例并发
 * 或重复扫描由框架幂等契约收敛（已应答交互被拒绝，无副作用）；拒绝如实记 FAILURE 审计，
 * 不换 requestId 重试。每次动作用 AdminAuditSink 记 {@code durable.interaction.timeout}
 * 事件与计数器。{@code yunxi.durable.interaction.timeout-seconds<=0}（默认 0）为关闭，
 * 行为与未装配本组件一致。</p>
 */
@Component
@ConditionalOnProperty(prefix = "yunxi.durable", name = "enabled", havingValue = "true")
public class DurableInteractionTimeoutSweeper {

    /** 超时兜底日志入口。 */
    private static final Logger log = LoggerFactory.getLogger(DurableInteractionTimeoutSweeper.class);

    /** Durable 执行内核（backend 提供者）：未启用时扫描零行为。 */
    private final ObjectProvider<DurableRuntime> runtimeProvider;

    /** 租户注册表：扫描按租户（namespace）枚举会话。 */
    private final ConfigCenter configCenter;

    /** 审计出口：超时动作（含框架拒绝）每次落管理审计。 */
    private final ObjectProvider<AdminAuditSink> auditSinkProvider;

    /** 平台计数器：超时动作接受 / 拒绝计数。 */
    private final ObjectProvider<MetricRegistry> metricsProvider;

    /** 待审 SLA（秒）；<=0 关闭兜底。 */
    private final long timeoutSeconds;

    /** 注入 Durable 运行时提供者、租户注册表、审计 / 指标出口与 SLA 配置。 */
    public DurableInteractionTimeoutSweeper(
            ObjectProvider<DurableRuntime> runtimeProvider,
            ConfigCenter configCenter,
            ObjectProvider<AdminAuditSink> auditSinkProvider,
            ObjectProvider<MetricRegistry> metricsProvider,
            @Value("${yunxi.durable.interaction.timeout-seconds:0}") long timeoutSeconds) {
        this.runtimeProvider = runtimeProvider;
        this.configCenter = configCenter;
        this.auditSinkProvider = auditSinkProvider;
        this.metricsProvider = metricsProvider;
        this.timeoutSeconds = timeoutSeconds;
    }

    /** 启动 15 秒后首扫，此后每 30 秒一次；关闭态或 Durable 未启用时零行为。 */
    @Scheduled(initialDelay = 15_000L, fixedDelay = 30_000L)
    public void sweepForExpiredInteractions() {
        if (timeoutSeconds <= 0) {
            return;
        }
        DurableRuntime runtime = runtimeProvider.getIfAvailable();
        if (runtime == null) {
            return;
        }
        long deadline = System.currentTimeMillis() - timeoutSeconds * 1000L;
        for (var tenant : configCenter.listTenants()) {
            sweepTenant(runtime, tenant.tenantId(), deadline);
        }
    }

    /** 逐租户枚举会话，对超 SLA 的 pending 人工交互提交框架 RESPOND 自动拒绝。 */
    private void sweepTenant(DurableRuntime runtime, String tenantId, long deadline) {
        String cursor = null;
        do {
            var page = runtime.backend().listSessions(tenantId, cursor,
                    WaitingInteractions.PAGE_LIMIT);
            cursor = page.cursor();
            for (var session : page.items()) {
                for (WaitingInteractions.Candidate candidate
                        : WaitingInteractions.collect(runtime.backend(), session.key())) {
                    Long waitingSince = candidate.waitingSince();
                    if (waitingSince == null || waitingSince > deadline) {
                        continue;
                    }
                    denyExpiredInteractions(runtime, tenantId, candidate);
                }
            }
        } while (cursor != null);
    }

    /** 对候选的全部 pending 人工交互提交拒绝；框架拒绝（已应答 / 并发裁决）如实记账不重试。 */
    private void denyExpiredInteractions(
            DurableRuntime runtime, String tenantId, WaitingInteractions.Candidate candidate) {
        var backend = runtime.backend();
        var thread = candidate.thread();
        String sessionId = thread.session().sessionId();
        for (Interaction interaction : candidate.pending()) {
            String requestId = "timeout-deny:" + candidate.turnId() + ":" + interaction.id();
            ControlCommand command = new ControlCommand(candidate.turnId(), requestId,
                    ControlKind.RESPOND, interaction.id(), DurableJson.value(false), 0);
            String outcome;
            try {
                backend.control(thread, command);
                count("durable.interaction.timeout.accepted");
                outcome = "SUCCESS";
            } catch (DurableException rejected) {
                count("durable.interaction.timeout.rejected");
                outcome = "FAILURE";
                log.debug("[HITL 超时] 框架拒绝自动拒绝提交: interactionId={} 原因={}",
                        interaction.id(), rejected.getMessage());
            } catch (RuntimeException failure) {
                count("durable.interaction.timeout.rejected");
                outcome = "FAILURE";
                log.warn("[HITL 超时] 自动拒绝提交异常: sessionId={} turnId={} interactionId={} 原因={}",
                        sessionId, candidate.turnId(), interaction.id(), failure.getMessage());
            }
            emitAudit(tenantId, sessionId, thread.threadId(), candidate.turnId(),
                    interaction.id(), requestId, outcome);
        }
    }

    /** 平台计数：超时动作接受 / 拒绝。 */
    private void count(String name) {
        MetricRegistry metrics = metricsProvider.getIfAvailable();
        if (metrics != null) {
            metrics.incrementCounter(name);
        }
    }

    /** 超时动作审计：关联键进 payload，与 respond / 对账审计同构，供 /v1/admin/audit 关联查询。 */
    private void emitAudit(String tenantId, String sessionId, String threadId, String turnId,
            String interactionId, String requestId, String outcome) {
        AdminAuditSink sink = auditSinkProvider.getIfAvailable();
        if (sink != null) {
            sink.emit(new AdminAuditEvent(Instant.now(), "system", tenantId,
                    "durable.interaction.timeout", sessionId + "/" + threadId + "/" + turnId,
                    outcome,
                    Map.of("sessionId", sessionId, "threadId", threadId,
                            "turnId", turnId, "interactionId", interactionId,
                            "requestId", requestId)));
        }
    }
}
