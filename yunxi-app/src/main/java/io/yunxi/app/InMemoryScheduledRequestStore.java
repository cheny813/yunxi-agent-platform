package io.yunxi.app;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;

/**
 * standalone（开发/演示）调度请求存储：进程内 ConcurrentHashMap。
 * 与 Redis 版互斥装配，避免同一关切两份真相。
 */
public class InMemoryScheduledRequestStore implements ScheduledRequestStore {

    /** 本实例的请求定义表。 */
    private final Map<String, ScheduledJobRequest> requests = new ConcurrentHashMap<>();

    /** 注册/覆盖某 agentId 的请求定义到进程内 Map。 */
    @Override
    public void put(String agentId, ScheduledJobRequest request) {
        requests.put(agentId, request);
    }

    /** 从进程内 Map 读取请求；不存在返回 null。 */
    @Override
    public ScheduledJobRequest get(String agentId) {
        return requests.get(agentId);
    }

    /** 从进程内 Map 移除请求，返回是否确实移除。 */
    @Override
    public boolean remove(String agentId) {
        return requests.remove(agentId) != null;
    }

    /** 遍历进程内全部请求定义（key 为 agentId，value 为请求定义）。 */
    @Override
    public void forEach(BiConsumer<String, ScheduledJobRequest> consumer) {
        requests.forEach(consumer);
    }

    /** 返回当前进程内请求定义数量。 */
    @Override
    public int size() {
        return requests.size();
    }

    /** 清空进程内全部请求定义。 */
    @Override
    public void clear() {
        requests.clear();
    }
}
