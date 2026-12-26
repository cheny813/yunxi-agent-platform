package io.yunxi.app.shard;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.alibaba.nacos.api.naming.NamingService;
import com.alibaba.nacos.api.naming.pojo.Instance;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/**
 * {@link AgentForwardingRouter#forwardStreamTo} 在 non-owned agentId 时，抽取 owner 的 SSE 原始字节、raw 透传写入给定
 * {@link OutputStream} 并返回 {@code true}；owned / 无 owner 信息返回 {@code false}（本地兜底）。body 经
 * {@link java.util.function.Supplier} 惰性获取，仅在实际转发时读取。
 */
@ExtendWith(MockitoExtension.class)
class AgentForwardingRouterStreamTest {

    @Mock
    private AgentShardResolver resolver;
    @Mock
    private NamingService namingService;

    private MockRestServiceServer mockServer;
    private AgentForwardingRouter router;

    @BeforeEach
    void setUp() {
        RestClient.Builder clientBuilder = RestClient.builder();
        mockServer = MockRestServiceServer.bindTo(clientBuilder).build();
        router = new AgentForwardingRouter(resolver, namingService, "yunxi-runtime", clientBuilder.build());
    }

    @Test
    void nonOwnedPumpsOwnerSseIntoOutputStreamRaw() throws Exception {
        when(resolver.owns("agent-x")).thenReturn(false);
        when(resolver.resolveOwnerInstanceKey("agent-x")).thenReturn("owner-2");
        Instance owner = new Instance();
        owner.setInstanceId("owner-2");
        Map<String, String> metadata = new HashMap<>();
        metadata.put("baseUrl", "http://10.0.0.2:8080");
        owner.setMetadata(metadata);
        when(namingService.getAllInstances("yunxi-runtime")).thenReturn(List.of(owner));

        String sse = "data: {\"type\":\"text\"}\n\ndata: {\"type\":\"done\"}\n\n";
        byte[] sseBytes = sse.getBytes(StandardCharsets.UTF_8);
        mockServer.expect(requestTo("http://10.0.0.2:8080/agui/run"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().string("request-body"))
                .andRespond(withSuccess(sseBytes, MediaType.TEXT_EVENT_STREAM));

        AtomicReference<String> consumedBody = new AtomicReference<>();
        CapturingOutputStream out = new CapturingOutputStream();
        boolean forwarded = router.forwardStreamTo(out, "agent-x", "/agui/run", HttpMethod.POST,
                () -> {
                    consumedBody.set("request-body");
                    return "request-body";
                }, new HttpHeaders());

        assertTrue(forwarded, "non-owned 应返回 true");
        assertArrayEquals(sseBytes, out.toByteArray(), "SSE 应 raw 透传，逐字节一致，无 data: 二次封装");
        assertEquals("request-body", consumedBody.get(), "实际转发时应惰性读取 body");
        mockServer.verify();
    }

    @Test
    void nullBodySkipsHopByHopHeadersAndStillPumpsSse() throws Exception {
        when(resolver.owns("agent-x")).thenReturn(false);
        when(resolver.resolveOwnerInstanceKey("agent-x")).thenReturn("owner-2");
        Instance owner = new Instance();
        owner.setInstanceId("owner-2");
        Map<String, String> metadata = new HashMap<>();
        metadata.put("baseUrl", "http://10.0.0.2:8080");
        owner.setMetadata(metadata);
        when(namingService.getAllInstances("yunxi-runtime")).thenReturn(List.of(owner));

        byte[] sseBytes = "data: done\n\n".getBytes(StandardCharsets.UTF_8);
        HttpHeaders inbound = new HttpHeaders();
        inbound.set("X-Forwarded-User", "u-1");
        inbound.set("Transfer-Encoding", "chunked");
        mockServer.expect(requestTo("http://10.0.0.2:8080/agui/run"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(request -> assertEquals("u-1", request.getHeaders().getFirst("X-Forwarded-User")))
                .andExpect(headerDoesNotExist("Transfer-Encoding"))
                .andRespond(withSuccess(sseBytes, MediaType.TEXT_EVENT_STREAM));

        CapturingOutputStream out = new CapturingOutputStream();
        boolean forwarded = router.forwardStreamTo(out, "agent-x", "/agui/run", HttpMethod.GET,
                () -> null, inbound);

        assertTrue(forwarded);
        assertArrayEquals(sseBytes, out.toByteArray());
        mockServer.verify();
    }

    @Test
    void ownedReturnsFalseLocal() {
        when(resolver.owns("agent-x")).thenReturn(true);

        CapturingOutputStream out = new CapturingOutputStream();
        boolean forwarded = router.forwardStreamTo(out, "agent-x", "/agui/run", HttpMethod.POST,
                () -> "body", new HttpHeaders());

        assertFalse(forwarded, "owned 应返回 false，本地处理且未写入 out");
        assertTrue(out.size() == 0, "owned 不应写入输出流");
        verifyNoInteractions(namingService);
        mockServer.verify();
    }

    @Test
    void noOwnerInfoReturnsFalse() {
        when(resolver.resolveOwnerInstanceKey("agent-x")).thenReturn(null);

        CapturingOutputStream out = new CapturingOutputStream();
        boolean forwarded = router.forwardStreamTo(out, "agent-x", "/agui/run", HttpMethod.POST,
                () -> "body", new HttpHeaders());

        assertFalse(forwarded, "无 owner 信息应 fail-open 本地兜底，返回 false");
        verifyNoInteractions(namingService);
        mockServer.verify();
    }

    /** 记录写入字节的测试输出流。 */
    static class CapturingOutputStream extends OutputStream {
        private final ByteArrayOutputStream bos = new ByteArrayOutputStream();

        @Override
        public void write(int b) {
            bos.write(b);
        }

        @Override
        public void write(byte[] b, int off, int len) {
            bos.write(b, off, len);
        }

        byte[] toByteArray() {
            return bos.toByteArray();
        }

        int size() {
            return bos.size();
        }
    }
}
