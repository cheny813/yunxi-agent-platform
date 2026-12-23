package io.yunxi.example.nutritionist.bff;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.reactive.function.client.WebClient;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "yunxi.bff.appId=app-a",
                "yunxi.bff.keyId=primary",
                "yunxi.bff.secret=unit-test-secret",
                "yunxi.bff.reportedOrgId=org-nutrition-01",
                "yunxi.bff.reportedOrgName=康养助餐总院",
                "yunxi.bff.reportedUserName=演示用户"
        })
class BffProxyIntegrationTest {

    private static final String APP_ID = "app-a";
    private static final String KEY_ID = "primary";
    private static final String SECRET = "unit-test-secret";

    private static HttpServer upstream;
    private static final List<CapturedRequest> capturedRequests = new CopyOnWriteArrayList<>();
    private static volatile UpstreamResponse nextResponse =
            new UpstreamResponse(200, "application/json", "{\"ok\":true}");

    @LocalServerPort
    private int port;

    @DynamicPropertySource
    static void configureUpstream(DynamicPropertyRegistry registry) {
        startUpstream();
        registry.add("yunxi.bff.baseUrl", () -> "http://127.0.0.1:" + upstream.getAddress().getPort());
    }

    @BeforeEach
    void resetUpstream() {
        capturedRequests.clear();
        nextResponse = new UpstreamResponse(200, "application/json", "{\"ok\":true}");
    }

    @AfterAll
    static void stopUpstream() {
        if (upstream != null) {
            upstream.stop(0);
        }
    }

    @Test
    void assertionHeaderIsSignedAndBrowserAuthHeadersAreStripped() throws Exception {
        long before = Instant.now().getEpochSecond();

        ResponseEntity<String> response = client().post()
                .uri("/api/conversations")
                .header(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .header(HttpHeaders.AUTHORIZATION, "Bearer forged")
                .header(HttpHeaders.COOKIE, "session=forged")
                .header("X-Yunxi-App-Id", "forged-app")
                .header("X-Yunxi-Key-Id", "forged-key")
                .header("X-Yunxi-Secret", "forged-secret")
                .header("X-Yunxi-End-User", "appId=forged&userId=forged&exp=1&sig=forged")
                .header("X-End-User", "u-42")
                .header("X-Keep-Me", "kept")
                .bodyValue("{\"text\":\"hello\"}")
                .retrieve()
                .toEntity(String.class)
                .block();

        long after = Instant.now().getEpochSecond();
        assertThat(response).isNotNull();
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).isEqualTo("{\"ok\":true}");
        assertThat(capturedRequests).hasSize(1);

        CapturedRequest captured = capturedRequests.get(0);
        assertThat(captured.method).isEqualTo("POST");
        assertThat(captured.body).isEqualTo("{\"text\":\"hello\"}");
        assertThat(captured.header("x-yunxi-app-id")).isEqualTo(APP_ID);
        assertThat(captured.header("x-yunxi-key-id")).isEqualTo(KEY_ID);
        assertThat(captured.header("x-yunxi-secret")).isEqualTo(SECRET);
        assertThat(captured.header("x-keep-me")).isEqualTo("kept");
        assertThat(captured.headers).doesNotContainKey("authorization");
        assertThat(captured.headers).doesNotContainKey("cookie");
        assertThat(captured.headers.keySet().stream()
                .filter(name -> name.startsWith("x-yunxi-"))
                .collect(Collectors.toSet()))
                .containsExactlyInAnyOrder(
                        "x-yunxi-app-id", "x-yunxi-key-id", "x-yunxi-secret", "x-yunxi-end-user",
                        "x-yunxi-reported-org", "x-yunxi-reported-org-name", "x-yunxi-reported-user-name");

        String assertion = captured.header("x-yunxi-end-user");
        Map<String, String> parts = Arrays.stream(assertion.split("&"))
                .map(part -> part.split("=", 2))
                .collect(Collectors.toMap(part -> part[0], part -> part[1]));
        assertThat(parts.get("appId")).isEqualTo(APP_ID);
        assertThat(parts.get("userId")).isEqualTo("u-42");
        long exp = Long.parseLong(parts.get("exp"));
        assertThat(exp).isBetween(before + 239, after + 240);
        String canonical = "appId=" + APP_ID + "&userId=u-42&exp=" + exp;
        assertThat(parts.get("sig")).isEqualTo(hmac(canonical));
    }

