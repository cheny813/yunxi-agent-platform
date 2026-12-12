package io.yunxi.app;

import com.fasterxml.jackson.databind.JsonNode;
import io.agentscope.durable.DurableJson;
import io.yunxi.definition.TenantStatus;
import io.yunxi.runtime.tenant.InvocationContext;
import java.util.HashMap;
import java.util.Map;

/**
 * Durable 会话元数据编解码：把入站身份 {@link InvocationContext} 序列化进 Durable session
 * 元数据，并在 worker 执行 / 恢复时读回。
 *
 * <p>会话元数据是身份的持久化载体（设计约束：身份必须序列化进 Durable 的 turn/session 元数据，
 * 不得只依赖 ThreadLocal）。会话按 (namespace=租户, sessionId=会话) 归属单一用户 / 应用，
 * 身份在会话创建时由首个请求写入；租户与应用的实时准入校验在协议入口的 admit 阶段完成，
 * worker 侧身份只服务中间件上下文与审计关联。
 */
public final class DurableSessionIdentity {

    private DurableSessionIdentity() {}

    /** 身份在会话元数据中的字段名。 */
    public static final String FIELD = "invocation";

    /** 编码身份为会话元数据；identity 为 null 时写空元数据（多租户关闭 / 系统级调用）。 */
    public static JsonNode toMetadata(InvocationContext identity) {
        if (identity == null) {
            return DurableJson.value(null);
        }
        return DurableJson.value(Map.of(FIELD, encode(identity)));
    }

    /** 从会话元数据恢复身份；未写入或字段缺失时返回 null（调用方按无身份透传处理）。 */
    public static InvocationContext invocation(JsonNode metadata) {
        if (metadata == null || metadata.isNull()) {
            return null;
        }
        JsonNode node = metadata.path(FIELD);
        if (node.isMissingNode() || node.isNull()) {
            return null;
        }
        Map<String, String> claims = new HashMap<>();
        node.path("authClaims").fields().forEachRemaining(entry ->
                claims.put(entry.getKey(), entry.getValue().asText()));
        String status = text(node, "tenantStatus");
        return new InvocationContext(
                text(node, "tenantId"),
                status == null ? TenantStatus.ACTIVE : TenantStatus.valueOf(status),
                text(node, "userId"),
                text(node, "appId"),
                text(node, "traceId"),
                claims);
    }

    private static Map<String, Object> encode(InvocationContext identity) {
        Map<String, Object> encoded = new HashMap<>();
        encoded.put("tenantId", emptyIfNull(identity.tenantId()));
        encoded.put("tenantStatus", identity.tenantStatus().name());
        encoded.put("userId", emptyIfNull(identity.userId()));
        encoded.put("appId", emptyIfNull(identity.appId()));
        encoded.put("traceId", emptyIfNull(identity.traceId()));
        encoded.put("authClaims", identity.authClaims() == null ? Map.of() : identity.authClaims());
        return encoded;
    }

    /** 把可空字符串归一为空串，便于写入会话元数据。 */
    private static String emptyIfNull(String value) {
        return value == null ? "" : value;
    }

    /** 读取 JSON 字段并归一为空值，空白字符串按缺失处理。 */
    private static String text(JsonNode node, String field) {
        String value = node.path(field).asText(null);
        return value == null || value.isBlank() ? null : value;
    }
}
