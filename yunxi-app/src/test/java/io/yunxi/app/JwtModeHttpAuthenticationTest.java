package io.yunxi.app;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * jwt 身份模式下的 HTTP 认证链端到端契约：
 *
 * <ul>
 *     <li>Bearer JWT 必须在 HTTP 认证层被接受（验签通过 = 已认证），业务端点可达；</li>
 *     <li>验签失败 / 过期的 Bearer 一律 401（fail-closed，绝不回退裸头）；</li>
 *     <li>匿名请求（无 Authorization）对 permitAll 端点（健康探针）必须放行——
 *         健康探针与 IM 渠道回调没有认证上下文，不能被身份闸门误杀；</li>
 *     <li>jwt 模式下纯 Basic 认证（无 Bearer）仍 fail-closed 401：身份配错没有合法场景。</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
class JwtModeHttpAuthenticationTest {

    private static final String ISSUER = "https://yunxi-test.local";
    private static final String AUDIENCE = "yunxi-api";
    private static final String KID = "test-key";

    private static RSAKey rsaKey;
    private static HttpServer jwksServer;

    @Autowired
    private MockMvc mockMvc;

    @BeforeAll
    static void startJwksServer() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair keyPair = generator.generateKeyPair();
        rsaKey = new RSAKey.Builder((RSAPublicKey) keyPair.getPublic())
                .privateKey(keyPair.getPrivate())
                .keyID(KID)
                .build();
        String jwks = new JWKSet(rsaKey).toString();
        byte[] payload = jwks.getBytes(StandardCharsets.UTF_8);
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
        registry.add("yunxi.identity.admin-users", () -> "e2e-user");
    }

    private static String mint(long expSeconds, String signingKeyId, RSAKey key) throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(ISSUER)
                .audience(List.of(AUDIENCE))
                .expirationTime(new Date(expSeconds))
                .claim("tenant", "t-e2e")
                .claim("sub", "e2e-user")
                .build();
        SignedJWT jwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(signingKeyId).build(), claims);
        jwt.sign(new RSASSASigner(key));
        return jwt.serialize();
    }

    private static String validToken() throws Exception {
        return mint(System.currentTimeMillis() + 3600_000, KID, rsaKey);
    }

    private static final String CONVERSATION_BODY =
            "{\"agentId\":\"missing\",\"userId\":\"ignored\",\"sessionId\":\"s1\",\"text\":\"hi\"}";

    @Test
    void validBearer_reachesProtectedBusinessEndpoint() throws Exception {
        mockMvc.perform(get("/v1/admin/identity-links?tenantId=t-e2e")
                        .header("Authorization", "Bearer " + validToken()))
                .andExpect(status().isOk());
    }

    @Test
    void validBearer_settlesBusinessErrorsInsteadOfAuthRejection() throws Exception {
        mockMvc.perform(post("/api/conversations")
                        .header("Authorization", "Bearer " + validToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(CONVERSATION_BODY))
                // 已认证请求进入业务层：未注册 Agent 结算为 404，而非认证 401。
                .andExpect(status().isNotFound());
    }

    @Test
    void tamperedBearer_rejected() throws Exception {
        // 用另一把完整密钥（含私钥）签发同 kid 令牌：验签必须失败。
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair otherPair = generator.generateKeyPair();
        RSAKey otherKey = new RSAKey.Builder((RSAPublicKey) otherPair.getPublic())
                .privateKey(otherPair.getPrivate())
                .keyID(KID)
                .build();
        mockMvc.perform(get("/v1/admin/identity-links?tenantId=t-e2e")
                        .header("Authorization", "Bearer " + mint(System.currentTimeMillis() + 3600_000, KID, otherKey)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void expiredBearer_rejected() throws Exception {
        // 用普通业务端点验证认证链契约：验签失败必须 401（管理面另有角色守卫，语义独立）。
        mockMvc.perform(post("/api/conversations")
                        .header("Authorization", "Bearer " + mint(System.currentTimeMillis() - 1000, KID, rsaKey))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(CONVERSATION_BODY))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void missingAuth_rejectedOnProtectedEndpoint() throws Exception {
        mockMvc.perform(get("/v1/admin/identity-links?tenantId=t-e2e"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void healthProbeWithoutCredentials_remainsPublic() throws Exception {
        // 匿名请求（无认证上下文）不得被身份 fail-closed 闸门误杀：健康探针、IM 渠道回调均无 Bearer。
        mockMvc.perform(get("/actuator/health")).andExpect(status().isOk());
    }

    @Test
    void basicOnlyInJwtMode_staysFailClosed() throws Exception {
        mockMvc.perform(get("/v1/admin/identity-links?tenantId=t-e2e")
                        .with(SecurityMockMvcRequestPostProcessors.httpBasic("admin", "test-secret")))
                .andExpect(status().isUnauthorized());
    }
}
