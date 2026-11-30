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

    @Override
    public void put(String agentId, ScheduledJobRequest request) {
        requests.put(agentId, request);
    }

    @Override
    public ScheduledJobRequest get(String agentId) {
        return requests.get(agentId);
    }

    @Override
    public boolean remove(String agentId) {
        return requests.remove(agentId) != null;
    }

    @Override
    public void forEach(BiConsumer<String, ScheduledJobRequest> consumer) {
        requests.forEach(consumer);
    }

    @Override
    public int size() {
        return requests.size();
    }

    @Override
    public void clear() {
        requests.clear();
    }
}
