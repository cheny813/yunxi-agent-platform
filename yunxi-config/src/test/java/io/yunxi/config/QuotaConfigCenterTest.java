package io.yunxi.config;

import io.yunxi.definition.TenantQuotaConfig;
import io.yunxi.definition.UserQuotaConfig;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link InMemoryConfigCenter} 配额覆盖读写：最新胜出、按租户/用户键隔离、可移除；
 * 全空覆盖归一为不限额（toQuota 为 empty）。
 */
class QuotaConfigCenterTest {

    private final InMemoryConfigCenter center = new InMemoryConfigCenter();

    @Test
    void tenantQuota_registerOverwriteAndRead() {
        center.registerTenantQuotaConfig(new TenantQuotaConfig("t1", 10L, null, null, null));
        center.registerTenantQuotaConfig(new TenantQuotaConfig("t1", 20L, 5L, null, 1000L));

        Optional<TenantQuotaConfig> loaded = center.getTenantQuotaConfig("t1");
        assertThat(loaded).isPresent();
        assertThat(loaded.get().dailyRequestLimit()).isEqualTo(20L);
        assertThat(loaded.get().concurrentSessionLimit()).isEqualTo(5L);
        assertThat(loaded.get().dailyTokenLimit()).isEqualTo(1000L);
        assertThat(loaded.get().toQuota()).isPresent();
        assertThat(center.listTenantQuotaConfigs()).hasSize(1);
    }

    @Test
    void tenantQuota_allNullFields_normalizeToUnlimited() {
        center.registerTenantQuotaConfig(new TenantQuotaConfig("t1", null, null, null, null));
        assertThat(center.getTenantQuotaConfig("t1")).isPresent();
        assertThat(center.getTenantQuotaConfig("t1").get().toQuota()).isEmpty();
    }

    @Test
    void tenantQuota_missing_returnsEmpty() {
        assertThat(center.getTenantQuotaConfig("nope")).isEmpty();
    }

    @Test
    void tenantQuota_removeRestoresUnlimited() {
        center.registerTenantQuotaConfig(new TenantQuotaConfig("t1", 10L, null, null, null));
        center.removeTenantQuotaConfig("t1");
        assertThat(center.getTenantQuotaConfig("t1")).isEmpty();
    }

    @Test
    void tenantQuota_blankTenantId_rejected() {
        assertThatThrownBy(() -> new TenantQuotaConfig(" ", 10L, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void userQuota_registerAndReadByTenant() {
        center.registerUserQuotaConfig(new UserQuotaConfig("t1", "u1", 500L));
        center.registerUserQuotaConfig(new UserQuotaConfig("t1", "u2", 300L));
        center.registerUserQuotaConfig(new UserQuotaConfig("t2", "u1", 999L));

        assertThat(center.getUserQuotaConfig("t1", "u1")).isPresent();
        assertThat(center.getUserQuotaConfig("t1", "u1").get().dailyTokenLimit()).isEqualTo(500L);
        assertThat(center.getUserQuotaConfig("t1", "u1").get().itemId()).isEqualTo("t1:u1");
        assertThat(center.listUserQuotaConfigs("t1")).hasSize(2);
        assertThat(center.listUserQuotaConfigs("t2")).hasSize(1);
    }

    @Test
    void userQuota_overwriteLatestWins() {
        center.registerUserQuotaConfig(new UserQuotaConfig("t1", "u1", 500L));
        center.registerUserQuotaConfig(new UserQuotaConfig("t1", "u1", 800L));
        assertThat(center.getUserQuotaConfig("t1", "u1").get().dailyTokenLimit()).isEqualTo(800L);
    }

    @Test
    void userQuota_removeRestoresUnlimited() {
        center.registerUserQuotaConfig(new UserQuotaConfig("t1", "u1", 500L));
        center.removeUserQuotaConfig("t1", "u1");
        assertThat(center.getUserQuotaConfig("t1", "u1")).isEmpty();
    }

    @Test
    void userQuota_blankUserOrTenant_rejected() {
        assertThatThrownBy(() -> new UserQuotaConfig("t1", " ", 500L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new UserQuotaConfig("", "u1", 500L))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
