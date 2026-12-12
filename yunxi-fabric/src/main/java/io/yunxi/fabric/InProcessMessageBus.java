package io.yunxi.fabric;

import io.agentscope.harness.agent.bus.BusEntry;
import io.agentscope.harness.agent.bus.MessageBus;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

/**
 * 单进程内瞬时广播总线：为 standalone 形态的跨实例事件门面提供 Mode D 后端。
 *
 * <p>仅 {@link #publish} / {@link #subscribe} 承载瞬时广播语义，事件只投递给订阅建立后的监听者，
 * 不保留历史；队列与日志模式没有持久化后端，统一返回空结果。多个实例共享同一 bean 时即可在本进程内
 * 收到自己发布的事件，与 cluster 形态经 Redis 发布的事件走同一条门面与订阅路径。
 */
public final class InProcessMessageBus implements MessageBus {

    private final Map<String, Sinks.Many<Map<String, Object>>> channels = new ConcurrentHashMap<>();

    /** 向当前进程的订阅者广播事件，没有订阅者时直接丢弃。 */
    @Override
    public Mono<Void> publish(String key, Map<String, Object> payload) {
        return Mono.fromRunnable(() -> {
            Sinks.Many<Map<String, Object>> sink = channels.get(key);
            if (sink != null) {
                sink.tryEmitNext(new LinkedHashMap<>(payload));
            }
        });
    }

    /** 订阅当前进程的广播事件，订阅建立前发布的事件不补发。 */
    @Override
    public Flux<Map<String, Object>> subscribe(String key) {
        return Flux.defer(() -> channels
                .computeIfAbsent(key, ignored -> Sinks.many().multicast().onBackpressureBuffer())
                .asFlux());
    }

    /** 瞬时总线无持久化队列，返回占位游标以保持门面行为一致。 */
    @Override
    public Mono<String> queuePush(String key, Map<String, Object> payload) {
        return Mono.just("1");
    }

    /** 瞬时总线无持久化队列，固定返回空批次。 */
    @Override
    public Mono<List<BusEntry>> queueDrain(String key, int maxCount) {
        return Mono.just(List.of());
    }

    /** 瞬时总线无持久化队列，删除操作为空操作。 */
    @Override
    public Mono<Void> queueDelete(String key) {
        return Mono.empty();
    }

    /** 瞬时总线无持久化队列，固定返回未命中。 */
    @Override
    public Mono<Boolean> queuePeek(String key) {
        return Mono.just(false);
    }

    /** 瞬时总线无持久化日志，返回占位游标以保持门面行为一致。 */
    @Override
    public Mono<String> logAppend(String key, Map<String, Object> payload, int maxLen) {
        return Mono.just("1");
    }

    /** 瞬时总线无持久化日志，固定返回空批次。 */
    @Override
    public Mono<List<BusEntry>> logRead(String key, String since, int maxCount) {
        return Mono.just(List.of());
    }

    /** 瞬时总线无持久化日志，裁剪操作为空操作。 */
    @Override
    public Mono<Void> logTrim(String key) {
        return Mono.empty();
    }

    /** 清空进程内订阅通道，释放持有事件流的引用。 */
    @Override
    public void close() {
        channels.clear();
    }
}
