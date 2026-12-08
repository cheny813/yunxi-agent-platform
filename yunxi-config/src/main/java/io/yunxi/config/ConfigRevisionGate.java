package io.yunxi.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * 配置中心的通用 kind-revision 栅栏：以 Redis 中按 kind 隔离的单调递增版本号作为跨实例变更信号。
 *
 * <p><b>职责边界</b>：本类只维护"变了几版"的信号，不承载任何配置数据，也不决定某个 kind 对应哪些内存镜像。
 * 存储层（实现 {@link ConfigCenter} 的共享后端）在每次读方法入口比对版本，在每次写方法成功后递增版本；
 * 广播只作为加速信号，版本栅栏是广播丢失时的可靠性兜底。</p>
 *
 * <p><b>键空间</b>：完整键为 {@code keyPrefix + kind}（默认 {@code yunxi:config:revision:<kind>}）。
 * 每个 kind 独立计数，互不干扰。</p>
 *
 * <p><b>失败方向</b>：Redis 不可读 / 版本值损坏 / 递增失败一律 fail-open——读路径不阻断（视为版本 0，
 * 即"没有变更"），写路径只记 WARN 不回滚。这与广播不可达时的降级方向一致：宁可短暂陈旧，也不让
 * 已落库的配置读写因旁路基础设施故障而失败。</p>
 */
public final class ConfigRevisionGate {

    /** Agent 定义族：发布包 spec / 在线定义 head / 版本历史 / 配置片段。 */
    public static final String GROUP_AGENT = "agent";
    /** 租户配置族：租户 / 应用 / 凭证 / 身份绑定 / 调用者策略 / 分配。 */
    public static final String GROUP_TENANT = "tenant";

    /** 缺省版本键前缀。 */
    public static final String DEFAULT_KEY_PREFIX = "yunxi:config:revision:";

    /** 栅栏降级日志入口。 */
    private static final Logger log = LoggerFactory.getLogger(ConfigRevisionGate.class);

    /** Redis 模板；null 表示无共享基础设施的 standalone 装配，所有操作走 no-op。 */
    private final StringRedisTemplate redis;
    /** 版本键前缀。 */
    private final String keyPrefix;

    /**
     * 构造栅栏。Redis 模板允许为 null（standalone / 测试），此时走 no-op 路径：
     * {@link #version(String)} 恒 0、{@link #ensureFresh(String, long)} 恒 true、{@link #bump(String)} 无副作用。
     */
    public ConfigRevisionGate(StringRedisTemplate redis, String keyPrefix) {
        this.redis = redis;
        this.keyPrefix = keyPrefix == null ? DEFAULT_KEY_PREFIX : keyPrefix;
    }

    /** 构造无 Redis 的 no-op 栅栏，供 standalone 与不关心跨实例传播的测试装配。 */
    public static ConfigRevisionGate noOp() {
        return new ConfigRevisionGate(null, DEFAULT_KEY_PREFIX);
    }

    /** 是否接入 Redis 版本信号；false 时调用方须用 DB 变更日志自证新鲜（读路径兜底）。 */
    public boolean isEnabled() {
        return redis != null;
    }

    /**
     * 读取某 kind 的权威版本号。Redis 不可用或值非法时 fail-open 返回 0。
     */
    public long version(String kind) {
        if (redis == null) {
            return 0L;
        }
        try {
            String raw = redis.opsForValue().get(key(kind));
            return raw == null ? 0L : Long.parseLong(raw);
        } catch (RuntimeException e) {
            log.warn("[ConfigRevisionGate] 读取版本失败，按 0 放行 kind={}: {}", kind, e.getMessage());
            return 0L;
        }
    }

    /**
     * 写路径：某 kind 的数据落库成功后递增其版本号。失败只记 WARN，不阻断已完成的写入。
     * 版本只增不减，重复递增至多导致其它实例多做一次重载。
     */
    public void bump(String kind) {
        if (redis == null) {
            return;
        }
        try {
            redis.opsForValue().increment(key(kind));
        } catch (RuntimeException e) {
            log.warn("[ConfigRevisionGate] 递增版本失败（写入继续，跨实例刷新可能延迟）kind={}: {}",
                    kind, e.getMessage());
        }
    }

    /**
     * 读路径入口：判断调用方持有的 {@code observed} 是否已是该 kind 的最新版本。
     *
     * @return {@code true} = 已最新，无需重载；{@code false} = Redis 版本更高，调用方必须重载对应镜像。
     *         无 Redis 或 Redis 故障时恒返回 {@code true}，保证读路径不阻断。
     */
    public boolean ensureFresh(String kind, long observed) {
        return version(kind) <= observed;
    }

    /** 完整版本键。 */
    private String key(String kind) {
        return keyPrefix + kind;
    }
}