    @Test
    void reportedIdentityHeadersAreInjectedWithoutSigningNames() throws Exception {
        client().post()
                .uri("/api/conversations")
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .header("X-Yunxi-Reported-Org", "forged-org")
                .header("X-Yunxi-Reported-Org-Name", "伪造机构")
                .bodyValue("{\"text\":\"hi\"}")
                .retrieve()
                .toEntity(String.class)
                .block();

        assertThat(capturedRequests).hasSize(1);
        CapturedRequest captured = capturedRequests.get(0);
        // 服务端配置覆盖浏览器伪造的自报头；展示名按 form-urlencoded 编码跨越 HTTP 头 ASCII 限制，
        // 解码后应还原原文；仅用于观测/展示，不进签名的身份断言。
        assertThat(decoded(captured, "x-yunxi-reported-org")).isEqualTo("org-nutrition-01");
        assertThat(decoded(captured, "x-yunxi-reported-org-name")).isEqualTo("康养助餐总院");
        assertThat(decoded(captured, "x-yunxi-reported-user-name")).isEqualTo("演示用户");
        String assertion = captured.header("x-yunxi-end-user");
        assertThat(assertion).doesNotContain("康养", "演示", "org-nutrition-01");
    }

    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    void sseEventsAreForwardedWithoutRecombiningFrames() {
        nextResponse = UpstreamResponse.stream(List.of(
                "event: session\ndata: {\"sessionId\":\"sess-stream\"}\n\n",
                "event: agent-event\ndata: {\"type\":\"TOOL_RESULT_TEXT_DELTA\",\"text\":\"__KEEP_DELTA__\"}\n\n",
                "event: error\ndata: {\"message\":\"boom\"}\n\n",
                "event: a2ui-message\ndata: {\"op\":\"upsert\",\"payload\":\"__A2UI__\"}\n\n",
                "event: macro-dsl\ndata: {\"dsl\":\"__MACRO__\"}\n\n"));

        ResponseEntity<List<byte[]>> response = client().post()
                .uri("/api/conversations/chat/stream")
                .accept(MediaType.TEXT_EVENT_STREAM)
                .header("X-End-User", "u-42")
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .bodyValue("{\"text\":\"番茄牛肉意面做法\"}")
                .retrieve()
                .toEntityList(byte[].class)
                .block();

        assertThat(response).isNotNull();
        assertThat(response.getHeaders().getFirst(HttpHeaders.CACHE_CONTROL))
                .isEqualTo("no-cache, no-transform");
        assertThat(response.getHeaders().getFirst("X-Accel-Buffering")).isEqualTo("no");
        List<byte[]> chunks = response.getBody() == null ? List.of() : response.getBody();
        assertThat(chunks.size()).isGreaterThan(1);
        String stream = chunks.stream()
                .map(bytes -> new String(bytes, StandardCharsets.UTF_8))
                .collect(Collectors.joining());
        assertThat(stream).contains("__KEEP_DELTA__", "__A2UI__", "__MACRO__");
        assertThat(frame(stream, "session", "{\"sessionId\":\"sess-stream\"}")).isTrue();
        assertThat(frame(stream, "agent-event", "{\"type\":\"TOOL_RESULT_TEXT_DELTA\",\"text\":\"__KEEP_DELTA__\"}"))
                .isTrue();
        assertThat(frame(stream, "error", "{\"message\":\"boom\"}")).isTrue();
        assertThat(frame(stream, "a2ui-message", "{\"op\":\"upsert\",\"payload\":\"__A2UI__\"}")).isTrue();
        assertThat(frame(stream, "macro-dsl", "{\"dsl\":\"__MACRO__\"}")).isTrue();

        String sessions = client().get()
                .uri(uriBuilder -> uriBuilder.path("/bff/sessions").queryParam("userId", "u-42").build())
                .header("X-End-User", "u-42")
                .retrieve()
                .bodyToMono(String.class)
                .block();
        assertThat(sessions).contains("sess-stream", "番茄牛肉意面做法");
    }

    @Test
    void streamingRequestSurfacesUpstreamErrorStatusBeforeCommit() {
        nextResponse = new UpstreamResponse(401, "application/json", "{\"reason\":\"credential_invalid\"}");

        ResponseEntity<String> response = client().post()
                .uri("/api/conversations/chat/stream")
                .accept(MediaType.TEXT_EVENT_STREAM)
                .header("X-End-User", "u-42")
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .bodyValue("{\"text\":\"hi\"}")
                .exchangeToMono(upstream -> upstream.toEntity(String.class))
                .block();

        assertThat(response).isNotNull();
        assertThat(response.getStatusCode().value())
                .as("流式请求的上游非 2xx 必须在响应提交前以真实状态码回写浏览器，不得变成 200 流中断")
                .isEqualTo(401);
        assertThat(response.getBody()).contains("credential_invalid");
    }

