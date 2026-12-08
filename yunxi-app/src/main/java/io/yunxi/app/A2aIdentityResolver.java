package io.yunxi.app;

import com.fasterxml.jackson.core.JsonProcessingException;
import io.yunxi.runtime.Json;
import io.yunxi.runtime.tenant.InvocationContext;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * A2A 执行期身份解析：从入站 headers 中的服务端身份快照显式重建完整 {@link InvocationContext}。
 *
 * <p>框架 DefaultRequestHandler 在不可注入的 executor 线程上驱动 AgentRunner，HTTP 线程的
 * ThreadLocal 身份不会跨线程。快照由 {@link A2aController} 在同步准入后从 Filter 验签产物强制写入
 * （覆盖客户端同名头），是服务端可信身份事实。executor 线程据此还原身份，随 AgentCommand 下沉内核。
 * 不再逐头解析 tenant/user/app/trace——避免头名枚举不完整或 trace 头口径漂移导致身份不一致。</p>
 */
@Component
final class A2aIdentityResolver {

    /** 服务端身份快照头名（controller 强制写入，客户端同名值被覆盖）。 */
    static final String IDENTITY_HEADER = "X-Yunxi-Invocation";

    private final SnapshotReader reader;

    /** 默认实现：从 header 取 JSON 快照反序列化。 */
    A2aIdentityResolver() {
        this(A2aIdentityResolver::deserialize);
    }

    /** 测试注入点：可替换为自定义快照读取策略。 */
    A2aIdentityResolver(SnapshotReader reader) {
        this.reader = reader;
    }

    /** 从入站 headers 还原服务端身份快照。 */
    InvocationContext resolve(Map<String, String> headers) {
        String snapshot = headers == null ? null : headers.get(IDENTITY_HEADER);
        return snapshot == null ? null : reader.read(snapshot);
    }

    /** 把完整身份序列化为可放入 header 的紧凑 JSON。 */
    static String serialize(InvocationContext identity) {
        try {
            return Json.objectMapper().writeValueAsString(identity);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("A2A identity snapshot serialization failed", e);
        }
    }

    private static InvocationContext deserialize(String snapshot) {
        try {
            return Json.objectMapper().readValue(snapshot, InvocationContext.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("A2A identity snapshot deserialization failed", e);
        }
    }

    /** 快照读取策略。 */
    @FunctionalInterface
    interface SnapshotReader {
        InvocationContext read(String snapshot);
    }
}
