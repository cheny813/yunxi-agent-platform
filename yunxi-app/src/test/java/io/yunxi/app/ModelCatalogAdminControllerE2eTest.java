package io.yunxi.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpHandler;
import io.yunxi.observability.AdminAuditEvent;
import io.yunxi.observability.AdminAuditSink;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * 模型目录 / 租户绑定管理端 HTTP 级契约：统一认证（未认证 401）、目录与绑定 CRUD（真实
 * PostgreSQL ConfigCenter）、掩码回显（响应不含明文 key）、保存期校验拒绝坏配置（400）、
 * 删除被绑定条目保护（400 指出引用租户）、连通性测试真实调用（本地 OpenAI 兼容假端点）、
 * 管理操作审计（action=model.catalog.change / model.binding.change，payload 无明文 key）。
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "yunxi.security.user-name=admin",
        "yunxi.security.user-password=test-secret",
        "yunxi.security.reset-admin-credential=true"
})
class ModelCatalogAdminControllerE2eTest {

    private static final String CATALOG_URL = "/v1/admin/model-catalog";
    private static final String BINDING_URL = "/v1/admin/model-bindings";
    private static final String PLAINTEXT_KEY = "sk-t5-secret-1234abcd";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AdminAuditSink auditSink;

    private HttpServer fakeOpenAiServer;
    private int fakePort;

    @BeforeEach
    void cleanConfigTable() throws Exception {
        startFakeOpenAiEndpoint();
        try (var conn = java.sql.DriverManager.getConnection(
                "jdbc:postgresql://127.0.0.1:5432/yunxi_test_config", "postgres", "postgres");
             var st = conn.createStatement()) {
            st.execute("DELETE FROM yunxi_config WHERE kind IN ('model_catalog','model_binding')");
            st.execute("DELETE FROM yunxi_config_change_log WHERE kind IN ('model_catalog','model_binding')");
        }
    }

    @AfterEach
    void stopFakeServer() {
        if (fakeOpenAiServer != null) {
            fakeOpenAiServer.stop(0);
        }
    }

    @Test
    void adminRequiresAuthentication() throws Exception {
        mockMvc.perform(get(CATALOG_URL)).andExpect(status().isUnauthorized());
        mockMvc.perform(get(BINDING_URL)).andExpect(status().isUnauthorized());
    }

    @Test
    void catalogCrud_roundTrip_maskedResponse() throws Exception {
        mockMvc.perform(post(CATALOG_URL).with(httpBasic("admin", "test-secret"))
                        .contentType("application/json")
                        .content("""
                                {"logicalName":"t5-flash","provider":"openai-compatible",
                                 "modelName":"qwen3.8-flash","baseUrl":"http://127.0.0.1:%d/v1",
                                 "apiKey":"%s","type":"llm","costTier":"cheap","contextWindow":32768}
                                """.formatted(fakePort, PLAINTEXT_KEY)))
                .andExpect(status().isOk());

        MvcResult list = mockMvc.perform(get(CATALOG_URL).with(httpBasic("admin", "test-secret")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.logicalName == 't5-flash')].maskedApiKey").exists())
                .andReturn();
        String body = list.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(body).doesNotContain(PLAINTEXT_KEY).contains("t5-flash");
    }

