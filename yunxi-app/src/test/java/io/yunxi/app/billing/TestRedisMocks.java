package io.yunxi.app.billing;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

/** 在内存 Map 上模拟 Redis INCRBY（<=0 删键）与 GET 语义，验证真实键名与增减量。 */
final class TestRedisMocks {

    final Map<String, Long> values = new ConcurrentHashMap<>();
    final StringRedisTemplate template = Mockito.mock(StringRedisTemplate.class);

    @SuppressWarnings("unchecked")
    TestRedisMocks() {
        Mockito.doAnswer(inv -> {
            java.util.List<String> keys = (java.util.List<String>) inv.getArguments()[1];
            Object[] allArgs = inv.getArguments();
            Object last = allArgs[allArgs.length - 1];
            long delta = last instanceof Object[] arr
                    ? Long.parseLong(String.valueOf(arr[0]))
                    : Long.parseLong(String.valueOf(last));
            String key = keys.get(0);
            Long updated = values.compute(key, (k, v) -> {
                long n = (v == null ? 0L : v) + delta;
                return n <= 0 ? null : n;
            });
            return updated == null ? 0L : updated;
        }).when(template).execute(Mockito.any(RedisScript.class), Mockito.anyList(),
                Mockito.any(Object[].class));

        ValueOperations<String, String> valueOps = Mockito.mock(ValueOperations.class);
        Mockito.when(valueOps.get(Mockito.anyString())).thenAnswer(inv -> {
            Long v = values.get(inv.getArgument(0));
            return v == null ? null : String.valueOf(v);
        });
        Mockito.when(template.opsForValue()).thenReturn(valueOps);
    }

    ObjectProvider<StringRedisTemplate> provider() {
        @SuppressWarnings("unchecked")
        ObjectProvider<StringRedisTemplate> provider = Mockito.mock(ObjectProvider.class);
        Mockito.when(provider.getIfAvailable()).thenReturn(template);
        return provider;
    }
}
