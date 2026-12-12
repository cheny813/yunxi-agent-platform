package io.yunxi.app.tenant;

import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.TenantStorageMeter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * 基于平台全局 StringRedisTemplate 的租户存储计量（与 {@code TenantQuotaMiddleware} 同 Redis 后端，复用单一计数底座）。
 *
 * <p>计数键 {@code yunxi:tenant-storage:{tid}}：写入 INCR、删除 DECR，表示累计写入次数近似值，不是字节数。
 * 累计运行总量，不设置 TTL。Redis 不可用 / {@code StringRedisTemplate} 缺失 / {@code storageBytesLimit} 为 null /
 * tenant 为 null 时 fail-open 静默跳过，不阻断既有写入。
 *
 * <p>软告警：INCR 后若近似写入次数 > 配置阈值，发 WARN（不抛异常、不阻断写入）。阈值沿用旧配置键名
 * {@code storageBytesLimit}，但当前不表示已实测字节数；精确字节计量需要写入端与删除端都能回读实际字节数。
 */
@Component
public class RedisTenantStorageMeter implements TenantStorageMeter {

    /** 计量降级/软告警日志入口。 */
    private static final Logger log = LoggerFactory.getLogger(RedisTenantStorageMeter.class);
    /** 存储计量计数键模板：%s 替换为 tenantId。 */
    private static final String STORAGE_KEY = "yunxi:tenant-storage:%s";

    /** 配额覆盖唯一权威存储：用于解析 storageBytesLimit 软阈值。 */
    private final ConfigCenter configCenter;
    /** 平台 Redis 模板延迟提供者：缺失时 fail-open。 */
    private final ObjectProvider<StringRedisTemplate> redisProvider;

    /** 注入配置中心与 Redis 提供者构造计量器。 */
    public RedisTenantStorageMeter(ConfigCenter configCenter,
            ObjectProvider<StringRedisTemplate> redisProvider) {
        this.configCenter = configCenter;
        this.redisProvider = redisProvider;
    }

    /** 记录一次写入：计量计数 +1。 */
    @Override
    public void recordWrite(String tenantId) {
        adjust(tenantId, 1L);
    }

    /** 记录一次删除：计量计数 -1。 */
    @Override
    public void recordDelete(String tenantId) {
        adjust(tenantId, -1L);
    }

    /** 调整计量计数并做软阈值告警；tenant 为空/Redis 缺失/异常时 fail-open。 */
    private void adjust(String tenantId, long delta) {
        if (tenantId == null) {
            return;
        }
        StringRedisTemplate rt = redisProvider.getIfAvailable();
        if (rt == null) {
            return;
        }
        String key = storageKey(tenantId);
        try {
            Long after = delta > 0 ? rt.opsForValue().increment(key) : rt.opsForValue().decrement(key);
            if (after == null) {
                return;
            }
            Long limit = configCenter.getTenantQuotaConfig(tenantId)
                    .flatMap(config -> config.toQuota())
                    .map(tq -> tq.storageBytesLimit()).orElse(null);
            if (limit != null && after > limit) {
                log.warn("[TenantStorage] 租户 {} 近似写入次数 {} 已超软阈值 {}（非字节计量，仅观测不阻断）",
                        tenantId, after, limit);
            }
        } catch (RuntimeException e) {
            log.warn("[TenantStorage] Redis 计量失败，fail-open 跳过 key={}：{}", key, e.getMessage());
        }
    }

    /** 按 tenantId 构造计量计数键。 */
    private static String storageKey(String tenantId) {
        return String.format(STORAGE_KEY, tenantId);
    }
}
