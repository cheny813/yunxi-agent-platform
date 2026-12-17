package io.yunxi.runtime.tenant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.util.Date;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** JwtIdentityResolver 验签契约测试：签名 / iss / aud / exp / claims 映射。 */
class JwtIdentityResolverTest {

    private KeyPair keyPair;
    private JwtIdentityResolver resolver;

    @BeforeEach
    void setUp() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        keyPair = generator.generateKeyPair();
        resolver = new JwtIdentityResolver(
                (RSAPublicKey) keyPair.getPublic(), "https://idp.example.com", "yunxi-agent");
    }

    @Test
    void validJwt_resolvesCallIdentity() throws Exception {
        String token = sign(Map.of(
                "tenant", "t1", "sub", "u-42", "azp", "nutrition-platform"));

        Optional<CallIdentity> identity = resolver.resolve(Map.of("Authorization", "Bearer " + token));

        assertTrue(identity.isPresent());
        assertEquals("t1", identity.orElseThrow().tenantId());
        assertEquals("u-42", identity.orElseThrow().userId());
        assertEquals("nutrition-platform", identity.orElseThrow().appId());
    }

    @Test
    void validJwtWithScopeClaims_resolvesOrgAndSite() throws Exception {
        String token = sign(Map.of(
                "tenant", "t1", "sub", "u-42", "azp", "nutrition-platform",
                "org_id", "org-nanjing-01", "site_id", "site-canteen-07"));

        Optional<CallIdentity> identity = resolver.resolve(Map.of("Authorization", "Bearer " + token));

        assertTrue(identity.isPresent());
        assertEquals("org-nanjing-01", identity.orElseThrow().orgId(),
                "验签 JWT 的 org_id claim 必须映射为机构 scope");
        assertEquals("site-canteen-07", identity.orElseThrow().siteId(),
                "验签 JWT 的 site_id claim 必须映射为站点 scope");
    }

    @Test
    void validJwtWithoutScopeClaims_defaultsEmpty() throws Exception {
        String token = sign(Map.of("tenant", "t1", "sub", "u-42"));

        CallIdentity identity = resolver.resolve(Map.of("Authorization", "Bearer " + token)).orElseThrow();

        assertEquals("", identity.orgId(), "缺 org_id claim 时空串占位，既有无 scope 行为不变");
        assertEquals("", identity.siteId(), "缺 site_id claim 时空串占位");
    }

    @Test
    void keyIdSelectsRotatedPublicKey() throws Exception {
        // IdP 轮换：新 token 用 newKey + kid="key-2" 签名，resolver 按 kid 取新公钥验签。
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair newKey = generator.generateKeyPair();
        JwtIdentityResolver rotating = new JwtIdentityResolver(
                kid -> "key-2".equals(kid)
                        ? (RSAPublicKey) newKey.getPublic()
                        : (RSAPublicKey) keyPair.getPublic(),
                "https://idp.example.com", "yunxi-agent");

        JWTClaimsSet.Builder builder = new JWTClaimsSet.Builder()
                .issuer("https://idp.example.com")
                .audience("yunxi-agent")
                .expirationTime(new Date(System.currentTimeMillis() + 300_000))
                .claim("tenant", "t1")
                .claim("sub", "u-42");
        SignedJWT jwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("key-2").build(), builder.build());
        jwt.sign(new RSASSASigner(newKey.getPrivate()));

        assertEquals("u-42", rotating.resolve(Map.of("Authorization", "Bearer " + jwt.serialize()))
                .orElseThrow().userId());
    }

    @Test
    void missingAuthorization_returnsEmpty() {
        assertTrue(resolver.resolve(Map.of()).isEmpty());
    }

    @Test
    void nonBearerScheme_returnsEmpty() {
        assertTrue(resolver.resolve(Map.of("Authorization", "Basic abc")).isEmpty());
    }

    @Test
    void tamperedSignature_returnsEmpty() throws Exception {
        String token = sign(Map.of("tenant", "t1", "sub", "u-42"));
        String tampered = token.substring(0, token.length() - 3) + "AAA";

        assertTrue(resolver.resolve(Map.of("Authorization", "Bearer " + tampered)).isEmpty());
    }

    @Test
    void wrongIssuer_returnsEmpty() throws Exception {
        String token = sign(Map.of("tenant", "t1", "sub", "u-42"), "https://evil.example.com");

        assertTrue(resolver.resolve(Map.of("Authorization", "Bearer " + token)).isEmpty());
    }

    @Test
    void wrongAudience_returnsEmpty() throws Exception {
        JWTClaimsSet.Builder builder = new JWTClaimsSet.Builder()
                .issuer("https://idp.example.com")
                .audience("other-service")
                .expirationTime(new Date(System.currentTimeMillis() + 300_000))
                .claim("tenant", "t1")
                .claim("sub", "u-42");
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), builder.build());
        jwt.sign(new RSASSASigner(keyPair.getPrivate()));

        assertTrue(resolver.resolve(Map.of("Authorization", "Bearer " + jwt.serialize())).isEmpty());
    }

    @Test
    void expiredToken_returnsEmpty() throws Exception {
        String token = sign(Map.of("tenant", "t1", "sub", "u-42"),
                "https://idp.example.com", new Date(System.currentTimeMillis() - 60_000));

        assertTrue(resolver.resolve(Map.of("Authorization", "Bearer " + token)).isEmpty());
    }

    @Test
    void missingTenantClaim_returnsEmpty() throws Exception {
        String token = sign(Map.of("sub", "u-42"));

        assertTrue(resolver.resolve(Map.of("Authorization", "Bearer " + token)).isEmpty());
    }

    private String sign(Map<String, String> claims) throws Exception {
        return sign(claims, "https://idp.example.com", new Date(System.currentTimeMillis() + 300_000));
    }

    private String sign(Map<String, String> claims, String issuer) throws Exception {
        return sign(claims, issuer, new Date(System.currentTimeMillis() + 300_000));
    }

    private String sign(Map<String, String> claims, String issuer, Date expiration) throws Exception {
        JWTClaimsSet.Builder builder = new JWTClaimsSet.Builder()
                .issuer(issuer)
                .audience("yunxi-agent")
                .expirationTime(expiration);
        claims.forEach(builder::claim);
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), builder.build());
        jwt.sign(new RSASSASigner(keyPair.getPrivate()));
        return jwt.serialize();
    }
}
