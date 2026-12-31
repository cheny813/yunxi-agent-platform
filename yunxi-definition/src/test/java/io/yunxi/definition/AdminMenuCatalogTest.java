package io.yunxi.definition;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** 管理端菜单权限目录契约：新增智能排障菜单码纳入可授权清单。 */
class AdminMenuCatalogTest {

    @Test
    void diagnosticsMenuCodeIsRegisteredAndKnown() {
        assertThat(AdminMenuCatalog.CODES).contains("/diagnostics", "/traces");
        assertThat(AdminMenuCatalog.isKnown("/diagnostics")).isTrue();
        assertThat(AdminMenuCatalog.isKnown("/not-a-menu")).isFalse();
    }
}
