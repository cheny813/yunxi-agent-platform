package io.yunxi.app;

import io.agentscope.extensions.scheduler.ScheduleAgentTask;
import io.agentscope.extensions.scheduler.config.AgentConfig;
import io.agentscope.extensions.scheduler.config.ScheduleConfig;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * XXL-JOB 后端：任务定义只存标量请求，触发由外部调度中心按 agentId 回调。
 *
 * <p>本类不持有 Agent 配置副本；{@link #execute(String)} 是 handler / 控制器共用的触发入口，
 * 与 Quartz 后端共用同一个 {@link ScheduledJobExecutor}，因此执行语义一致。
 *
 * <p><strong>集群归属</strong>：请求定义存 {@link ScheduledRequestStore}——cluster 模式为 Redis 共享 Hash，
 * 保证 admin 回调到任意实例都能读到定义、cancel 在任意实例都删除同一份；standalone 用进程内 Map。
 */
public class YunxiXxlJobScheduler implements YunxiAgentScheduler {

    /** 回调与降级日志入口。 */
    private static final Logger log = LoggerFactory.getLogger(YunxiXxlJobScheduler.class);

    /** 调度请求定义存储（按部署形态注入，集群/单机互斥）。 */
    private final ScheduledRequestStore requests;
    /** 共用执行体：真实执行时从 ConfigCenter 重新解析最新定义。 */
    private final ScheduledJobExecutor executor;

    /** 单实例构造：使用进程内请求存储，供 standalone 装配使用。 */
    public YunxiXxlJobScheduler(ScheduledJobExecutor executor) {
        this(executor, new InMemoryScheduledRequestStore());
    }

    /** 按执行体和请求存储构造调度后端（集群/单机由注入的存储形态区分）。 */
    public YunxiXxlJobScheduler(ScheduledJobExecutor executor, ScheduledRequestStore requests) {
        this.executor = executor;
        this.requests = requests;
    }

    /** 注册按 agentId 回调的通道定义；触发时机仍由 XXL admin 侧配置。 */
    @Override
    public ScheduleAgentTask schedule(ScheduledJobRequest request, ScheduleConfig scheduleConfig) {
        log.info("XXL-JOB 回调通道注册 agentId={} mode={}（触发时机由 admin 侧配置）",
                request.agentId(), scheduleConfig.getScheduleMode());
        requests.put(request.agentId(), request);
        return new ScheduledTaskView(request.agentId(), request, executor, requests::remove);
    }

    /** 从 AgentConfig 构造最小请求并注册（标量字段，无配置副本）。 */
    @Override
    public ScheduleAgentTask schedule(AgentConfig agentConfig, ScheduleConfig scheduleConfig) {
        return schedule(
                new ScheduledJobRequest(agentConfig.getName(), null, null, null, null),
                scheduleConfig);
    }

    /** XXL-JOB handler 触发入口；定义缺失时明确抛错，不静默返回。 */
    public void execute(String agentId) {
        ScheduledJobRequest request = requests.get(agentId);
        if (request == null) {
            throw new IllegalArgumentException("no scheduled request registered for " + agentId);
        }
        executor.run(request);
    }

    /** 取消：删除共享存储中的定义，任意实例发起均生效。 */
    @Override
    public boolean cancel(String name) {
        return requests.remove(name);
    }

    /** 读取单个调度任务视图。 */
    @Override
    public ScheduleAgentTask getScheduledAgent(String name) {
        ScheduledJobRequest request = requests.get(name);
        return request == null
                ? null
                : new ScheduledTaskView(name, request, executor, requests::remove);
    }

    /** 列出全部调度任务视图（遍历共享存储）。 */
    @Override
    public List<ScheduleAgentTask> getAllScheduleAgentTasks() {
        List<ScheduleAgentTask> tasks = new ArrayList<>();
        requests.forEach((name, request) ->
                tasks.add(new ScheduledTaskView(name, request, executor, requests::remove)));
        return tasks;
    }

    /** 关闭后端：清空请求定义（cluster 下清空共享 Hash，所有实例同步失效）。 */
    @Override
    public void shutdown() {
        log.info("XXL-JOB scheduler backend shutting down, clearing {} requests", requests.size());
        requests.clear();
    }

    /** 返回调度后端标识（yunxi-xxl-job）。 */
    @Override
    public String getSchedulerType() {
        return "yunxi-xxl-job";
    }
}
