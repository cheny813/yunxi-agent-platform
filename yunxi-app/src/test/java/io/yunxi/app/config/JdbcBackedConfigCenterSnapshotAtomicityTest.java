package io.yunxi.app.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Field;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/**
 * 配置中心快照原子性契约：租户配置族（租户/应用/凭证/身份/策略/分配）必须由单个不可变快照整体替换，
 * 不得拆成多个 volatile 字段逐条赋值——否则并发读线程可观察到"新租户 + 旧凭证"的撕裂快照，
 * 造成停用租户仍持有有效凭证等安全状态不一致。
 */
class JdbcBackedConfigCenterSnapshotAtomicityTest {

    @Test
    void tenantFamilyIsHeldInSingleImmutableSnapshotField() {
        Field[] fields = JdbcBackedConfigCenter.class.getDeclaredFields();

        // 租户族聚合字段必须存在且唯一。
        assertThat(Arrays.stream(fields)
                .filter(f -> f.getType().getSimpleName().equals("TenantImage"))
                .count()).as("租户配置族应由单一 TenantImage 快照承载").isEqualTo(1);

        // 不许保留逐条赋值的旧 volatile 字段（撕裂根因）。
        for (String legacy : new String[] {"tenants", "applications", "credentials", "identityLinks",
                "callerPolicies", "allocation"}) {
            assertThat(Arrays.stream(fields).anyMatch(f -> f.getName().equals(legacy)))
                    .as("不应存在独立字段 %s，否则快照仍可撕裂", legacy).isFalse();
        }
    }
}
