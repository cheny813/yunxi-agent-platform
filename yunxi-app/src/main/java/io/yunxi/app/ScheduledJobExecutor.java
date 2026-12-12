package io.yunxi.app;

import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.yunxi.app.schedule.DeliveryChannel;
import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.AgentSpec;
import io.yunxi.definition.TenantStatus;
import io.yunxi.observability.ScheduledRunRecord;
import io.yunxi.observability.ScheduledRunStore;
import io.yunxi.runtime.AgentCommand;
import io.yunxi.runtime.ExecutionFacade;
import io.yunxi.runtime.ProtocolEnvelope;
import io.yunxi.runtime.Settle;
import io.yunxi.runtime.tenant.InvocationContext;
import io.yunxi.runtime.tenant.TenantContext;
import io.yunxi.runtime.tenant.TenantLifecycleService;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 调度触发的唯一执行体：把调度引用翻译为平台统一执行请求。
 *
 * <p>每次触发都回读共享 ConfigCenter 中的最新 AgentSpec，并以最新调度段为执行参数来源
 * （prompt / 触发身份 / 租户），因此定义变更无需重建 Job 即可生效；JobDataMap 中的同类字段
 * 只作注册时诊断快照。执行经 {@link ExecutionFacade} 复用平台既有中间件 / 模型路由 /
 * 记忆 / 权限 / 审计语义，不新建裸 Agent。</p>
 *
 * <p>结果闭环：每次触发终态写入 {@link ScheduledRunStore} 并逐 {@link DeliveryChannel} 投递
 * （webhook 通道读调度段 {@code webhookUrl}）；任一环节失败 fail-observable（WARN），
 * 不影响执行终态返回。</p>
 */
@Component
public class ScheduledJobExecutor {

    /** 调度触发日志入口。 */
    private static final Logger log = LoggerFactory.getLogger(ScheduledJobExecutor.class);

    /** 平台统一执行门面：复用中间件 / 模型路由 / 记忆 / 权限 / 审计语义。 */
    private final ExecutionFacade executionFacade;
    /** 共享配置中心：每次触发回读最新 AgentSpec 与调度段。 */
    private final ConfigCenter configCenter;
    /** 租户生命周期服务：调度触发前做租户准入检查。 */
    private final TenantLifecycleService tenantLifecycleService;
    /** 调度执行记录存储提供者：无 bean 时跳过落库（结果仅随终态返回）。 */
    private final org.springframework.beans.factory.ObjectProvider<ScheduledRunStore> runStoreProvider;
    /** 已装配投递通道列表：逐通道投递终态，通道自决目标与失败消化。 */
    private final List<DeliveryChannel> deliveryChannels;

    /** 注入执行门面、共享配置中心、租户生命周期服务、记录存储与投递通道构造执行体。 */
    public ScheduledJobExecutor(ExecutionFacade executionFacade, ConfigCenter configCenter,
            TenantLifecycleService tenantLifecycleService,
            org.springframework.beans.factory.ObjectProvider<ScheduledRunStore> runStoreProvider,
            List<DeliveryChannel> deliveryChannels) {
        this.executionFacade = executionFacade;
        this.configCenter = configCenter;
        this.tenantLifecycleService = tenantLifecycleService;
        this.runStoreProvider = runStoreProvider;
        this.deliveryChannels = deliveryChannels != null ? deliveryChannels : List.of();
    }

    /** 按最新 AgentSpec 调度段组装统一执行请求并同步执行；定义缺失/租户被拒时抛错。 */
    public Settle run(ScheduledJobRequest request) {
        if (request == null || request.agentId() == null || request.agentId().isBlank()) {
            throw new IllegalArgumentException("scheduled job requires agentId");
        }
        // 读穿透：定义不在 JobStore 里，缺失时 ConfigCenter 明确抛错，绝不静默跳过。
        AgentSpec spec = configCenter.getAgentSpec(request.agentId());
        AgentSpec.ScheduleConfig schedule = spec.schedule();
        if (schedule == null) {
            throw new IllegalStateException(
                    "AgentSpec no longer declares a schedule for " + request.agentId());
        }

        String userId = firstNonBlank(schedule.triggerUserId(), "scheduler");
        String sessionId = "scheduled:" + request.agentId();
        String prompt = firstNonBlank(schedule.prompt(), "");
        String tenantId = schedule.tenantId();

        try {
            // 准入闸门：SUSPENDED/ARCHIVED 租户的调度直接拒绝（null 租户 fail-open 为 ACTIVE）。
            // 调度触发无第三方应用调用方，appId 传 null 跳过应用检查。
            // admit 内部先写 ThreadLocal 再判定状态，故必须纳入 try/finally：
            // 非 ACTIVE 抛异常时也要清理，防止 Quartz 线程池复用串租户。
            TenantStatus status = tenantLifecycleService.admit(tenantId, null);
            // 调度无 Filter 入站身份，在此显式构造完整身份随命令下沉内核，与其它三协议同构。
            // traceId 用 agentId + 唯一标识，让调度触发的 JEV/审计记录可关联到具体执行轮次。
            String traceId = "scheduled:" + request.agentId() + ":" + java.util.UUID.randomUUID();
            InvocationContext identity = new InvocationContext(
                    tenantId, status, userId, null, traceId, Map.of());
            AgentCommand command = new AgentCommand(
                    request.agentId(),
                    null,
                    userId,
                    sessionId,
                    List.of(Msg.builder().role(MsgRole.USER).textContent(prompt).build()),
                    Map.of(),
                    Map.of(),
                    Map.of(),
                    null,
                    "scheduled",
                    null,
                    identity,
                    null,
                    new ProtocolEnvelope("scheduler", null, traceId));
            log.info("调度触发 agentId={} userId={} tenantId={} sessionId={}",
                    request.agentId(), userId, tenantId, sessionId);

            // 身份随 command.invocation 由内核绑定订阅链。
            Settle settle = executionFacade.settle(command).block();
            if (settle == null) {
                throw new IllegalStateException("scheduled execution returned no result for "
                        + request.agentId());
            }
            recordAndDeliver(schedule, settle);
            return settle;
        } finally {
            TenantContext.clear();
        }
    }

    /**
     * 结果闭环：终态写入调度执行记录存储并逐通道投递。两环节各自 fail-observable
     * （WARN 告警），任何失败都不影响已收敛的执行终态。
     */
    private void recordAndDeliver(AgentSpec.ScheduleConfig schedule, Settle settle) {
        try {
            ScheduledRunStore runStore = runStoreProvider != null
                    ? runStoreProvider.getIfAvailable() : null;
            if (runStore != null) {
                runStore.record(new ScheduledRunRecord(
                        settle.agentId(), settle.userId(), settle.sessionId(), schedule.tenantId(),
                        settle.status().name(), settle.errorCode(), settle.description(),
                        settle.text(), settle.startedAt(), settle.finishedAt()));
            }
        } catch (RuntimeException e) {
            log.warn("[调度记录] 执行记录写入失败: agent={} 原因={}", settle.agentId(), e.getMessage());
        }
        for (DeliveryChannel channel : deliveryChannels) {
            try {
                channel.deliver(schedule, settle);
            } catch (RuntimeException e) {
                log.warn("[调度投递] 通道 {} 投递失败: agent={} 原因={}",
                        channel.name(), settle.agentId(), e.getMessage());
            }
        }
    }

    /** 取首个非空字符串：value 为 null 或空白时返回 fallback。 */
    private static String firstNonBlank(String value, String fallback) {
        return (value == null || value.isBlank()) ? fallback : value;
    }
}

