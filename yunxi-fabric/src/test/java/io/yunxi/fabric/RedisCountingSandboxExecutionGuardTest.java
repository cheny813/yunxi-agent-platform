package io.yunxi.fabric;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.agentscope.harness.agent.IsolationScope;
import io.agentscope.harness.agent.sandbox.SandboxIsolationKey;
import io.agentscope.harness.agent.sandbox.SandboxLease;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.data.redis.core.script.DefaultRedisScript;

/** Redis 计数守卫：原子 INCR 获取、上限判定、CRLF 租约释放。mock 模板纯单元验证。 */
class RedisCountingSandboxExecutionGuardTest {

    @SuppressWarnings("unchecked")
    private StringRedisTemplate redis() {
        return mock(StringRedisTemplate.class);
    }

    private SandboxIsolationKey key() {
        return SandboxIsolationKey.resolve(IsolationScope.AGENT, null, "agent-count").get();
    }

    @Test
    @SuppressWarnings("unchecked")
    void acquireReturnsLeaseWhenUnderLimit() throws Exception {
        StringRedisTemplate redis = redis();
        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class))).thenReturn(1L);
        RedisCountingSandboxExecutionGuard guard =
                new RedisCountingSandboxExecutionGuard(redis, "p:", 3, 100L, 10L);

        SandboxLease lease = guard.tryEnter(key());

        assertNotNull(lease);
        verify(redis).execute(any(DefaultRedisScript.class), anyList(), any(Object[].class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void acquireRetriesUntilSlotFree() throws Exception {
        StringRedisTemplate redis = redis();
        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class)))
                .thenReturn(0L, 0L, 1L);
        RedisCountingSandboxExecutionGuard guard =
                new RedisCountingSandboxExecutionGuard(redis, "p:", 1, 500L, 10L);

        SandboxLease lease = guard.tryEnter(key());

        assertNotNull(lease);
        verify(redis, atLeast(3)).execute(any(RedisScript.class), anyList(), any(Object[].class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void closeReleasesThroughAtomicScript() throws Exception {
        StringRedisTemplate redis = redis();
        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class))).thenReturn(1L, 1L);
        RedisCountingSandboxExecutionGuard guard =
                new RedisCountingSandboxExecutionGuard(redis, "p:", 3, 100L, 10L);

        SandboxLease lease = guard.tryEnter(key());
        lease.close();

        verify(redis, atLeast(2)).execute(any(RedisScript.class), anyList(), any(Object[].class));
    }
}
