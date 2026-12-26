package io.yunxi.app;

import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.util.Date;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * 真实 Tomcat 容器下的 ERROR dispatch 契约（{@code OncePerRequestFilter} 默认跳过 ERROR dispatch 的回归测试）。
 *
 * <p>MockMvc 不模拟容器错误分派，无法覆盖本缺陷——必须走真实 HTTP 客户端。</p>
 *
 * <ul>
 *     <li>不存在的路径 + 有效 Bearer → 404（而非被 Basic entry point 升格为 401）；</li>
 *     <li>畸形 JSON + 有效 Bearer → 400（而非 401）；</li>
 *     <li>合法业务错误（POST /api/conversations 缺 agentId）→ 业务 4xx（而非 401）。</li>
 * </ul>
 */
@AutoConfigureRestTestClient
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class JwtErrorDispatchE2eTest {

    private static final String ISSUER = "https://yunxi-test.local";
    private static final String AUDIENCE = "yunxi-api";
    private static final String KID = "test-key";

    private static RSAKey rsaKey;
    private static HttpServer jwksServer;

    @Autowired
    private RestTestClient restTemplate;

    @BeforeAll
    static void startJwksServer() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair keyPair = generator.generateKeyPair();
        rsaKey = new RSAKey.Builder((RSAPublicKey) keyPair.getPublic())
                .privateKey(keyPair.getPrivate())
                .keyID(KID)
                .build();
        byte[] payload = new JWKSet(rsaKey).toString().getBytes(StandardCharsets.UTF_8);
        jwksServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        jwksServer.createContext("/jwks.json", exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, payload.length);
            exchange.getResponseBody().write(payload);
            exchange.close();
        });
        jwksServer.start();
    }

    @AfterAll
    static void stopJwksServer() {
        if (jwksServer != null) {
            jwksServer.stop(0);
        }
    }

    @DynamicPropertySource
    static void identityProperties(DynamicPropertyRegistry registry) {
        registry.add("yunxi.security.user-name", () -> "admin");
        registry.add("yunxi.security.user-password", () -> "test-secret");
        registry.add("yunxi.security.reset-admin-credential", () -> "true");
        registry.add("yunxi.identity.mode", () -> "jwt");
        registry.add("yunxi.identity.jwt-issuer", () -> ISSUER);
        registry.add("yunxi.identity.jwt-audience", () -> AUDIENCE);
        registry.add("yunxi.identity.jwt-jwks-url",
                () -> "http://127.0.0.1:" + jwksServer.getAddress().getPort() + "/jwks.json");
    }

    private static String bearer() throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(ISSUER)
                .audience(List.of(AUDIENCE))
                .expirationTime(new Date(System.currentTimeMillis() + 3600_000))
                .claim("tenant", "default")
                .claim("sub", "e2e-user")
                .build();
        SignedJWT jwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KID).build(), claims);
        jwt.sign(new RSASSASigner(rsaKey));
        return "Bearer " + jwt.serialize();
    }

    @Test
    void notFoundWithBearer_stays404() throws Exception {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.AUTHORIZATION, bearer());
        EntityExchangeResult<String> response = restTemplate.method(HttpMethod.GET)
        .uri("/definitely-not-exists-e2e")
        .headers(h -> h.addAll(headers))
        .exchange().expectBody(String.class).returnResult();
        assertThat(response.getStatus().value()).isEqualTo(404);
    }

    @Test
    void malformedJsonWithBearer_stays400() throws Exception {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.AUTHORIZATION, bearer());
        headers.setContentType(MediaType.APPLICATION_JSON);
        EntityExchangeResult<String> response = restTemplate.method(HttpMethod.POST)
        .uri("/api/conversations")
        .headers(h -> h.addAll(headers))
        .body("{bad json")
        .exchange().expectBody(String.class).returnResult();
        assertThat(response.getStatus().value()).isEqualTo(400);
    }

    @Test
    void businessErrorWithBearer_staysBusinessStatus() throws Exception {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.AUTHORIZATION, bearer());
        headers.setContentType(MediaType.APPLICATION_JSON);
        EntityExchangeResult<String> response = restTemplate.method(HttpMethod.POST)
        .uri("/api/conversations")
        .headers(h -> h.addAll(headers))
        .body("{}")
        .exchange().expectBody(String.class).returnResult();
        assertThat(response.getStatus().value()).isNotEqualTo(401);
    }
}
