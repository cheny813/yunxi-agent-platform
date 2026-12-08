package io.yunxi.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.yunxi.definition.ApplicationCredential;
import io.yunxi.definition.ApplicationCredentialStatus;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * 配置平面应用凭证资产契约：按 (appId, keyId) 读写、按 appId 列示、状态迁移、不可变快照。
 * 覆盖 {@link InMemoryConfigCenter}（生产语义由 MySQL 后端同契约测试兜底）。
 */
class ApplicationCredentialConfigCenterTest {

    private InMemoryConfigCenter center;

    @BeforeEach
    void setUp() {
        center = new InMemoryConfigCenter();
    }

    @Test
    void registerCredential_persistsAndReadsBackByKeyId() {
        ApplicationCredential c = credential("app-1", "key-1", "abc123");
        center.registerCredential(c);

        Optional<ApplicationCredential> found = center.getCredential("app-1", "key-1");
        assertTrue(found.isPresent());
        assertEquals("abc123", found.get().keyPrefix());
        assertEquals(ApplicationCredentialStatus.ACTIVE, found.get().status());
    }

    @Test
    void listCredentials_byAppId_returnsOnlyThatApp() {
        center.registerCredential(credential("app-1", "key-1", "abc123"));
        center.registerCredential(credential("app-1", "key-2", "def456"));
        center.registerCredential(credential("app-2", "key-3", "ghi789"));

        List<ApplicationCredential> app1 = center.listCredentials("app-1");
        assertEquals(2, app1.size());
        assertEquals(1, center.listCredentials("app-2").size());
    }

    @Test
    void credentialStatus_transitionKeepsImmutability() throws Exception {
        ApplicationCredential active = credential("app-1", "key-1", "abc123");
        Thread.sleep(1);
        ApplicationCredential graced = active.withStatus(ApplicationCredentialStatus.GRACE, "key-2");
        ApplicationCredential revoked = graced.withStatus(ApplicationCredentialStatus.REVOKED, null);

        assertEquals(ApplicationCredentialStatus.ACTIVE, active.status());
        assertEquals(ApplicationCredentialStatus.GRACE, graced.status());
        assertEquals("key-2", graced.rotatedTo());
        assertEquals(ApplicationCredentialStatus.REVOKED, revoked.status());
        assertNotEquals(active.updatedAt(), graced.updatedAt());
    }

    @Test
    void listCredentials_returnsImmutableSnapshot() {
        center.registerCredential(credential("app-1", "key-1", "abc123"));
        List<ApplicationCredential> snapshot = center.listCredentials("app-1");
        center.registerCredential(credential("app-1", "key-2", "def456"));
        assertEquals(1, snapshot.size(), "已返回快照不随后续写入变化");
    }

    @Test
    void removeCredential_deletesOnlyTarget() {
        center.registerCredential(credential("app-1", "key-1", "abc123"));
        center.registerCredential(credential("app-1", "key-2", "def456"));
        center.removeCredential("app-1", "key-1");
        assertTrue(center.getCredential("app-1", "key-1").isEmpty());
        assertTrue(center.getCredential("app-1", "key-2").isPresent());
    }

    private static ApplicationCredential credential(String appId, String keyId, String prefix) {
        return ApplicationCredential.active(appId, keyId, prefix, "hash-" + prefix);
    }
}
