package io.yunxi.runtime.tenant;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.yunxi.definition.TenantStatus;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 自报展示名 claim 的读取：独立键、与验签 scope 严格隔离、缺省空串。 */
class InvocationContextReportedClaimsTest {

    @Test
    void reportedClaimsAreReadFromIndependentKeys() {
        InvocationContext ctx = new InvocationContext("t1", TenantStatus.ACTIVE, "u1", "app1", "tr",
                Map.of(
                        InvocationContext.CLAIM_ORG_ID, "verified-org",
                        InvocationContext.CLAIM_REPORTED_ORG_ID, "reported-org",
                        InvocationContext.CLAIM_REPORTED_ORG_NAME, "康养总院",
                        InvocationContext.CLAIM_REPORTED_USER_NAME, "张三"));

        assertEquals("reported-org", ctx.reportedOrgId());
        assertEquals("康养总院", ctx.reportedOrgName());
        assertEquals("张三", ctx.reportedUserName());
        assertEquals("verified-org", ctx.orgId(), "自报 claim 不得污染验签 org scope");
    }

    @Test
    void reportedClaimsDefaultToEmptyString() {
        InvocationContext ctx = new InvocationContext("t1", TenantStatus.ACTIVE, "u1", "app1", "tr", Map.of());

        assertEquals("", ctx.reportedOrgId());
        assertEquals("", ctx.reportedOrgName());
        assertEquals("", ctx.reportedUserName());
    }
}
