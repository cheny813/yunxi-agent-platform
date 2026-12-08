package io.yunxi.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import io.agentscope.core.agent.RuntimeContext;
import io.yunxi.definition.TenantStatus;
import io.yunxi.runtime.tenant.InvocationContext;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * AG-UI 身份快照：Filter 在请求线程产出的完整身份经 RuntimeContext 跨异步线程传递，
 * adapter 在 run 入口显式还原并绑定，替代散点解析与 TenantContext.withTenant。
 */
class AguiIdentitySnapshotTest {

    @AfterEach
    void clear() {
        InvocationContext.clear();
    }

    @Test
    void fullIdentityRoundTripsThroughRuntimeContext() {
        InvocationContext original = new InvocationContext(
                "t1", TenantStatus.ACTIVE, "u-1", "app-1", "trace-1", Map.of("scope", "read"));

        RuntimeContext runtimeContext = RuntimeContext.builder().userId("u-1")
                .put(AguiIdentitySnapshot.KEY, AguiIdentitySnapshot.serialize(original))
                .build();

        InvocationContext restored = AguiIdentitySnapshot.from(runtimeContext);
        assertEquals(original, restored, "完整身份须原样跨 AG-UI 异步线程传递");
    }

    @Test
    void absentSnapshotReturnsNull() {
        assertNull(AguiIdentitySnapshot.from(RuntimeContext.builder().userId("u").build()),
                "无快照时返回 null，adapter 维持 fail-open 入口闸门");
    }

}
