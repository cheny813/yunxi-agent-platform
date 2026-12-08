package io.yunxi.app.im;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.lang.reflect.Method;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisConnectionFactory;

/**
 * Redis Cluster 安全契约：微信账号的 5 个派生 key 必须共享 hash tag，
 * 否则 removeAccount 的一次多 key 删除在 Cluster 下 CROSSSLOT 被吞，账号状态残留。
 */
class RedisWeixinStateStoreClusterTest {

    @Test
    void allAccountKeysShareHashTag() throws Exception {
        RedisWeixinStateStore store = new RedisWeixinStateStore(mock(RedisConnectionFactory.class));
        String[] derived = {"cursorKey", "leaseKey", "ctxKey", "orderKey", "msgKey"};
        for (String name : derived) {
            Method m = RedisWeixinStateStore.class.getDeclaredMethod(name, String.class);
            m.setAccessible(true);
            String key = (String) m.invoke(store, "account-1");
            assertThat(key).as(name).contains("{account-1}");
        }
    }
}
