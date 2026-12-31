package io.yunxi.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import io.agentscope.core.message.Msg;
import io.yunxi.app.YunxiApplication;
import io.yunxi.observability.TraceQuery;
import io.yunxi.observability.TraceSummary;
import io.yunxi.observability.TraceStore;
import io.yunxi.runtime.ModelFactory;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.context.TestPropertySource;
import reactor.core.publisher.Flux;

/**
 * 轨迹采集全链路端到端（生产形状）：HTTP web 入口 → 执行内核 → 框架 OtelTracingMiddleware 产生
 * invoke_agent span → TraceStoreSpanProcessor 聚合 → TenantEnrichingTraceStore 补租户 → 落库 →
 * 管理面 tenantId 必填查询命中。
 *
 * <p>本类固定多租户轴关闭（默认单机形态，与本地 dev 启动一致）：该形态下身份 tenantId 为 null，
 * 出口须把空租户归一为 {@code defaultTenant}，否则轨迹落库为空串、被「tenantId 必填」查询红线
 * 永久隔离成不可查死数据（「跑过调用却查不到轨迹」）。模型经 {@code @Primary} 桩替换，
 * 不依赖任何真实大模型或 API Key。</p>
 */
@AutoConfigureRestTestClient
@SpringBootTest(classes = {YunxiApplication.class, TraceIngestFullChainE2eTest.StubModelConfig.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = {
        "yunxi.security.user-name=admin",
        "yunxi.security.user-password=test-secret",
        "yunxi.security.reset-admin-credential=true",
        "yunxi.intent.enabled=false"
})
class TraceIngestFullChainE2eTest {

    @LocalServerPort
    private int port;

    @Autowired
    private RestTestClient rest;

    @Autowired
    private TraceStore traceStore;

    /** 轨迹落库表（生产由部署期 SQL 创建）；测试库在用例前自建，幂等可重复执行。 */
    @Autowired
    private DataSource dataSource;

    @BeforeEach
    void createTraceTableIfAbsent() throws SQLException {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("DROP TABLE IF EXISTS yunxi_trace");
            statement.execute("CREATE TABLE yunxi_trace ("
                    + "trace_id VARCHAR(128) NOT NULL, "
                    + "tenant_id VARCHAR(128) NOT NULL, "
                    + "user_id VARCHAR(255) NOT NULL, "
                    + "session_id VARCHAR(255) NOT NULL, "
                    + "created_at VARCHAR(40) NOT NULL, "
                    + "spans_json TEXT NOT NULL, "
                    + "span_count INT NOT NULL, "
                    + "status VARCHAR(16) NOT NULL DEFAULT 'OK', "
                    + "error_count INT NOT NULL DEFAULT 0, "
                    + "duration_ms BIGINT NOT NULL DEFAULT 0, "
                    + "root_error VARCHAR(500) NOT NULL DEFAULT '', "
                    + "entry_name VARCHAR(255) NOT NULL DEFAULT '', "
                    + "source VARCHAR(32) NOT NULL DEFAULT 'agent', "
                    + "PRIMARY KEY (trace_id))");
        }
    }

    /** 桩模型工厂：替换真实模型解析，Agent 轮次零外部依赖即可完整跑通。 */
    @TestConfiguration
    static class StubModelConfig {

        @Bean
        @Primary
        ModelFactory stubModelFactory() {
            return modelId -> new Model() {
                @Override
                public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools,
                        GenerateOptions options) {
                    return Flux.just(new ChatResponse("stub", List.of(), null, Map.of(), "stop"));
                }

                @Override
                public String getModelName() {
                    return modelId;
                }
            };
        }
    }

    @Test
    void chatTurnUnderTenantDisabledAxisIsQueryableByDefaultTenant() throws InterruptedException {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBasicAuth("admin", "test-secret");
        String body = "{\"protocol\":\"web\",\"agentId\":\"example-assistant\","
                + "\"userId\":\"u-trace-e2e\",\"sessionId\":\"s-trace-e2e\",\"text\":\"你好\"}";
        EntityExchangeResult<String> resp = rest.method(HttpMethod.POST)
        .uri("http://localhost:" + port + "/api/conversations")
        .headers(h -> h.addAll(headers))
        .body(body)
        .exchange().expectBody(String.class).returnResult();
        assertFalse(resp.getStatus().is4xxClientError(),
                "调用应触达 Agent 而非入口拒绝: " + resp.getResponseBody());

        // userId 经四协议统一解析器归一为认证主体（Basic 场景为 admin），请求体 userId 不参与查询，
        // 故按租户查询后断言记录字段，而非在查询条件里预设 userId。
        // 落库写入经有界异步队列，读到刚写入的轨迹是最终一致的：轮询等待写线程排干。
        List<TraceSummary> records = awaitQueryableTraces(
                new TraceQuery("default", null, null, null, null, 0, 50));
        assertFalse(records.isEmpty(),
                "多租户关闭形态下的调用轨迹应归属默认租户并可查（空租户轨迹是查询不可达的死数据）");
        for (TraceSummary record : records) {
            assertEquals("default", record.tenantId(), "空租户应归一为默认租户");
            assertTrue(record.spanCount() > 0, "轨迹应携带聚合 span");
        }
        assertTrue(records.stream().anyMatch(r -> r.userId() != null && !r.userId().isEmpty()),
                "轨迹应携带用户维度");
    }

    /** 轮询轨迹查询直至命中（异步落库最终一致），超时（5 秒）后返回空列表交由断言失败。 */
    private List<TraceSummary> awaitQueryableTraces(TraceQuery query) throws InterruptedException {
        for (int attempt = 0; attempt < 50; attempt++) {
            List<TraceSummary> records = traceStore.query(query);
            if (!records.isEmpty()) {
                return records;
            }
            Thread.sleep(100);
        }
        return List.of();
    }
}
