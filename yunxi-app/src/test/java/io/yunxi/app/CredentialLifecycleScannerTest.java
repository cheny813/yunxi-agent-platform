package io.yunxi.app;

import static org.assertj.core.api.Assertions.assertThat;

import io.yunxi.config.ConfigCenter;
import io.yunxi.config.InMemoryConfigCenter;
import io.yunxi.definition.ApplicationCredential;
import io.yunxi.definition.ApplicationCredentialStatus;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 凭证生命周期契约：过期凭证自动转 REVOKED（幂等），有效凭证不动，审计留痕。 */
class CredentialLifecycleScannerTest {

    @Test
    void expiredActiveCredentialBecomesRevoked() {
        InMemoryConfigCenter config = configWithApp();
        config.registerCredential(expired(ApplicationCredentialStatus.ACTIVE));
        CredentialLifecycleScanner scanner = new CredentialLifecycleScanner(config, audit -> {});

        int revoked = scanner.scanExpired(Instant.now());

        assertThat(revoked).isEqualTo(1);
        List<ApplicationCredential> all = config.listCredentials("app1");
        assertThat(all.get(0).status()).isEqualTo(ApplicationCredentialStatus.REVOKED);
    }

    @Test
    void validCredentialUntouched() {
        InMemoryConfigCenter config = configWithApp();
        config.registerCredential(ApplicationCredential.active("app1", "k1", "px", "hash"));
        CredentialLifecycleScanner scanner = new CredentialLifecycleScanner(config, audit -> {});

        assertThat(scanner.scanExpired(Instant.now())).isZero();
        assertThat(config.listCredentials("app1").get(0).status()).isEqualTo(ApplicationCredentialStatus.ACTIVE);
    }

    @Test
    void revocationIsIdempotent() {
        InMemoryConfigCenter config = configWithApp();
        config.registerCredential(expired(ApplicationCredentialStatus.REVOKED));
        CredentialLifecycleScanner scanner = new CredentialLifecycleScanner(config, audit -> {});

        assertThat(scanner.scanExpired(Instant.now())).isZero();
    }

    private static InMemoryConfigCenter configWithApp() {
        InMemoryConfigCenter config = new InMemoryConfigCenter();
        config.registerApplication(io.yunxi.definition.RegisteredApplication.active("app1", "t1", "App"));
        return config;
    }

    private static ApplicationCredential expired(ApplicationCredentialStatus status) {
        ApplicationCredential fresh = ApplicationCredential.active("app1", "k1", "px", "hash");
        return new ApplicationCredential(fresh.appId(), fresh.keyId(), fresh.keyPrefix(), fresh.secretHash(),
                status, null, fresh.createdAt(), fresh.updatedAt(),
                Instant.now().minus(1, ChronoUnit.DAYS).toString());
    }
}
