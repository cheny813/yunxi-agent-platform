package io.yunxi.example.nutritionist.bff;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Enumeration;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 将所有 /api、/v1、/js 请求原样转发到上游平台，并注入应用凭证与终端用户断言。
 */
@RestController
@RequestMapping({"/api/**", "/v1/**", "/js/**"})
public class BffProxyController {

    private static final Set<String> BROWSER_AUTH_HEADERS = Set.of(
            "authorization", "cookie", "x-yunxi-app-id", "x-yunxi-key-id",
            "x-yunxi-secret", "x-yunxi-end-user");
    private static final Set<String> HOP_BY_HOP_HEADERS = Set.of(
            "connection", "proxy-connection", "keep-alive", "transfer-encoding",
            "upgrade", "te", "trailer", "host", "content-length");
    private static final long SSE_TIMEOUT_MS = TimeUnit.MINUTES.toMillis(10);
    private static final int TITLE_MAX_LENGTH = 40;

    private final WebClient webClient;
    private final BffProperties properties;
    private final EndUserAssertionIssuer assertionIssuer;
    private final SessionDirectory sessionDirectory;
    private final ObjectMapper objectMapper;
    private final EndUserResolver endUserResolver;

    public BffProxyController(WebClient.Builder webClientBuilder,
                              BffProperties properties,
                              EndUserAssertionIssuer assertionIssuer,
                              SessionDirectory sessionDirectory,
                              ObjectMapper objectMapper,
                              EndUserResolver endUserResolver) {
        this.webClient = webClientBuilder.build();
        this.properties = properties;
        this.assertionIssuer = assertionIssuer;
        this.sessionDirectory = sessionDirectory;
        this.objectMapper = objectMapper;
        this.endUserResolver = endUserResolver;
    }

    /**
     * 转发任意方法的请求；流式响应走逐帧透传，其余响应保留状态码与正文。
     *
     * @param request  浏览器请求
     * @param response 浏览器响应
     * @param body     原始请求体
     * @return 同步响应或流式响应体
     */
    @RequestMapping
    public Object proxy(HttpServletRequest request,
                        HttpServletResponse response,
                        @RequestBody(required = false) String body) {
        String userId = endUserResolver.resolve(request);
        String sessionId = extractText(body, "sessionId");
        String title = truncate(extractText(body, "text"));
        if (sessionId != null) {
            sessionDirectory.upsert(properties.getAppId(), userId, sessionId, title);
        }
        if (isStreamingRequest(request, body)) {
            return stream(request, response, body, userId, title);
        }
        return forward(request, body, userId, title);
    }

    private SseEmitter stream(HttpServletRequest request,
                              HttpServletResponse response,
                              String body,
                              String userId,
                              String title) {
        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-cache, no-transform");
        response.setHeader("X-Accel-Buffering", "no");

        webClient.method(HttpMethod.valueOf(request.getMethod()))
                .uri(targetUri(request))
                .headers(headers -> applyTrustedHeaders(request, headers))
                .bodyValue(body == null ? "" : body)
                .retrieve()
                .bodyToFlux(new ParameterizedTypeReference<ServerSentEvent<String>>() {
                })
                .subscribe(
                        event -> {
                            try {
                                emitter.send(SseEmitter.event()
                                        .name(event.event() == null ? "message" : event.event())
                                        .data(event.data() == null ? "" : event.data()));
                                if ("session".equals(event.event())) {
                                    registerFromEvent(event.data(), userId, title);
                                }
                            } catch (IOException e) {
                                emitter.completeWithError(e);
                            }
                        },
                        error -> {
                            // 上游非 2xx（断言被拒、凭证失效等）时 retrieve 抛 WebClientResponseException。
                            // 此时响应尚未提交：把真实状态码与错误正文写回浏览器，让显式 401/4xx 可见；
                            // 若流已提交（中途故障），只能 completeWithError 终结流。
                            if (error instanceof WebClientResponseException upstreamError
                                    && !response.isCommitted()) {
                                try {
                                    response.setStatus(upstreamError.getStatusCode().value());
                                    String contentType = upstreamError.getHeaders()
                                            .getFirst(HttpHeaders.CONTENT_TYPE);
                                    response.setContentType(contentType != null
                                            ? contentType : MediaType.APPLICATION_JSON_VALUE);
                                    byte[] errorBody = upstreamError.getResponseBodyAsString()
                                            .getBytes(StandardCharsets.UTF_8);
                                    response.setContentLength(errorBody.length);
                                    response.getOutputStream().write(errorBody);
                                    response.getOutputStream().flush();
                                    emitter.complete();
                                } catch (IOException e) {
                                    emitter.completeWithError(e);
                                }
                            } else {
                                emitter.completeWithError(error);
                            }
                        },
                        emitter::complete);
        return emitter;
    }

