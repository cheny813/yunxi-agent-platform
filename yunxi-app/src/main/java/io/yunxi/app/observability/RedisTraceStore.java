package io.yunxi.app.observability;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.yunxi.observability.TraceQuery;
import io.yunxi.observability.TraceRecord;
import io.yunxi.observability.TraceStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 基于 Redis 的集群轨迹存储：cluster 模式下所有实例的轨迹写入同一键空间，智能平面任取一个实例都能读到。
 *
 * <p>数据结构：{@code yunxi:trace:data:<traceId>} 存 JSON 记录（30 天 TTL）；
 * {@code yunxi:trace:index} 用 ZSet 按 createdAt 排序存 traceId（score=epoch 秒），用于 {@code recentTraceIds}。
 * 同 traceId 幂等覆盖（记录覆盖 + index 用 ZADD 幂等更新 score）。
 *
 * <p>fail-open：Redis 不可用/序列化失败时，写操作仅 WARN，读操作返回空/null——轨迹是观测旁路，不阻断业务。
 * 仅 cluster 模式装配；standalone 用 {@code InMemoryTraceStore}。
 */
@Component
@ConditionalOnProperty(name = "yunxi.cluster.mode", havingValue = "cluster")
public class RedisTraceStore implements TraceStore {

    /** 轨迹降级警告入口。 */
    private static final Logger log = LoggerFactory.getLogger(RedisTraceStore.class);
    /** 轨迹数据键前缀。 */
    private static final String DATA_PREFIX = "yunxi:trace:data:";
    /** 轨迹时间索引 ZSet 键。 */
    private static final String INDEX_KEY = "yunxi:trace:index";
    /** 轨迹数据 TTL：30 天。 */
    private static final Duration TTL = Duration.ofDays(30);

    /** JSON 序列化器。 */
    private final ObjectMapper mapper;
    /** 平台 Redis 模板延迟提供者。 */
    private final ObjectProvider<StringRedisTemplate> redisProvider;

    /** 注入序列化器与 Redis 提供者构造轨迹存储；序列化器自注册 JSR310 模块。 */
    public RedisTraceStore(ObjectMapper mapper, ObjectProvider<StringRedisTemplate> redisProvider) {
        // TraceRecord 含 Instant：自注册 JSR310 模块，避免裸 mapper 静默丢轨迹（fail-open 掩盖错误）。
        this.mapper = mapper.copy().registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule());
        this.redisProvider = redisProvider;
    }

    /** 写入轨迹并更新时间索引；同 traceId 幂等覆盖。 */
    @Override
    public void record(TraceRecord record) {
        StringRedisTemplate redis = redisProvider.getIfAvailable();
        if (redis == null) {
            return;
        }
        try {
            String json = mapper.writeValueAsString(record);
            redis.opsForValue().set(DATA_PREFIX + record.traceId(), json, TTL);
            double score = record.createdAt() == null
                    ? System.currentTimeMillis() / 1000.0
                    : record.createdAt().getEpochSecond();
            redis.opsForZSet().add(INDEX_KEY, record.traceId(), score);
            redis.expire(INDEX_KEY, TTL);
        } catch (JsonProcessingException e) {
            log.warn("[Trace] 轨迹序列化失败，跳过 traceId={}: {}", record.traceId(), e.getMessage());
        } catch (RuntimeException e) {
            log.warn("[Trace] Redis 轨迹写入失败，fail-open 跳过 traceId={}: {}", record.traceId(), e.getMessage());
        }
    }

    /** 按 traceId 读取轨迹 JSON 并反序列化；不存在或失败返回 null。 */
    @Override
    public TraceRecord read(String traceId) {
        StringRedisTemplate redis = redisProvider.getIfAvailable();
        if (redis == null) {
            return null;
        }
        try {
            String json = redis.opsForValue().get(DATA_PREFIX + traceId);
            return json == null ? null : mapper.readValue(json, TraceRecord.class);
        } catch (JsonProcessingException | RuntimeException e) {
            log.warn("[Trace] Redis 轨迹读取失败，fail-open 返回 null traceId={}: {}", traceId, e.getMessage());
            return null;
        }
    }

    /** 扫描上限：轨迹索引无 tenant 分段，查询需逐条读后过滤，限制单次扫描防止无界 IO。 */
    private static final int QUERY_SCAN_LIMIT = 2000;

    /** 按租户 + 可选条件查询：从全局时间索引取候选 id，逐条读取后按条件过滤、时间倒序分页。 */
    @Override
    public List<TraceRecord> query(TraceQuery query) {
        StringRedisTemplate redis = redisProvider.getIfAvailable();
        if (redis == null) {
            return List.of();
        }
        try {
            Set<String> ids = redis.opsForZSet().reverseRange(INDEX_KEY, 0, QUERY_SCAN_LIMIT - 1L);
            if (ids == null || ids.isEmpty()) {
                return List.of();
            }
            List<TraceRecord> matched = new ArrayList<>();
            for (String id : ids) {
                String json = redis.opsForValue().get(DATA_PREFIX + id);
                if (json == null) {
                    continue;
                }
                TraceRecord record = mapper.readValue(json, TraceRecord.class);
                if (query.matches(record)) {
                    matched.add(record);
                }
            }
            matched.sort((a, b) -> {
                if (a.createdAt() == null) return b.createdAt() == null ? 0 : 1;
                if (b.createdAt() == null) return -1;
                return b.createdAt().compareTo(a.createdAt());
            });
            int from = Math.min(query.offset(), matched.size());
            int to = Math.min(from + query.limit(), matched.size());
            return List.copyOf(matched.subList(from, to));
        } catch (JsonProcessingException | RuntimeException e) {
            log.warn("[Trace] Redis 轨迹查询失败，fail-open 返回空: tenant={}: {}", query.tenantId(), e.getMessage());
            return List.of();
        }
    }

    /** 从 ZSet 倒序取最近 limit 个 traceId；失败返回空列表。 */
    @Override
    public List<String> recentTraceIds(int limit) {
        if (limit <= 0) {
            return List.of();
        }
        StringRedisTemplate redis = redisProvider.getIfAvailable();
        if (redis == null) {
            return List.of();
        }
        try {
            Set<String> ids = redis.opsForZSet().reverseRange(INDEX_KEY, 0, limit - 1L);
            return ids == null ? List.of() : new ArrayList<>(ids);
        } catch (RuntimeException e) {
            log.warn("[Trace] Redis 轨迹索引读取失败，fail-open 返回空: {}", e.getMessage());
            return List.of();
        }
    }
}
