package io.yunxi.app.observability;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.yunxi.observability.AuditEvent;
import io.yunxi.observability.AuditSink;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 基于 Redis 的集群审计汇点：cluster 模式下所有实例的审计事件写入同一 List，重启不丢（受 TTL 约束）。
 *
 * <p>复用平台全局 {@link StringRedisTemplate}，不私建连接。序列化用 Jackson（与项目其余 JSON 一致）。
 * 用 {@code LPUSH} 追加（新事件在前）+ {@code LTRIM} 近似裁剪控制内存，key 设 30 天 TTL 防无限增长。
 *
 * <p>fail-open：Redis 不可用或序列化失败时仅 WARN，不阻断业务调用（审计是旁路，不是控制流）。
 * 仅 cluster 模式装配；standalone 仍用 {@code InMemoryAuditSink} 供本地演示。
 */
@Component
@ConditionalOnProperty(name = "yunxi.cluster.mode", havingValue = "cluster")
public class RedisAuditSink implements AuditSink {

    /** 审计降级警告入口。 */
    private static final Logger log = LoggerFactory.getLogger(RedisAuditSink.class);
    /** 审计 List 键前缀：按租户分段，租户维度由 BPP 注入的 event.tenantId() 提供（未绑定走 _global）。 */
    private static final String AUDIT_KEY_PREFIX = "yunxi:audit:events:";

    /** 按租户构造审计 key，未绑定身份的事件归到 _global 段，不丢事件。 */
    private static String auditKey(AuditEvent event) {
        String tenant = event.tenantId();
        return AUDIT_KEY_PREFIX + (tenant == null || tenant.isEmpty() ? "_global" : tenant);
    }
    /** 审计保留上限（条数），防止无限增长。 */
    private static final long MAX_ENTRIES = 100_000L;
    /** 审计保留时长：30 天，兼顾排查需要与内存成本。 */
    private static final Duration TTL = Duration.ofDays(30);

    /** JSON 序列化器：与平台 ObjectMapper 行为一致。 */
    private final ObjectMapper mapper;
    /** 平台 Redis 模板延迟提供者。 */
    private final ObjectProvider<StringRedisTemplate> redisProvider;

    /** 注入序列化器与 Redis 提供者构造审计汇点；序列化器自注册 JSR310 模块以正确处理 Instant。 */
    public RedisAuditSink(ObjectMapper mapper, ObjectProvider<StringRedisTemplate> redisProvider) {
        // 审计事件含 Instant：裸 ObjectMapper 无 JSR310 模块会静默序列化失败（fail-open 丢审计），
        // 这里按 classpath 可用性自注册，保证任何装配路径都能正确落审计。
        this.mapper = mapper.copy().registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule());
        this.redisProvider = redisProvider;
    }

    /** 追加一条审计事件到 Redis List；失败仅 WARN，不影响业务。 */
    @Override
    public void emit(AuditEvent event) {
        StringRedisTemplate redis = redisProvider.getIfAvailable();
        if (redis == null) {
            return;
        }
        try {
            String json = mapper.writeValueAsString(event);
            String key = auditKey(event);
            redis.opsForList().leftPush(key, json);
            redis.opsForList().trim(key, 0, MAX_ENTRIES - 1);
            redis.expire(key, TTL);
        } catch (JsonProcessingException e) {
            log.warn("[Audit] 审计事件序列化失败，跳过: {}", e.getMessage());
        } catch (RuntimeException e) {
            log.warn("[Audit] Redis 审计写入失败，fail-open 跳过: {}", e.getMessage());
        }
    }
}
