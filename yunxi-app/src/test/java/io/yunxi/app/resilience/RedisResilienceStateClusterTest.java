package io.yunxi.app.resilience;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

/**
 * Redis Cluster 安全契约：熔断状态机的 Lua 脚本必须显式声明全部 KEYS，且同一次操作的 key 共享 hash tag
 * 落在同一 slot——否则 Cluster 下 CROSSSLOT 被 catch 吞掉，限流/熔断静默失效。
 */
class RedisResilienceStateClusterTest {

    @SuppressWarnings("unchecked")
    private static ObjectProvider<StringRedisTemplate> provider(StringRedisTemplate redis) {
        ObjectProvider<StringRedisTemplate> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(redis);
        return provider;
    }

    @Test
    @SuppressWarnings("unchecked")
    void circuitCheck_declaresFourKeysWithSameHashTag() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ArgumentCaptor<List<String>> keys = ArgumentCaptor.forClass(List.class);
        when(redis.execute(any(RedisScript.class), keys.capture(), anyString())).thenReturn(1L);

        new RedisResilienceState(provider(redis)).isCircuitOpen("tenant-a");

        assertThat(keys.getValue()).hasSize(4);
        assertThat(keys.getValue()).allSatisfy(k -> assertThat(k).contains("{tenant-a}"));
        assertThat(keys.getValue()).doesNotHaveDuplicates();
        // KEYS 顺序必须与两个 Lua 脚本的索引约定一致：success / failure / state / until。
        assertThat(keys.getValue().get(0)).endsWith(":success");
        assertThat(keys.getValue().get(1)).endsWith(":failure");
        assertThat(keys.getValue().get(2)).endsWith(":state");
        assertThat(keys.getValue().get(3)).endsWith(":until");
    }

    @Test
    @SuppressWarnings("unchecked")
    void recordOutcome_declaresFourKeysWithSameHashTag() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ArgumentCaptor<List<String>> keys = ArgumentCaptor.forClass(List.class);
        when(redis.execute(any(RedisScript.class), keys.capture(), anyString(), anyString(),
                anyString(), anyString(), anyString())).thenReturn(0L);

        new RedisResilienceState(provider(redis)).recordOutcome("tenant-a", true, 50, 5, 60);

        assertThat(keys.getValue()).hasSize(4);
        assertThat(keys.getValue()).allSatisfy(k -> assertThat(k).contains("{tenant-a}"));
        // state / until / success 三个 key 必须都在，脚本才能显式引用 KEYS[1..4]。
        assertThat(keys.getValue()).anySatisfy(k -> assertThat(k).endsWith(":success"));
        assertThat(keys.getValue()).anySatisfy(k -> assertThat(k).endsWith(":state"));
    }
}
