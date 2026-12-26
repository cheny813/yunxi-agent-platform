package io.yunxi.app.shard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.api.naming.NamingService;
import com.alibaba.nacos.api.naming.pojo.Instance;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/**
 * {@link AgentForwardingRouter} 在 non-owned agentId 时，经 Nacos 实例 metadata 取得 owner
 * {@code baseUrl} 并 HTTP 转发；owned / 无 owner 信息 / owner 不可达 均 fail-open 本地兜底（返回 null）。
 */
@ExtendWith(MockitoExtension.class)
class AgentForwardingRouterTest {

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
    void nonOwnedForwardsToOwnerBaseUrlFromMetadata() throws Exception {
        when(resolver.owns("agent-x")).thenReturn(false);
        when(resolver.resolveOwnerInstanceKey("agent-x")).thenReturn("owner-2");

        Instance owner = new Instance();
        owner.setInstanceId("owner-2");
        Map<String, String> metadata = new HashMap<>();
        metadata.put("baseUrl", "http://10.0.0.2:8080");
        owner.setMetadata(metadata);
        when(namingService.getAllInstances("yunxi-runtime")).thenReturn(List.of(owner));

        mockServer.expect(requestTo("http://10.0.0.2:8080/chat"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("forwarded-body", MediaType.TEXT_PLAIN));

        ResponseEntity<String> result = router.forwardIfNeeded(
                "agent-x", "/chat", HttpMethod.POST, "{}", new HttpHeaders());

        assertEquals(HttpStatus.OK, result.getStatusCode());
        assertEquals("forwarded-body", result.getBody());
        mockServer.verify();
    }

    @Test
    void nonOwnedSkipsHopByHopHeadersAndToleratesNullBody() throws Exception {
        when(resolver.owns("agent-x")).thenReturn(false);
        when(resolver.resolveOwnerInstanceKey("agent-x")).thenReturn("owner-2");

        Instance owner = new Instance();
        owner.setInstanceId("owner-2");
        Map<String, String> metadata = new HashMap<>();
        metadata.put("baseUrl", "http://10.0.0.2:8080");
        owner.setMetadata(metadata);
        when(namingService.getAllInstances("yunxi-runtime")).thenReturn(List.of(owner));

        HttpHeaders inbound = new HttpHeaders();
        inbound.set("X-Tenant-Id", "t-1");
        inbound.set("Content-Length", "999");
        inbound.set("Transfer-Encoding", "chunked");
        mockServer.expect(requestTo("http://10.0.0.2:8080/chat"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(request -> assertEquals("t-1", request.getHeaders().getFirst("X-Tenant-Id")))
                .andExpect(headerDoesNotExist("Transfer-Encoding"))
                .andRespond(withSuccess("ok", MediaType.TEXT_PLAIN));

        ResponseEntity<String> result = router.forwardIfNeeded(
                "agent-x", "/chat", HttpMethod.GET, null, inbound);

        assertEquals(HttpStatus.OK, result.getStatusCode());
        assertEquals("ok", result.getBody());
        mockServer.verify();
    }

    @Test
    void ownerErrorStatusFailOpenLocal() throws Exception {
        when(resolver.owns("agent-x")).thenReturn(false);
        when(resolver.resolveOwnerInstanceKey("agent-x")).thenReturn("owner-2");

        Instance owner = new Instance();
        owner.setInstanceId("owner-2");
        Map<String, String> metadata = new HashMap<>();
        metadata.put("baseUrl", "http://10.0.0.2:8080");
        owner.setMetadata(metadata);
        when(namingService.getAllInstances("yunxi-runtime")).thenReturn(List.of(owner));

        mockServer.expect(requestTo("http://10.0.0.2:8080/chat"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        ResponseEntity<String> result = router.forwardIfNeeded(
                "agent-x", "/chat", HttpMethod.POST, "{}", new HttpHeaders());

        assertNull(result, "owner 4xx/5xx 与传输异常同样 fail-open 本地兜底");
        mockServer.verify();
    }

    @Test
    void ownedReturnsNullForLocalHandling() {
        when(resolver.owns("agent-x")).thenReturn(true);

        ResponseEntity<String> result = router.forwardIfNeeded(
                "agent-x", "/chat", HttpMethod.POST, "{}", new HttpHeaders());

        assertNull(result, "owned 应在本地处理，返回 null");
        verifyNoInteractions(namingService);
        mockServer.verify();
    }

    @Test
    void noOwnerInfoFailOpenLocal() {
        when(resolver.resolveOwnerInstanceKey("agent-x")).thenReturn(null);

        ResponseEntity<String> result = router.forwardIfNeeded(
                "agent-x", "/chat", HttpMethod.POST, "{}", new HttpHeaders());

        assertNull(result, "无 owner 信息应 fail-open 本地兜底");
        verifyNoInteractions(namingService);
        mockServer.verify();
    }

    @Test
    void ownerUnreachableFailOpenLocal() throws Exception {
        when(resolver.owns("agent-x")).thenReturn(false);
        when(resolver.resolveOwnerInstanceKey("agent-x")).thenReturn("owner-2");
        when(namingService.getAllInstances(any())).thenThrow(new NacosException());

        ResponseEntity<String> result = router.forwardIfNeeded(
                "agent-x", "/chat", HttpMethod.POST, "{}", new HttpHeaders());

        assertNull(result, "owner 不可达应 fail-open 本地兜底，不 5xx");
        mockServer.verify();
    }
}
