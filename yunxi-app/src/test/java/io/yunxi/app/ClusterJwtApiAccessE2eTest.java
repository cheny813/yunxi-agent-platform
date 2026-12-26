package io.yunxi.app;

import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSSigner;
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
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * cluster + jwt 形态下 `/api/**` 的 Bearer 认证回归：合法 JWT（含 exp / tenant / sub claim）
 * 经真实 JWKS 验签后不得被认证层拒绝为 401。覆盖 cluster 配置与单实例配置的执行路径差异。
 */
@AutoConfigureRestTestClient
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ClusterJwtApiAccessE2eTest {

    private static final String ISSUER = "https://yunxi-cluster-test.local";
    private static final String AUDIENCE = "yunxi-api";
    private static final String KID = "cluster-test-key";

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
        registry.add("yunxi.cluster.mode", () -> "cluster");
        registry.add("yunxi.identity.mode", () -> "jwt");
        registry.add("yunxi.identity.jwt-issuer", () -> ISSUER);
        registry.add("yunxi.identity.jwt-audience", () -> AUDIENCE);
        registry.add("yunxi.identity.jwt-jwks-url",
                () -> "http://127.0.0.1:" + jwksServer.getAddress().getPort() + "/jwks.json");
        registry.add("yunxi.file-storage.backend", () -> "s3");
        registry.add("yunxi.file-storage.bucket", () -> "test-bucket");
        registry.add("yunxi.file-storage.endpoint", () -> "http://localhost:9000");
        registry.add("yunxi.file-storage.access-key", () -> "test");
        registry.add("yunxi.file-storage.secret-key", () -> "test");
    }

    private static String bearer() throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(ISSUER)
                .audience(List.of(AUDIENCE))
                .subject("cluster-e2e-user")
                .expirationTime(new java.util.Date(System.currentTimeMillis() + 3600_000))
                .claim("tenant", "default")
                .jwtID("cluster-e2e-" + System.nanoTime())
                .build();
        JWSSigner signer = new RSASSASigner(rsaKey);
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KID).build(), claims);
        jwt.sign(signer);
        return "Bearer " + jwt.serialize();
    }

    @Test
    void apiEndpointWithBearer_isNot401() throws Exception {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.AUTHORIZATION, bearer());

        EntityExchangeResult<String> response = restTemplate.method(HttpMethod.GET)
        .uri("/api/mcp/servers")
        .headers(h -> h.addAll(headers))
        .exchange().expectBody(String.class).returnResult();

        assertThat(response.getStatus())
                .as("cluster+jwt 下 /api/** 带合法 Bearer 不得被认证层拒绝"
                        + "；响应体=" + response.getResponseBody()
                        + "；WWW-Authenticate=" + response.getResponseHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE))
                .isNotEqualTo(HttpStatus.UNAUTHORIZED);
    }
}
