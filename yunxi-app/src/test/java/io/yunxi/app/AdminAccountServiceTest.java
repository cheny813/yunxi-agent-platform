package io.yunxi.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.yunxi.config.InMemoryConfigCenter;
import io.yunxi.definition.AdminCredential;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/** {@link AdminAccountService} 行为测试：首启播种、数据库为准、重置通道与口令变更校验。 */
class AdminAccountServiceTest {

    private InMemoryConfigCenter configCenter;
    private SecurityProperties properties;
    private AdminAccountService service;

    @BeforeEach
    void setUp() {
        configCenter = new InMemoryConfigCenter();
        properties = new SecurityProperties();
        properties.setUserPassword("seed-pass-1");
        service = new AdminAccountService(configCenter, properties, new BCryptPasswordEncoder());
    }

    /** 库中无凭证时用配置口令播种（BCrypt 哈希落库，明文不落库）。 */
    @Test
    void ensureSeededWritesBcryptHashWhenAbsent() {
        service.ensureSeeded();

        AdminCredential credential = configCenter.getAdminCredential("admin").orElseThrow();
        assertEquals("admin", credential.username());
        assertTrue(credential.passwordHash().startsWith("$2"),
                "落库的必须是 BCrypt 哈希而非明文");
    }

    /** 库中已有凭证时数据库为准：配置口令变化不再参与认证。 */
    @Test
    void ensureSeededKeepsDatabaseWhenPresent() {
        service.ensureSeeded();
        properties.setUserPassword("changed-in-config");
        service.ensureSeeded();

        AdminCredential credential = configCenter.getAdminCredential("admin").orElseThrow();
        assertTrue(new BCryptPasswordEncoder().matches("seed-pass-1", credential.passwordHash()),
                "配置变化不得覆盖库中凭证（数据库为准）");
    }

    /** 无凭证且配置口令缺失时拒绝启动（fail-closed）。 */
    @Test
    void ensureSeededFailsClosedWithoutAnyPassword() {
        properties.setUserPassword(null);

        assertThrows(IllegalStateException.class, service::ensureSeeded,
                "既无库中凭证又无配置口令，平台不得以无管理员账号启动");
    }

    /** 重置通道：显式开启后覆盖库中凭证（口令找回）；未开时维持数据库为准。 */
    @Test
    void resetOverwritesExistingCredentialOnlyWhenEnabled() {
        service.ensureSeeded();
        properties.setUserPassword("recovered-pass");
        service.ensureSeeded();
        assertTrue(new BCryptPasswordEncoder().matches("seed-pass-1",
                configCenter.getAdminCredential("admin").orElseThrow().passwordHash()),
                "未开重置时配置不得覆盖库中凭证");

        properties.setResetAdminCredential(true);
        service.ensureSeeded();
        assertTrue(new BCryptPasswordEncoder().matches("recovered-pass",
                configCenter.getAdminCredential("admin").orElseThrow().passwordHash()),
                "重置通道开启后配置口令覆盖库中凭证");
    }

    /** 重置开启但配置口令缺失属无效组合，拒绝启动。 */
    @Test
    void resetWithoutPasswordIsRejected() {
        properties.setResetAdminCredential(true);
        properties.setUserPassword(null);

        assertThrows(IllegalStateException.class, service::ensureSeeded,
                "重置必须同时提供新口令");
    }

    /** 修改口令：当前口令校验通过后新口令立即生效，旧口令失效。 */
    @Test
    void changePasswordReplacesHashAndInvalidatesOld() {
        service.ensureSeeded();

        service.changePassword("seed-pass-1", "new-pass-99");

        AdminCredential credential = configCenter.getAdminCredential("admin").orElseThrow();
        BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
        assertTrue(encoder.matches("new-pass-99", credential.passwordHash()));
        assertFalse(encoder.matches("seed-pass-1", credential.passwordHash()));
    }

    /** 当前口令错误 / 新口令过短 / 新口令与当前相同，一律拒绝且不落库。 */
    @Test
    void changePasswordRejectsInvalidInput() {
        service.ensureSeeded();
        String hashBefore = configCenter.getAdminCredential("admin").orElseThrow().passwordHash();

        assertThrows(IllegalArgumentException.class, () -> service.changePassword("wrong", "new-pass-99"));
        assertThrows(IllegalArgumentException.class, () -> service.changePassword("seed-pass-1", "short"));
        assertThrows(IllegalArgumentException.class, () -> service.changePassword("seed-pass-1", "seed-pass-1"));

        assertEquals(hashBefore, configCenter.getAdminCredential("admin").orElseThrow().passwordHash(),
                "任何被拒绝的变更都不得改动库中凭证");
    }
}
