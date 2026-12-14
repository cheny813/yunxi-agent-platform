package io.yunxi.app;

import io.agentscope.core.event.AgentEvent;
import io.yunxi.runtime.AgentCommand;
import io.yunxi.runtime.AgentExecutor;
import io.yunxi.runtime.ExecutionFacade;
import io.yunxi.runtime.ProtocolEnvelope;
import io.yunxi.runtime.Settle;
import io.yunxi.runtime.tenant.InvocationContext;
import io.yunxi.runtime.tenant.TenantConfig;
import java.util.Objects;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * 执行内核的唯一切流边界。按租户把协议无关命令交给 Durable 或既有执行链，
 * 同一条命令只进入其中一条，不持有 turn 状态。
 */
public final class DurableExecutionRouter implements AgentExecutor, ExecutionFacade {

    private final AgentExecutor legacy;
    private final AgentExecutor durable;
    private final DurableCutoverPolicyHolder cutover;
    private final TenantConfig tenantConfig;

    public DurableExecutionRouter(AgentExecutor legacy, AgentExecutor durable,
            DurableCutoverPolicyHolder cutover, TenantConfig tenantConfig) {
        this.legacy = Objects.requireNonNull(legacy, "legacy");
        this.durable = Objects.requireNonNull(durable, "durable");
        this.cutover = Objects.requireNonNull(cutover, "cutover");
        this.tenantConfig = Objects.requireNonNull(tenantConfig, "tenantConfig");
    }

    /** 无信封执行入口：使用命令自带信封，缺失时补系统信封。 */
    @Override
    public Flux<AgentEvent> execute(AgentCommand command) {
        return execute(command, envelopeOf(command));
    }

    /** 唯一执行入口：按租户把命令交给 Durable 或既有执行链。 */
    @Override
    public Flux<AgentEvent> execute(AgentCommand command, ProtocolEnvelope envelope) {
        return executorFor(command).execute(command, envelope);
    }

    /** 无信封结算入口：使用命令自带信封，缺失时补系统信封。 */
    @Override
    public Mono<Settle> settle(AgentCommand command) {
        return settle(command, envelopeOf(command));
    }

    /** 结算入口：与执行入口共用同一租户路由，确保结算与执行归属一致。 */
    @Override
    public Mono<Settle> settle(AgentCommand command, ProtocolEnvelope envelope) {
        return executorFor(command).settle(command, envelope);
    }

    /** 取消不执行 Agent；先查 Durable 任务表，未命中再回退既有链。 */
    @Override
    public Mono<Boolean> cancel(String taskId) {
        return durable.cancel(taskId)
                .flatMap(durableResult -> durableResult
                        ? Mono.just(true)
                        : legacy.cancel(taskId));
    }

    /** 供协议入口在派发前裁决是否切流；同一身份走与执行完全相同的租户口径。 */
    public boolean isDurable(InvocationContext invocation) {
        return cutover.get().matches(DurableTenantResolver.resolve(invocation, tenantConfig));
    }

    private AgentExecutor executorFor(AgentCommand command) {
        String tenant = DurableTenantResolver.resolve(command, tenantConfig);
        return cutover.get().matches(tenant) ? durable : legacy;
    }

    private static ProtocolEnvelope envelopeOf(AgentCommand command) {
        return command.envelope() == null ? ProtocolEnvelope.system() : command.envelope();
    }
}
