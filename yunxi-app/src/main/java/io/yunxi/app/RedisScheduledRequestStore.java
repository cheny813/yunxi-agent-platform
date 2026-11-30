package io.yunxi.app;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;

/**
 * cluster 模式调度请求存储：Redis Hash 存 agentId → 请求定义 JSON，全集群共享单一真相。
 *
 * <p>XXL-JOB admin 按 agentId 回调任一实例时，该实例都能从共享 Hash 读到定义；
 * cancel 也删除同一份定义，避免本地副本造成的"取消不生效"。
 *
 * <p>fail-open：Redis 不可用/序列化失败时仅 WARN，读写返回空/null——调度定义最终以共享 ConfigCenter
 * 的 AgentSpec 为准（`ScheduledJobExecutor.run` 重新解析），本地缓存失效不影响正确性。
 */
@Component
@ConditionalOnProperty(name = "yunxi.cluster.mode", havingValue = "cluster")
public class RedisScheduledRequestStore implements ScheduledRequestStore {

    /** 降级警告入口。 */
    private static final Logger log = LoggerFactory.getLogger(RedisScheduledRequestStore.class);
    /** 调度请求 Hash 键。 */
    private static final String HASH_KEY = "yunxi:scheduler:xxl:requests";

    /** JSON 序列化器。 */
    private final ObjectMapper mapper;
    /** 平台 Redis 模板延迟提供者。 */
    private final ObjectProvider<StringRedisTemplate> redisProvider;

    public RedisScheduledRequestStore(ObjectMapper mapper, ObjectProvider<StringRedisTemplate> redisProvider) {
        this.mapper = mapper;
        this.redisProvider = redisProvider;
    }

    @Override
    public void put(String agentId, ScheduledJobRequest request) {
        StringRedisTemplate redis = redisProvider.getIfAvailable();
        if (redis == null) {
            return;
        }
        try {
            redis.opsForHash().put(HASH_KEY, agentId, mapper.writeValueAsString(request));
        } catch (JsonProcessingException | RuntimeException e) {
            log.warn("[Scheduler] Redis 调度请求写入失败，fail-open agentId={}: {}", agentId, e.getMessage());
        }
    }

    @Override
    public ScheduledJobRequest get(String agentId) {
        StringRedisTemplate redis = redisProvider.getIfAvailable();
        if (redis == null) {
            return null;
        }
        try {
            Object json = redis.opsForHash().get(HASH_KEY, agentId);
            return json == null ? null : mapper.readValue(json.toString(), ScheduledJobRequest.class);
        } catch (JsonProcessingException | RuntimeException e) {
            log.warn("[Scheduler] Redis 调度请求读取失败，fail-open agentId={}: {}", agentId, e.getMessage());
            return null;
        }
    }

    @Override
    public boolean remove(String agentId) {
        StringRedisTemplate redis = redisProvider.getIfAvailable();
        if (redis == null) {
            return false;
        }
        try {
            return redis.opsForHash().delete(HASH_KEY, agentId) > 0;
        } catch (RuntimeException e) {
            log.warn("[Scheduler] Redis 调度请求删除失败，fail-open agentId={}: {}", agentId, e.getMessage());
            return false;
        }
    }

    @Override
    public void forEach(BiConsumer<String, ScheduledJobRequest> consumer) {
        StringRedisTemplate redis = redisProvider.getIfAvailable();
        if (redis == null) {
            return;
        }
        try {
            Map<Object, Object> entries = redis.opsForHash().entries(HASH_KEY);
            List<Map.Entry<Object, Object>> snapshot = new ArrayList<>(entries.entrySet());
            for (Map.Entry<Object, Object> entry : snapshot) {
                consumer.accept(entry.getKey().toString(),
                        mapper.readValue(entry.getValue().toString(), ScheduledJobRequest.class));
            }
        } catch (JsonProcessingException | RuntimeException e) {
            log.warn("[Scheduler] Redis 调度请求遍历失败，fail-open: {}", e.getMessage());
        }
    }

    @Override
    public int size() {
        StringRedisTemplate redis = redisProvider.getIfAvailable();
        if (redis == null) {
            return 0;
        }
        try {
            Long size = redis.opsForHash().size(HASH_KEY);
            return size == null ? 0 : size.intValue();
        } catch (RuntimeException e) {
            log.warn("[Scheduler] Redis 调度请求计数失败，fail-open: {}", e.getMessage());
            return 0;
        }
    }

    @Override
    public void clear() {
        StringRedisTemplate redis = redisProvider.getIfAvailable();
        if (redis == null) {
            return;
        }
        try {
            redis.delete(HASH_KEY);
        } catch (RuntimeException e) {
            log.warn("[Scheduler] Redis 调度请求清空失败，fail-open: {}", e.getMessage());
        }
    }
}
