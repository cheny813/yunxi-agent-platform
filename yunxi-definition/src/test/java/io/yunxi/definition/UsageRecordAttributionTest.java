package io.yunxi.definition;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** 用量记录归因五元组的默认值、非空归一与旧构造兼容测试。 */
class UsageRecordAttributionTest {

    @Test
    void legacyTwelveArgConstructorUsesCustomerDefaultAttribution() {
        UsageRecord row = new UsageRecord("t1", "app", "orgA", "site1", "u1", "m-a",
                "hi", 10, 5, "2026-12-31T00:00:00Z", "tr", "rp");

        assertThat(row.regionId()).isEmpty();
        assertThat(row.actorType()).isEqualTo(ActorType.END_USER);
        assertThat(row.sceneCode()).isEqualTo(AiScenes.AGENT_CHAT);
        assertThat(row.costBearerType()).isEqualTo(CostBearerType.TENANT);
        assertThat(row.costBearerId()).isEqualTo("t1");
        assertThat(row.chargeMode()).isEqualTo(ChargeMode.CUSTOMER_BILLABLE);
    }

    @Test
    void legacyThirteenArgConstructorKeepsRegionAndUsesDefaults() {
        UsageRecord row = new UsageRecord("t1", "app", "orgA", "110100", "site1", "u1", "m-a",
                "hi", 10, 5, "2026-12-31T00:00:00Z", "tr", "rp");

        assertThat(row.regionId()).isEqualTo("110100");
        assertThat(row.sceneCode()).isEqualTo(AiScenes.AGENT_CHAT);
        assertThat(row.costBearerId()).isEqualTo("t1");
        assertThat(row.chargeMode()).isEqualTo(ChargeMode.CUSTOMER_BILLABLE);
    }

    @Test
    void canonicalConstructorNormalizesNullableAttributionFields() {
        UsageRecord row = new UsageRecord("t1", "", "", "", "", "u1", "m-a", "", 0, 0,
                "2026-12-31T00:00:00Z", "", "", null, null, null, null, null);

        assertThat(row.actorType()).isEqualTo(ActorType.END_USER);
        assertThat(row.sceneCode()).isEqualTo(AiScenes.AGENT_CHAT);
        assertThat(row.costBearerType()).isEqualTo(CostBearerType.TENANT);
        assertThat(row.costBearerId()).isEqualTo("t1");
        assertThat(row.chargeMode()).isEqualTo(ChargeMode.CUSTOMER_BILLABLE);
    }

    @Test
    void canonicalConstructorAcceptsPlatformAbsorbedAttribution() {
        UsageRecord row = new UsageRecord("t1", "", "", "", "", "admin", "yunxi-model:x@openai:m", "", 12, 7,
                "2026-12-31T00:00:00Z", "tr", "rp",
                ActorType.STAFF, AiScenes.OPS_DIAGNOSIS, CostBearerType.PLATFORM, "platform",
                ChargeMode.PLATFORM_ABSORBED);

        assertThat(row.actorType()).isEqualTo(ActorType.STAFF);
        assertThat(row.sceneCode()).isEqualTo(AiScenes.OPS_DIAGNOSIS);
        assertThat(row.costBearerType()).isEqualTo(CostBearerType.PLATFORM);
        assertThat(row.costBearerId()).isEqualTo("platform");
        assertThat(row.chargeMode()).isEqualTo(ChargeMode.PLATFORM_ABSORBED);
    }

    @Test
    void costBearerIdIsNormalizedPerBearerTypeWhenBlank() {
        UsageRecord platform = new UsageRecord("t1", "", "", "", "", "", "m", "", 1, 1,
                "2026-12-31T00:00:00Z", "", "",
                ActorType.SYSTEM_JOB, AiScenes.SMART_REPORT, CostBearerType.PLATFORM, " ",
                ChargeMode.PLATFORM_ABSORBED);
        assertThat(platform.costBearerId()).isEqualTo("platform");

        UsageRecord org = new UsageRecord("t1", "", "orgA", "", "", "u", "m", "", 1, 1,
                "2026-12-31T00:00:00Z", "", "",
                ActorType.STAFF, AiScenes.RECIPE_COPILOT, CostBearerType.ORG, "",
                ChargeMode.CUSTOMER_BILLABLE);
        assertThat(org.costBearerId()).isEqualTo("orgA");
    }

    @Test
    void blankTenantStillRejected() {
        assertThatThrownBy(() -> new UsageRecord(" ", "app", "org", "site", "u", "m",
                "", 1, 1, "2026-12-31T00:00:00Z", "", ""))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