    /** 把请求转发到后端平台，并把成功响应中的会话登记进本地目录。 */
    private ResponseEntity<String> forward(HttpServletRequest request,
                                           String body,
                                           String userId,
                                           String title) {
        ResponseEntity<String> upstream = webClient.method(HttpMethod.valueOf(request.getMethod()))
                .uri(targetUri(request))
                .headers(headers -> applyTrustedHeaders(request, headers))
                .bodyValue(body == null ? "" : body)
                .exchangeToMono(clientResponse -> clientResponse.bodyToMono(String.class)
                        .defaultIfEmpty("")
                        .map(text -> ResponseEntity.status(clientResponse.statusCode())
                                .headers(headers -> copyUpstreamHeaders(clientResponse, headers))
                                .body(text)))
                .block();
        if (upstream == null) {
            return ResponseEntity.status(502).body("");
        }
        registerFromEvent(upstream.getBody(), userId, title);
        return upstream;
    }

    /** 透传浏览器请求头并覆盖平台凭证头，防止浏览器自带凭证劫持上游身份。 */
    private void applyTrustedHeaders(HttpServletRequest request, HttpHeaders headers) {
        Enumeration<String> names = request.getHeaderNames();
        for (String name : Collections.list(names)) {
            String lower = name.toLowerCase(Locale.ROOT);
            if (BROWSER_AUTH_HEADERS.contains(lower) || HOP_BY_HOP_HEADERS.contains(lower)) {
                continue;
            }
            headers.add(name, request.getHeader(name));
        }
        headers.set("X-Yunxi-App-Id", properties.getAppId());
        headers.set("X-Yunxi-Key-Id", properties.getKeyId());
        headers.set("X-Yunxi-Secret", properties.getSecret());
        if (properties.isEndUserAssertionEnabled()) {
            headers.set("X-Yunxi-End-User", assertionIssuer.issue(endUserResolver.resolve(request)));
        }
    }

    /** 回传上游响应头，剔除逐跳头避免代理链路语义错乱。 */
    private void copyUpstreamHeaders(ClientResponse clientResponse, HttpHeaders headers) {
        clientResponse.headers().asHttpHeaders().forEach((name, values) -> {
            if (!HOP_BY_HOP_HEADERS.contains(name.toLowerCase(Locale.ROOT))) {
                headers.addAll(name, values);
            }
        });
    }

    /** 由配置根地址与当前请求路径、查询串拼出上游目标地址。 */
    private String targetUri(HttpServletRequest request) {
        String base = properties.getBaseUrl().replaceAll("/+$", "");
        String query = request.getQueryString();
        return base + request.getRequestURI() + (query == null ? "" : "?" + query);
    }

    /** 根据 Accept、路径与请求体判断上游是否应返回流式事件。 */
    private boolean isStreamingRequest(HttpServletRequest request, String body) {
        String accept = request.getHeader(HttpHeaders.ACCEPT);
        return (accept != null && accept.contains(MediaType.TEXT_EVENT_STREAM_VALUE))
                || request.getRequestURI().endsWith("/stream")
                || (body != null && body.matches("(?s).*\"stream\"\\s*:\\s*true.*"));
    }

    /** 从 JSON 响应体中读取字符串字段，缺失或解析失败时返回空。 */
    private String extractText(String body, String field) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(body);
            JsonNode value = node.get(field);
            if (value == null || value.isNull() || value.asText().isBlank()) {
                return null;
            }
            return value.asText();
        } catch (IOException e) {
            return null;
        }
    }

    /** 从响应事件中提取会话标识并登记，便于前端续接历史会话。 */
    private void registerFromEvent(String data, String userId, String title) {
        if (data == null || data.isBlank()) {
            return;
        }
        String sessionId = extractText(data, "sessionId");
        if (sessionId != null) {
            sessionDirectory.upsert(properties.getAppId(), userId, sessionId, title);
        }
    }

    /** 截断会话标题到配置长度，空值返回空串。 */
    private String truncate(String text) {
        if (text == null) {
            return "";
        }
        return text.length() <= TITLE_MAX_LENGTH ? text : text.substring(0, TITLE_MAX_LENGTH);
    }
}
