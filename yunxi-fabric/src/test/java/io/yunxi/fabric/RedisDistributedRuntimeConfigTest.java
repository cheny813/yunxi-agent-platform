package io.yunxi.fabric;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.agentscope.extensions.redis.state.RedisAgentStateStore;
import io.agentscope.harness.agent.filesystem.remote.store.InMemoryStore;
import io.lettuce.core.RedisClient;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

// 装配必须使用全局 Lettuce 连接工厂，绝不自建 Jedis 客户端。
// 框架 LettuceClientAdapter.of(RedisClient) 在构建期会同步调用 redisClient.connect().sync()，
// 故此处打桩该连接链（不连真实 Redis），仅断言装配的类型与来源。
class RedisDistributedRuntimeConfigTest {

    @Test
    void wiringUsesGlobalLettuceFactoryNotSelfManagedJedis() {
        LettuceConnectionFactory lcf = mock(LettuceConnectionFactory.class);
        RedisClient redisClient = mock(RedisClient.class);
        StatefulRedisConnection<String, String> conn = mock(StatefulRedisConnection.class);
        RedisCommands<String, String> commands = mock(RedisCommands.class);
        when(redisClient.connect()).thenReturn(conn);
        when(conn.sync()).thenReturn(commands);
        StringRedisTemplate template = mock(StringRedisTemplate.class);
        when(template.getConnectionFactory()).thenReturn(lcf);
        when(lcf.getNativeClient()).thenReturn(redisClient);

        RedisDistributedRuntimeConfig config =
                new RedisDistributedRuntimeConfig(template, "agentscope:session:", new InMemoryStore());

        assertNotNull(config.distributedStore(), "DistributedStore must be assembled");
        assertInstanceOf(
                RedisAgentStateStore.class,
                config.distributedStore().agentStateStore(),
                "agentStateStore must be framework-native RedisAgentStateStore (global Lettuce)");
        assertInstanceOf(
                InMemoryStore.class,
                config.distributedStore().baseStore(),
                "baseStore must be the externally injected unified BaseStore, not a Redis-backed store");
        assertInstanceOf(InMemoryStore.class, config.sharedChunkStore());
    }

    @Test
    void throwsWhenGlobalFactoryIsNotLettuce() {
        RedisConnectionFactory cf = mock(RedisConnectionFactory.class);
        StringRedisTemplate template = mock(StringRedisTemplate.class);
        when(template.getConnectionFactory()).thenReturn(cf);

        IllegalStateException ex =
                assertThrows(
                        IllegalStateException.class,
                        () -> new RedisDistributedRuntimeConfig(template, "agentscope:session:", new InMemoryStore()));
        assertTrue(
                ex.getMessage().contains("LettuceConnectionFactory"),
                "non-Lettuce factory must throw a clear IllegalStateException naming LettuceConnectionFactory");
    }
}
