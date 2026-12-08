package io.yunxi.fabric;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.connection.ReactiveRedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Redis Cluster 安全契约：总线主 key 与派生 key（:seq）必须共享 hash tag，
 * 否则 logTrim 的多 key delete 在 Cluster 下 CROSSSLOT 被吞，日志清理静默失效。
 */
class RedisMessageBusClusterTest {

    @Test
    void busKeyCarriesHashTagForCluster() throws ReflectiveOperationException {
        StringRedisTemplate template = mock(StringRedisTemplate.class);
        RedisConnectionFactory cf = mock(RedisConnectionFactory.class,
                withSettings().extraInterfaces(ReactiveRedisConnectionFactory.class));
        when(template.getConnectionFactory()).thenReturn(cf);
        RedisMessageBus bus = new RedisMessageBus(template, "yunxi:");

        java.lang.reflect.Method busKey = RedisMessageBus.class.getDeclaredMethod("busKey", String.class);
        busKey.setAccessible(true);
        String key = (String) busKey.invoke(bus, "channel-a");

        assertThat(key).contains("{channel-a}");
        assertThat(key + ":seq").as("主 key 与派生 seq key 必须同槽").contains("{channel-a}");
    }
}
