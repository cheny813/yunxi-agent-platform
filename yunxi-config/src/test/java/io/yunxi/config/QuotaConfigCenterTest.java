package io.yunxi.config;

import io.yunxi.definition.OrgQuotaConfig;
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
        center.registerTenantQuotaConfig(new TenantQuotaConfig("t1", 10L, null, null, null, null, null));
        center.registerTenantQuotaConfig(new TenantQuotaConfig("t1", 20L, 5L, null, 1000L, null, null));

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
        center.registerTenantQuotaConfig(new TenantQuotaConfig("t1", null, null, null, null, null, null));
        assertThat(center.getTenantQuotaConfig("t1")).isPresent();
        assertThat(center.getTenantQuotaConfig("t1").get().toQuota()).isEmpty();
    }

    @Test
    void tenantQuota_missing_returnsEmpty() {
        assertThat(center.getTenantQuotaConfig("nope")).isEmpty();
    }

    @Test
    void tenantQuota_removeRestoresUnlimited() {
        center.registerTenantQuotaConfig(new TenantQuotaConfig("t1", 10L, null, null, null, null, null));
        center.removeTenantQuotaConfig("t1");
        assertThat(center.getTenantQuotaConfig("t1")).isEmpty();
    }

    @Test
    void tenantQuota_blankTenantId_rejected() {
        assertThatThrownBy(() -> new TenantQuotaConfig(" ", 10L, null, null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void userQuota_registerAndReadByTenant() {
        center.registerUserQuotaConfig(new UserQuotaConfig("t1", "u1", 500L, null));
        center.registerUserQuotaConfig(new UserQuotaConfig("t1", "u2", 300L, null));
        center.registerUserQuotaConfig(new UserQuotaConfig("t2", "u1", 999L, null));

        assertThat(center.getUserQuotaConfig("t1", "u1")).isPresent();
        assertThat(center.getUserQuotaConfig("t1", "u1").get().dailyTokenLimit()).isEqualTo(500L);
        assertThat(center.getUserQuotaConfig("t1", "u1").get().itemId()).isEqualTo("t1:u1");
        assertThat(center.listUserQuotaConfigs("t1")).hasSize(2);
        assertThat(center.listUserQuotaConfigs("t2")).hasSize(1);
    }

    @Test
    void userQuota_overwriteLatestWins() {
        center.registerUserQuotaConfig(new UserQuotaConfig("t1", "u1", 500L, null));
        center.registerUserQuotaConfig(new UserQuotaConfig("t1", "u1", 800L, null));
        assertThat(center.getUserQuotaConfig("t1", "u1").get().dailyTokenLimit()).isEqualTo(800L);
    }

    @Test
    void userQuota_removeRestoresUnlimited() {
        center.registerUserQuotaConfig(new UserQuotaConfig("t1", "u1", 500L, null));
        center.removeUserQuotaConfig("t1", "u1");
        assertThat(center.getUserQuotaConfig("t1", "u1")).isEmpty();
    }

    @Test
    void userQuota_blankUserOrTenant_rejected() {
        assertThatThrownBy(() -> new UserQuotaConfig("t1", " ", 500L, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new UserQuotaConfig("", "u1", 500L, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void orgQuota_registerOverwriteAndRead_isolatedByTenantAndOrg() {
        center.registerOrgQuotaConfig(new OrgQuotaConfig("t1", "org-1", 100L, 1000L, null));
        center.registerOrgQuotaConfig(new OrgQuotaConfig("t1", "org-1", 200L, 2000L, null));
        center.registerOrgQuotaConfig(new OrgQuotaConfig("t1", "org-2", 50L, 500L, null));
        center.registerOrgQuotaConfig(new OrgQuotaConfig("t2", "org-1", 10L, 100L, null));

        OrgQuotaConfig loaded = center.getOrgQuotaConfig("t1", "org-1").orElseThrow();
        assertThat(loaded.dailyRequestLimit()).isEqualTo(200L);
        assertThat(loaded.dailyTokenLimit()).isEqualTo(2000L);
        assertThat(loaded.itemId()).isEqualTo("t1:org-1");
        assertThat(center.listOrgQuotaConfigs("t1")).hasSize(2);
        assertThat(center.listOrgQuotaConfigs("t2")).hasSize(1);
    }

    @Test
    void orgQuota_removeRestoresUnlimited() {
        center.registerOrgQuotaConfig(new OrgQuotaConfig("t1", "org-1", 100L, 1000L, null));
        center.removeOrgQuotaConfig("t1", "org-1");
        assertThat(center.getOrgQuotaConfig("t1", "org-1")).isEmpty();
    }

    @Test
    void orgQuota_blankOrgOrTenant_rejected() {
        assertThatThrownBy(() -> new OrgQuotaConfig("t1", " ", 100L, 1000L, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OrgQuotaConfig("", "org-1", 100L, 1000L, null))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
