package io.yunxi.app;

import java.util.Map;
import java.util.function.BiConsumer;

/**
 * XXL-JOB 调度请求定义的存储契约。
 *
 * <p>standalone 用进程内 Map（开发/演示）；cluster 用 Redis Hash（所有实例共享同一份 agentId→请求定义），
 * 否则 XXL admin 按 agentId 回调到未注册该定义的实例时会失败，cancel 也只能删本实例副本。
 */
public interface ScheduledRequestStore {

    /** 注册/覆盖某 agentId 的调度请求。 */
    void put(String agentId, ScheduledJobRequest request);

    /** 读取某 agentId 的调度请求；不存在返回 null。 */
    ScheduledJobRequest get(String agentId);

    /** 移除某 agentId 的调度请求，返回是否确实移除。 */
    boolean remove(String agentId);

    /** 遍历当前全部请求定义，供 getAllScheduleAgentTasks 使用。 */
    void forEach(BiConsumer<String, ScheduledJobRequest> consumer);

    /** 当前请求定义数量（诊断日志用）。 */
    int size();

    /** 清空所有请求定义（shutdown 用）。 */
    void clear();
}