    @Test
    void catalogSave_openAiCompatibleWithoutExplicitSource_rejected() throws Exception {
        // openai-compatible 只是自定义条目的标记：无显式 apiKey/baseUrl 时翻译层会生成
        // 框架不存在的 providerId（openai-compatible:<model>），保存期必须拒绝。
        mockMvc.perform(post(CATALOG_URL).with(httpBasic("admin", "test-secret"))
                        .contentType("application/json")
                        .content("""
                                {"logicalName":"t5-ghost-provider","provider":"openai-compatible",
                                 "modelName":"m","baseUrlEnv":"OPENAI_BASE_URL","apiKeyEnv":"OPENAI_API_KEY",
                                 "type":"llm","costTier":"standard","contextWindow":32768}
                                """))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get(CATALOG_URL).with(httpBasic("admin", "test-secret")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.logicalName == 't5-ghost-provider')]").isEmpty());
    }

    @Test
    void catalogSave_blankOptionalFields_treatedAsAbsent() throws Exception {
        // 管理端表单未填字段提交空串：空串按未声明处理，不得触发「二选一」冲突。
        mockMvc.perform(post(CATALOG_URL).with(httpBasic("admin", "test-secret"))
                        .contentType("application/json")
                        .content("""
                                {"logicalName":"t5-blank-key","provider":"openai",
                                 "modelName":"qwen4-max","baseUrl":"","baseUrlEnv":"",
                                 "apiKey":"","apiKeyEnv":"OPENAI_API_KEY","type":"llm",
                                 "costTier":"standard","contextWindow":32768}
                                """))
                .andExpect(status().isOk());

        // 显式端点条目在表单里带空的端点来源字段，同样必须保存成功。
        mockMvc.perform(post(CATALOG_URL).with(httpBasic("admin", "test-secret"))
                        .contentType("application/json")
                        .content("""
                                {"logicalName":"t5-blank-base-url-env","provider":"openai-compatible",
                                 "modelName":"m","baseUrl":"http://127.0.0.1:%d/v1","baseUrlEnv":"",
                                 "apiKey":"%s","type":"llm","costTier":"standard","contextWindow":8192}
                                """.formatted(fakePort, PLAINTEXT_KEY)))
                .andExpect(status().isOk());
    }

    @Test
    void catalogBaseUrlEnv_roundTrip_andRejectedWhenCombinedWithBaseUrl() throws Exception {
        // 端点来源声明为环境变量名的条目（env-based 形态）：列表接口必须回显该来源名。
        mockMvc.perform(post(CATALOG_URL).with(httpBasic("admin", "test-secret"))
                        .contentType("application/json")
                        .content("""
                                {"logicalName":"t5-env-endpoint","provider":"openai",
                                 "modelName":"qwen4-max","baseUrlEnv":"OPENAI_BASE_URL",
                                 "apiKeyEnv":"OPENAI_API_KEY","type":"llm","costTier":"standard",
                                 "contextWindow":32768}
                                """))
                .andExpect(status().isOk());

        MvcResult list = mockMvc.perform(get(CATALOG_URL).with(httpBasic("admin", "test-secret")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.logicalName == 't5-env-endpoint')]").exists())
                .andReturn();
        assertThat(list.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .contains("\"baseUrlEnv\":\"OPENAI_BASE_URL\"");

        // 显式端点与端点来源声明二选一：同时给出必须拒绝且不入库。
        mockMvc.perform(post(CATALOG_URL).with(httpBasic("admin", "test-secret"))
                        .contentType("application/json")
                        .content("""
                                {"logicalName":"t5-env-conflict","provider":"openai-compatible",
                                 "modelName":"m","baseUrl":"http://127.0.0.1:%d/v1",
                                 "baseUrlEnv":"OPENAI_BASE_URL","apiKey":"k","type":"llm"}
                                """.formatted(fakePort)))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get(CATALOG_URL).with(httpBasic("admin", "test-secret")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.logicalName == 't5-env-conflict')]").isEmpty());
    }

    @Test
    void catalogSaveValidation_rejectsBadEntries() throws Exception {
        // 缺 modelName
        mockMvc.perform(post(CATALOG_URL).with(httpBasic("admin", "test-secret"))
                        .contentType("application/json")
                        .content("{\"logicalName\":\"bad1\",\"provider\":\"openai-compatible\",\"type\":\"llm\"}"))
                .andExpect(status().isBadRequest());
        // 自定义条目（带 baseUrl）provider 非 openai-compatible
        mockMvc.perform(post(CATALOG_URL).with(httpBasic("admin", "test-secret"))
                        .contentType("application/json")
                        .content("""
                                {"logicalName":"bad2","provider":"ollama","modelName":"m",
                                 "baseUrl":"http://127.0.0.1:%d/v1","apiKey":"k","type":"llm"}
                                """))
                .andExpect(status().isBadRequest());
        // apiKey 与 apiKeyEnv 同时出现
        mockMvc.perform(post(CATALOG_URL).with(httpBasic("admin", "test-secret"))
                        .contentType("application/json")
                        .content("""
                                {"logicalName":"bad3","provider":"openai-compatible","modelName":"m",
                                 "baseUrl":"http://127.0.0.1:%d/v1","apiKey":"k","apiKeyEnv":"X","type":"llm"}
                                """))
                .andExpect(status().isBadRequest());
        // 逻辑名含框架保留字符 @
        mockMvc.perform(post(CATALOG_URL).with(httpBasic("admin", "test-secret"))
                        .contentType("application/json")
                        .content("""
                                {"logicalName":"bad@4","provider":"openai-compatible","modelName":"m",
                                 "baseUrl":"http://127.0.0.1:%d/v1","apiKey":"k","type":"llm"}
                                """))
                .andExpect(status().isBadRequest());
    }

    @Test
    void deleteProtected_whenBindingReferences() throws Exception {
        mockMvc.perform(post(CATALOG_URL).with(httpBasic("admin", "test-secret"))
                        .contentType("application/json")
                        .content("""
                                {"logicalName":"t5-protected","provider":"openai-compatible",
                                 "modelName":"m","baseUrl":"http://127.0.0.1:%d/v1",
                                 "apiKey":"%s","type":"llm","costTier":"standard","contextWindow":8192}
                                """.formatted(fakePort, PLAINTEXT_KEY)))
                .andExpect(status().isOk());
        mockMvc.perform(post(BINDING_URL).with(httpBasic("admin", "test-secret"))
                        .contentType("application/json")
                        .content("{\"tenantId\":\"tenant-x\",\"modelLogicalName\":\"t5-protected\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(delete(CATALOG_URL + "/t5-protected").with(httpBasic("admin", "test-secret")))
                .andExpect(status().isBadRequest());

        mockMvc.perform(delete(BINDING_URL + "/tenant-x").with(httpBasic("admin", "test-secret")))
                .andExpect(status().isOk());
        mockMvc.perform(delete(CATALOG_URL + "/t5-protected").with(httpBasic("admin", "test-secret")))
                .andExpect(status().isOk());
    }

    @Test
    void bindingCrud_roundTrip_unknownModelRejected() throws Exception {
        mockMvc.perform(post(BINDING_URL).with(httpBasic("admin", "test-secret"))
                        .contentType("application/json")
                        .content("{\"tenantId\":\"tenant-y\",\"modelLogicalName\":\"t5-no-such\"}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post(CATALOG_URL).with(httpBasic("admin", "test-secret"))
                        .contentType("application/json")
                        .content("""
                                {"logicalName":"t5-bindable","provider":"openai-compatible",
                                 "modelName":"m","baseUrl":"http://127.0.0.1:%d/v1",
                                 "apiKey":"%s","type":"llm","costTier":"cheap","contextWindow":8192}
                                """.formatted(fakePort, PLAINTEXT_KEY)))
                .andExpect(status().isOk());
        mockMvc.perform(post(BINDING_URL).with(httpBasic("admin", "test-secret"))
                        .contentType("application/json")
                        .content("{\"tenantId\":\"tenant-y\",\"modelLogicalName\":\"t5-bindable\"}"))
                .andExpect(status().isOk());
        MvcResult bindings = mockMvc.perform(get(BINDING_URL).with(httpBasic("admin", "test-secret")))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(bindings.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .contains("\"tenantId\":\"tenant-y\"").contains("\"modelLogicalName\":\"t5-bindable\"");

        mockMvc.perform(delete(BINDING_URL + "/tenant-y").with(httpBasic("admin", "test-secret")))
                .andExpect(status().isOk());
        MvcResult afterDelete = mockMvc.perform(get(BINDING_URL).with(httpBasic("admin", "test-secret")))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(afterDelete.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .doesNotContain("tenant-y");
    }

    @Test
    void connectivityTest_realCallAgainstLocalOpenAiCompatibleEndpoint() throws Exception {
        mockMvc.perform(post(CATALOG_URL + "/test").with(httpBasic("admin", "test-secret"))
                        .contentType("application/json")
                        .content("""
                                {"modelName":"qwen3.8-flash","baseUrl":"http://127.0.0.1:%d/v1",
                                 "apiKey":"%s"}
                                """.formatted(fakePort, PLAINTEXT_KEY)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true));
    }

    @Test
    void localProviderEntry_withoutEndpointOrKey_isSavable() throws Exception {
        // 本地 provider 条目（如 ollama）没有 OpenAI 兼容端点也没有密钥，三者皆空必须允许保存。
        mockMvc.perform(post(CATALOG_URL).with(httpBasic("admin", "test-secret"))
                        .contentType("application/json")
                        .content("""
                                {"logicalName":"t5-local","provider":"ollama","modelName":"bge-m3:latest",
                                 "type":"embedding","costTier":"standard","contextWindow":0}
                                """))
                .andExpect(status().isOk());
        mockMvc.perform(get(CATALOG_URL).with(httpBasic("admin", "test-secret")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.logicalName == 't5-local')].provider").exists());
    }

    @Test
    void connectivityTest_rejectedForNonOpenAiCompatibleProvider() throws Exception {
        mockMvc.perform(post(CATALOG_URL + "/test").with(httpBasic("admin", "test-secret"))
                        .contentType("application/json")
                        .content("""
                                {"modelName":"bge-m3:latest","baseUrl":"http://127.0.0.1:%d/v1",
                                 "provider":"ollama"}
                                """.formatted(fakePort)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void saveWithUnreachableEndpoint_rejected400_notStored() throws Exception {
        mockMvc.perform(post(CATALOG_URL).with(httpBasic("admin", "test-secret"))
                        .contentType("application/json")
                        .content("""
                                {"logicalName":"t5-dead-endpoint","provider":"openai-compatible",
                                 "modelName":"m","baseUrl":"http://127.0.0.1:1/v1",
                                 "apiKey":"%s","type":"llm","costTier":"cheap","contextWindow":8192}
                                """.formatted(PLAINTEXT_KEY)))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get(CATALOG_URL).with(httpBasic("admin", "test-secret")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.logicalName == 't5-dead-endpoint')]").isEmpty());
    }

    @Test
    void connectivityTest_unreachableEndpointReportsFailure() throws Exception {
        mockMvc.perform(post(CATALOG_URL + "/test").with(httpBasic("admin", "test-secret"))
                        .contentType("application/json")
                        .content("""
                                {"modelName":"m","baseUrl":"http://127.0.0.1:1/v1",
                                 "apiKey":"%s"}
                                """.formatted(fakePort, PLAINTEXT_KEY)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(false));
    }

    @Test
    void auditEmitted_withoutPlaintextKey() throws Exception {
        mockMvc.perform(post(CATALOG_URL).with(httpBasic("admin", "test-secret"))
                        .contentType("application/json")
                        .content("""
                                {"logicalName":"t5-audit","provider":"openai-compatible",
                                 "modelName":"m","baseUrl":"http://127.0.0.1:%d/v1",
                                 "apiKey":"%s","type":"llm","costTier":"cheap","contextWindow":8192}
                                """.formatted(fakePort, PLAINTEXT_KEY)))
                .andExpect(status().isOk());
        mockMvc.perform(post(BINDING_URL).with(httpBasic("admin", "test-secret"))
                        .contentType("application/json")
                        .content("{\"tenantId\":\"tenant-z\",\"modelLogicalName\":\"t5-audit\"}"))
                .andExpect(status().isOk());

        ArgumentCaptor<AdminAuditEvent> captor = ArgumentCaptor.forClass(AdminAuditEvent.class);
        verify(auditSink, org.mockito.Mockito.atLeastOnce()).emit(captor.capture());
        List<AdminAuditEvent> events = captor.getAllValues();
        assertThat(events).anyMatch(e -> "model.catalog.change".equals(e.action()));
        assertThat(events).anyMatch(e -> "model.binding.change".equals(e.action()));
        assertThat(String.valueOf(events)).doesNotContain(PLAINTEXT_KEY);
    }

    /** 启动本地 OpenAI 兼容假端点：POST /v1/chat/completions 返回一个 SSE delta chunk + [DONE]。 */
    private void startFakeOpenAiEndpoint() throws Exception {
        fakeOpenAiServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        fakeOpenAiServer.createContext("/v1/chat/completions", new HttpHandler() {
            @Override
            public void handle(HttpExchange exchange) {
                try (exchange; OutputStream out = exchange.getResponseBody()) {
                    exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
                    exchange.sendResponseHeaders(200, 0);
                    String chunk = """
                            data: {"id":"1","object":"chat.completion.chunk","created":1,"model":"m",\
                            "choices":[{"index":0,"delta":{"content":"pong"},"finish_reason":null}]}

                            data: [DONE]

                            """;
                    out.write(chunk.getBytes(StandardCharsets.UTF_8));
                    out.flush();
                } catch (Exception ignored) {
                    // 假端点异常直接断开，探针侧表现为失败
                }
            }
        });
        fakeOpenAiServer.start();
        fakePort = fakeOpenAiServer.getAddress().getPort();
    }
}
