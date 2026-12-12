package io.yunxi.app;

import static org.assertj.core.api.Assertions.assertThat;

import io.agentscope.core.util.JsonUtils;
import io.agentscope.durable.DurableJson;
import io.yunxi.definition.TenantStatus;
import io.yunxi.runtime.tenant.InvocationContext;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 验证身份在 Durable 会话元数据中的编解码往返：worker 执行与恢复共用同一持久化载体。 */
class DurableSessionIdentityTest {

    @Test
    void roundTripsInvocationThroughSessionMetadata() {
        InvocationContext identity = new InvocationContext(
                "t-1", TenantStatus.SUSPENDED, "user-1", "app-1", "trace-1",
                Map.of("scope", "read"));

        var metadata = DurableSessionIdentity.toMetadata(identity);
        InvocationContext restored = DurableSessionIdentity.invocation(metadata);

        assertThat(restored).isNotNull();
        assertThat(restored.tenantId()).isEqualTo("t-1");
        assertThat(restored.tenantStatus()).isEqualTo(TenantStatus.SUSPENDED);
        assertThat(restored.userId()).isEqualTo("user-1");
        assertThat(restored.appId()).isEqualTo("app-1");
        assertThat(restored.traceId()).isEqualTo("trace-1");
        assertThat(restored.authClaims()).containsEntry("scope", "read");
    }

    @Test
    void nullIdentityMapsToBlankMetadataAndBack() {
        assertThat(DurableSessionIdentity.invocation(null)).isNull();
        assertThat(DurableSessionIdentity.invocation(DurableJson.value(null))).isNull();
        assertThat(DurableSessionIdentity.toMetadata(null)).isEqualTo(DurableJson.value(null));
    }

    @Test
    void toleratesMissingFieldsWithFrameworkDefaults() {
        String payload = JsonUtils.getJsonCodec().toJson(Map.of(
                "invocation", Map.of("tenantId", "t-2", "tenantStatus", "ACTIVE")));
        var metadata = DurableJson.parse(payload);

        InvocationContext restored = DurableSessionIdentity.invocation(metadata);

        assertThat(restored).isNotNull();
        assertThat(restored.tenantId()).isEqualTo("t-2");
        assertThat(restored.tenantStatus()).isEqualTo(TenantStatus.ACTIVE);
        assertThat(restored.userId()).isNull();
        assertThat(restored.authClaims()).isEmpty();
    }

    /** 元数据经 Durable wire（JSON 序列化）往返后仍可恢复。 */
    @Test
    void metadataSurvivesDurableWireRoundTrip() {
        InvocationContext identity = new InvocationContext(
                "t-1", TenantStatus.ACTIVE, "user-1", null, null, Map.of());
        String json = JsonUtils.getJsonCodec().toJson(DurableSessionIdentity.toMetadata(identity));

        InvocationContext restored = DurableSessionIdentity.invocation(DurableJson.parse(json));

        assertThat(restored).isNotNull();
        assertThat(restored.tenantId()).isEqualTo("t-1");
        assertThat(restored.userId()).isEqualTo("user-1");
    }
}