    @Test
    void nonSseResponseKeepsStatusAndBody() {
        nextResponse = new UpstreamResponse(201, "application/json", "{\"created\":true}");

        ResponseEntity<String> response = client().post()
                .uri("/v1/chat/completions")
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .bodyValue("{\"model\":\"demo\"}")
                .retrieve()
                .toEntity(String.class)
                .block();

        assertThat(response).isNotNull();
        assertThat(response.getStatusCode().value()).isEqualTo(201);
        assertThat(response.getBody()).isEqualTo("{\"created\":true}");
        assertThat(capturedRequests).hasSize(1);
        assertThat(capturedRequests.get(0).header("x-yunxi-app-id")).isEqualTo(APP_ID);
    }

    @Test
    void syncResponseRegistersSessionFromCanonicalId() {
        nextResponse = new UpstreamResponse(200, "application/json", "{\"sessionId\":\"sess-sync\",\"reply\":\"ok\"}");

        ResponseEntity<String> response = client().post()
                .uri("/api/conversations")
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .bodyValue("{\"text\":\"一\",\"sessionId\":\"\"}")
                .retrieve()
                .toEntity(String.class)
                .block();

        assertThat(response).isNotNull();
        assertThat(response.getBody()).contains("sess-sync");
        String sessions = client().get()
                .uri(uriBuilder -> uriBuilder.path("/bff/sessions").queryParam("userId", "demo-user").build())
                .header("X-End-User", "demo-user")
                .retrieve()
                .bodyToMono(String.class)
                .block();
        assertThat(sessions).contains("sess-sync", "一");
    }

    private WebClient client() {
        return WebClient.builder().baseUrl("http://127.0.0.1:" + port).build();
    }

    private static String decoded(CapturedRequest captured, String header) {
        return java.net.URLDecoder.decode(captured.header(header), StandardCharsets.UTF_8);
    }

    private static String hmac(String canonical) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8)));
    }

    private static boolean frame(String stream, String name, String data) {
        String pattern = "(?s)event:\\s*" + Pattern.quote(name) + "\\s*\\Rdata:\\s*"
                + Pattern.quote(data) + "\\s*\\R\\s*\\R";
        return Pattern.compile(pattern).matcher(stream).find();
    }

    private static void startUpstream() {
        try {
            upstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            upstream.createContext("/", BffProxyIntegrationTest::handleUpstream);
            upstream.start();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void handleUpstream(HttpExchange exchange) throws IOException {
        CapturedRequest captured = new CapturedRequest(exchange);
        captured.body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        capturedRequests.add(captured);

        UpstreamResponse response = nextResponse;
        exchange.getResponseHeaders().set("Content-Type", response.contentType);
        if (response.frames == null) {
            byte[] bytes = response.body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(response.status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
            return;
        }

        exchange.sendResponseHeaders(response.status, 0);
        try (OutputStream out = exchange.getResponseBody()) {
            for (String frame : response.frames) {
                out.write(frame.getBytes(StandardCharsets.UTF_8));
                out.flush();
                try {
                    Thread.sleep(80);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    private static final class UpstreamResponse {

        private final int status;
        private final String contentType;
        private final String body;
        private List<String> frames;

        private UpstreamResponse(int status, String contentType, String body) {
            this.status = status;
            this.contentType = contentType;
            this.body = body;
        }

        static UpstreamResponse stream(List<String> frames) {
            UpstreamResponse response = new UpstreamResponse(200, "text/event-stream", "");
            response.frames = new ArrayList<>(frames);
            return response;
        }
    }

    private static final class CapturedRequest {

        private final String method;
        private final String uri;
        private final Map<String, String> headers = new LinkedHashMap<>();
        private String body;

        private CapturedRequest(HttpExchange exchange) {
            this.method = exchange.getRequestMethod();
            this.uri = exchange.getRequestURI().toString();
            exchange.getRequestHeaders().forEach((name, values) -> {
                if (!values.isEmpty()) {
                    headers.put(name.toLowerCase(Locale.ROOT), values.get(0));
                }
            });
        }

        private String header(String name) {
            return headers.get(name.toLowerCase(Locale.ROOT));
        }
    }
}
