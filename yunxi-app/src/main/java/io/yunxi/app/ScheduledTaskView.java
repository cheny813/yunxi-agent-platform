package io.yunxi.app;

import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.extensions.scheduler.ScheduleAgentTask;
import java.util.function.Consumer;
import reactor.core.publisher.Mono;

/** 从 JobStore 回读出的任务视图；执行与取消都委托给共享组件，不持有进程内副本。 */
public class ScheduledTaskView implements ScheduleAgentTask<Msg> {

    /** 任务名（同时作为 Quartz job key 与取消凭据）。 */
    private final String name;
    /** 任务对应的调度请求定义（只作为执行入参）。 */
    private final ScheduledJobRequest request;
    /** 任务执行体：委托共享组件，不持有进程内副本。 */
    private final ScheduledJobExecutor executor;
    /** 取消回调：按任务名取消调度。 */
    private final Consumer<String> canceller;

    /** 从 JobStore 回读结果构造任务视图。 */
    public ScheduledTaskView(
            String name,
            ScheduledJobRequest request,
            ScheduledJobExecutor executor,
            Consumer<String> canceller) {
        this.name = name;
        this.request = request;
        this.executor = executor;
        this.canceller = canceller;
    }

    /** 返回该视图绑定的调度请求定义。 */
    public ScheduledJobRequest request() {
        return request;
    }

    /** 返回带平台前缀的任务 ID（{@code yunxi:} + 任务名）。 */
    @Override
    public String getId() {
        return "yunxi:" + name;
    }

    /** 返回任务名。 */
    @Override
    public String getName() {
        return name;
    }

    /** 执行一次调度请求并返回固定的 ASSISTANT 确认消息（忽略传入 Msg 参数）。 */
    @Override
    public Mono<Msg> run(Msg... msgs) {
        return Mono.fromCallable(() -> {
            executor.run(request);
            return Msg.builder().role(MsgRole.ASSISTANT).textContent("scheduled").build();
        });
    }

    /** 取消该调度任务：按任务名调用调度器传入的移除回调。 */
    @Override
    public void cancel() {
        canceller.accept(name);
    }
}
