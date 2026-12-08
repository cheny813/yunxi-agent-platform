package io.yunxi.app.shard;

import com.alibaba.nacos.api.naming.NamingService;
import com.alibaba.nacos.api.naming.pojo.Instance;
import io.yunxi.fabric.CrossInstanceEvent;
import io.yunxi.fabric.CrossInstanceEventBus;
import io.yunxi.fabric.CrossInstanceEventType;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.NavigableMap;
import java.util.TreeMap;
import jakarta.annotation.PostConstruct;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 基于 Nacos 服务发现的一致性哈希环分片解析器。
 *
 * <p>实例集经 {@link NamingService} 发现（N = 发现的实例数），构建一致性哈希环：每物理实例映射
 * {@code virtualNodes} 个虚拟节点（{@code key#i}），agentId 经 MD5 取 long 落到环上最近虚拟节点即归属该实例。
 * 实例集经 {@code subscribe} 增量刷新本地 volatile 环，实例增删仅迁移约 1/N 的归属（取模会全局重排，禁用）。</p>
 *
 * <p>本实例身份经 {@link InstanceIdentity} 获取（与 aistio fallback 同款的 {@code app-host-port}）。
 * Nacos 不可达 / 无可用实例时 fail-open：环退化为仅本实例（{@code owns} 永真）。降级不再是静默状态——按成因
 * 分别打 ERROR / WARN，并经 {@link #isDegraded()} / {@link #getDegradationReason()} 暴露给运维观测。</p>
 */
@Component
@ConditionalOnProperty(name = "yunxi.cluster.mode", havingValue = "cluster")
public class NacosBackedShardResolver implements AgentShardResolver {

    /** Nacos 不可达导致的降级（ERROR 级）。 */
    public static final String DEGRADED_NACOS_UNREACHABLE = "NACOS_UNREACHABLE";
    /** Nacos 可达但无可用实例（空列表 / 全不健康 / 权重非正）导致的降级（WARN 级）。 */
    public static final String DEGRADED_NO_ACTIVE_INSTANCES = "NO_ACTIVE_INSTANCES";

    /** 分片环重建/降级告警日志入口。 */
    private static final Logger log = LoggerFactory.getLogger(NacosBackedShardResolver.class);

    /** Nacos 命名服务：发现实例集并订阅变更。 */
    private final NamingService namingService;
    /** 本实例身份：用于算哈希环与判定归属。 */
    private final InstanceIdentity instanceIdentity;
    /** 发现实例所用的服务名。 */
    private final String serviceName;
    /** 每物理实例的虚拟节点数（默认 160）。 */
    private final int virtualNodes;
    /**
     * 分片状态：哈希环与降级成因作为一个不可变整体原子替换，避免两个独立 volatile 字段在并发重建时
     * 出现 last-writer-wins 的不一致组合（环已更新但降级原因仍是旧的）。
     */
    private volatile ShardState state = new ShardState(new TreeMap<>(), null);

    /** 哈希环与降级成因的不可变快照；degradationReason 为 null 表示真实多实例环正常。 */
    private record ShardState(NavigableMap<Long, String> ring, String degradationReason) {
    }

    /**
     * 跨实例业务事件总线（{@code yunxi.cluster.mode=cluster} 时由 RuntimeConfiguration 装配的
     * {@code CrossInstanceEventBus} bean；standalone 或总线 bean 缺失时为 null，本类发布 / 订阅均安全跳过，
     * 分片环仍由 Nacos 订阅兜底（fail-open）。
     */
    @Autowired
    private ObjectProvider<CrossInstanceEventBus> eventBusProvider;

    /** 注入 Nacos 服务、实例身份、服务名与虚拟节点数构造分片解析器。 */
    public NacosBackedShardResolver(NamingService namingService,
                                    InstanceIdentity instanceIdentity,
                                    @Value("${yunxi.shard.service-name:yunxi-runtime}") String serviceName,
                                    @Value("${yunxi.shard.virtual-nodes:160}") int virtualNodes) {
        this.namingService = namingService;
        this.instanceIdentity = instanceIdentity;
        this.serviceName = serviceName;
        this.virtualNodes = virtualNodes;
        List<Instance> initial;
        try {
            initial = namingService.getAllInstances(serviceName);
        } catch (Exception e) {
            // Nacos 真正不可达（异常）→ ERROR 级降级，区别于"可达但列表为空"的正常启动态。
            state = new ShardState(singletonRing(instanceIdentity.instanceKey()), DEGRADED_NACOS_UNREACHABLE);
            log.error("[分片] Nacos 不可达，退化为 singleton 环（全量布建，分片语义暂时失效）：{}",
                    e.toString(), e);
            initial = null;
        }
        if (initial != null) {
            rebuildRing(initial);
        }
        try {
            namingService.subscribe(serviceName, event -> {
                try {
                    rebuildRing(namingService.getAllInstances(serviceName));
                } catch (Exception e) {
                    log.error("[分片] Nacos 推送的重平衡未能重建分片环，保留既有环：{}", e.toString(), e);
                }
                // 跨实例即时扇出：通知其它实例主动刷新分片环（增强 Nacos 推送延迟）。
                CrossInstanceEventBus bus =
                        eventBusProvider != null ? eventBusProvider.getIfAvailable() : null;
                if (bus != null) {
                    bus.publish(CrossInstanceEvent.of(
                            CrossInstanceEventType.SHARD_REBALANCE, Map.of(), instanceIdentity.instanceKey()));
                }
            });
        } catch (Exception e) {
            log.error("[分片] 订阅 Nacos 服务失败，分片环仅依赖跨实例广播刷新：{}", e.toString(), e);
        }
    }

    /**
     * 订阅跨实例分片重平衡事件。仅在集群模式（事件总线 bean 存在）下生效；接收到 peer 广播（自身广播已跳过）
     * 后主动从 Nacos 重算分片环，避免等待本实例 Nacos 推送延迟。重算幂等，失败保留旧环。
     */
    @PostConstruct
    public void initEventSubscription() {
        CrossInstanceEventBus bus = eventBusProvider != null ? eventBusProvider.getIfAvailable() : null;
        if (bus == null) {
            return;
        }
        bus.subscribe(CrossInstanceEventType.SHARD_REBALANCE, event -> {
            if (instanceIdentity != null
                    && instanceIdentity.instanceKey().equals(event.getSourceInstanceKey())) {
                return; // 忽略自身广播
            }
            refreshRingFromNacos();
        });
    }

    /** 从 Nacos 重算分片环；失败保留旧环。包可见供测试驱动恢复路径。 */
    void refreshRingFromNacos() {
        try {
            rebuildRing(namingService.getAllInstances(serviceName));
        } catch (Exception e) {
            log.error("[分片] 跨实例广播触发的环重建失败，保留既有环：{}", e.toString(), e);
        }
    }

    /** 按健康/启用/正权重实例重建一致性哈希环，并同步降级成因；失败保留旧环。 */
    private void rebuildRing(List<Instance> instances) {
        // 发挥 Nacos 健康探测能力：心跳判定不健康 / 被禁用的实例不进分片环。
        // 否则请求被分配到故障 owner，转发过去才 fail-open 兜底，白白浪费一次跨实例往返。
        List<Instance> active = instances == null ? List.of()
                : instances.stream()
                        // Nacos weight=0 是合法"摘流"配置：必须排除，不能当默认权重放行。
                        // weight<0 是非法值，同样排除（不静默归一为 1）。
                        .filter(inst -> inst.isHealthy() && inst.isEnabled() && inst.getWeight() > 0)
                        .toList();
        NavigableMap<Long, String> newRing = new TreeMap<>();
        String newReason;
        if (active.isEmpty()) {
            // 可达但无可用实例（首次启动时本实例尚未注册 / 全实例不健康）→ WARN 级降级，不是故障。
            // 仅在状态变化时告警：Nacos 持续推送空列表时避免逐次刷屏。
            newReason = DEGRADED_NO_ACTIVE_INSTANCES;
            if (!newReason.equals(state.degradationReason())) {
                log.warn("[分片] Nacos 可达但无可用实例（空列表 / 全部不健康 / 权重非正），"
                        + "退化为 singleton 环（全量布建）：service={}", serviceName);
            }
            for (int i = 0; i < virtualNodes; i++) {
                newRing.put(hash(instanceIdentity.instanceKey() + "#" + i), instanceIdentity.instanceKey());
            }
        } else {
            newReason = null;
            for (Instance inst : active) {
                String key = inst.getInstanceId();
                // 发挥 Nacos 原生 weight：权重决定虚拟节点数 → 异构实例按能力分担负载。
                // 仍是确定性哈希环（同 agentId 固定 owner），会话亲和不受影响。
                double weight = inst.getWeight();
                // 上限 clamp：防止极大权重（Nacos 上限 10000）导致千万级虚拟节点 OOM；
                // 同时拦截 Infinity/NaN 等非有限值（Nacos 权重非法配置）。
                int maxNodes = virtualNodes * 4;
                double effective = Double.isFinite(weight) ? Math.min(weight, 4.0) : 1.0;
                int nodes = Math.max(1, Math.min(maxNodes, (int) Math.round(virtualNodes * effective)));
                for (int i = 0; i < nodes; i++) {
                    newRing.put(hash(key + "#" + i), key);
                }
            }
        }
        // 环与降级成因作为不可变状态一次原子提交，杜绝并发重建时两字段交叉覆盖。
        state = new ShardState(newRing, newReason);
    }

    /** 构造仅含本实例的降级环（owns 恒真，全量布建）。 */
    private NavigableMap<Long, String> singletonRing(String key) {
        NavigableMap<Long, String> m = new TreeMap<>();
        for (int i = 0; i < virtualNodes; i++) {
            m.put(hash(key + "#" + i), key);
        }
        return m;
    }

    /** 分片环是否处于降级态（singleton 环）；false 表示真实多实例环正常。 */
    public boolean isDegraded() {
        return state.degradationReason() != null;
    }

    /** 分片降级成因；null 表示真实多实例环正常。 */
    public String getDegradationReason() {
        return state.degradationReason();
    }

    /** 本实例是否拥有该 agent：owner 等于本实例 instanceKey 时返回 true。 */
    @Override
    public boolean owns(String agentId) {
        String owner = resolveOwnerInstanceKey(agentId);
        return owner != null && owner.equals(instanceIdentity.instanceKey());
    }

    /** 在哈希环上取 agentId 哈希的 ceiling 节点（回绕首个）作为 owner；环空返回 null。 */
    @Override
    public String resolveOwnerInstanceKey(String agentId) {
        NavigableMap<Long, String> r = state.ring();
        if (r.isEmpty()) {
            return null;
        }
        long h = hash(agentId);
        NavigableMap.Entry<Long, String> entry = r.ceilingEntry(h);
        if (entry == null) {
            entry = r.firstEntry();
        }
        return entry != null ? entry.getValue() : null;
    }

    /** 取字符串 MD5 前 8 字节拼成 long 哈希值（确定性，同输入恒同结果）。 */
    private long hash(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] b = md.digest(s.getBytes(StandardCharsets.UTF_8));
            long h = 0;
            for (int i = 0; i < 8; i++) {
                h = (h << 8) | (b[i] & 0xFF);
            }
            return h;
        } catch (Exception e) {
            throw new IllegalStateException("md5 hash failed", e);
        }
    }
}
