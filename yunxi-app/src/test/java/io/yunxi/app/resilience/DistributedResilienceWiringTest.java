package io.yunxi.app.resilience;

import io.yunxi.runtime.middleware.ResilienceState;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 集群韧性装配验证：集群是唯一形态，Redis 共享状态后端必须无条件装配且是唯一实现。
 */
@SpringBootTest(properties = {
        "spring.data.redis.host=127.0.0.1",
        "spring.data.redis.port=6379",
        "llm.api-key=dummy",
        "yunxi.security.user-password=test-password",
        "yunxi.security.reset-admin-credential=true",
        "logging.level.root=ERROR"
})
class DistributedResilienceWiringTest {

    /** 韧性状态契约必须解析到唯一实现。 */
    @Autowired
    private ResilienceState resilienceState;

    @Test
    void redisBackendIsTheOnlyResilienceState() {
        assertNotNull(resilienceState, "必须装配 Redis 共享韧性状态后端");
        assertTrue(resilienceState instanceof RedisResilienceState, "集群唯一形态下应为 RedisResilienceState 实现");
    }
}
