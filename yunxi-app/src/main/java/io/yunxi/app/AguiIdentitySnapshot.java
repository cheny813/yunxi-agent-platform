package io.yunxi.app;

import com.fasterxml.jackson.core.JsonProcessingException;
import io.agentscope.core.agent.RuntimeContext;
import io.yunxi.runtime.Json;
import io.yunxi.runtime.tenant.InvocationContext;

/**
 * AG-UI 身份快照：Filter 在请求线程产出的完整 {@link InvocationContext} 经 RuntimeContext
 * 跨异步线程传递到 adapter.run()，避免各协议入口散点解析 tenant/user/app 造成身份漂移。
 *
 * <p>与 A2A 身份快照同构：身份走协议数据显式通道，不依赖 ThreadLocal 跨线程；
 * 无快照时返回 null，入口闸门维持 fail-open 语义。</p>
 */
final class AguiIdentitySnapshot {

    /** RuntimeContext 中的身份快照 key。 */
    static final String KEY = "yunxi.invocationContext";

    private AguiIdentitySnapshot() {}

    /** 把完整身份序列化为 RuntimeContext 可承载的字符串。 */
    static String serialize(InvocationContext identity) {
        try {
            return Json.objectMapper().writeValueAsString(identity);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("AG-UI identity snapshot serialization failed", e);
        }
    }

    /** 从 RuntimeContext 还原服务端身份快照；缺失时返回 null。 */
    static InvocationContext from(RuntimeContext runtimeContext) {
        Object raw = runtimeContext == null ? null : runtimeContext.get(KEY);
        return raw instanceof String snapshot ? fromSnapshot(snapshot) : null;
    }

    /** 从快照字符串还原服务端身份（供 Filter 写入 request attribute 后跨线程池读取）。 */
    static InvocationContext fromSnapshot(String snapshot) {
        if (snapshot == null || snapshot.isBlank()) {
            return null;
        }
        try {
            return Json.objectMapper().readValue(snapshot, InvocationContext.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("AG-UI identity snapshot deserialization failed", e);
        }
    }
}
