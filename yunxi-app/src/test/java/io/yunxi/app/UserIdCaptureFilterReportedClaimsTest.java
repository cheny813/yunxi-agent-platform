package io.yunxi.app;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.yunxi.runtime.ProtocolUserIdResolver;
import io.yunxi.runtime.tenant.CallIdentity;
import io.yunxi.runtime.tenant.InvocationContext;
import io.yunxi.runtime.tenant.TenantIdentityResolver;
import jakarta.servlet.FilterChain;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * 入口过滤器把第三方自报展示名（机构 ID / 机构名 / 用户名）落入 InvocationContext 的独立 claim 键，
 * 与验签 scope 严格隔离——自报名不参与身份判定，只供观测表与下拉展示。
 */
class UserIdCaptureFilterReportedClaimsTest {

    private MockHttpServletRequest request;
    private MockHttpServletResponse response;

    @BeforeEach
    void setUp() {
        request = new MockHttpServletRequest();
        response = new MockHttpServletResponse();
        InvocationContext.clear();
    }

    @AfterEach
    void tearDown() {
        InvocationContext.clear();
    }

    @Test
    void verifiedBranchCapturesReportedClaimsWithoutTouchingScope() throws Exception {
        request.addHeader("X-Yunxi-Reported-Org", "reported-org-7");
        request.addHeader("X-Yunxi-Reported-Org-Name", "康养总院");
        request.addHeader("X-Yunxi-Reported-User-Name", "张三");
        TenantIdentityResolver spi = headers -> Optional.of(
                new CallIdentity("t1", "u-1", "app-1", "org-9", "site-3"));
        UserIdCaptureFilter filter = new UserIdCaptureFilter(new ProtocolUserIdResolver(), spi, false, null);

        FilterChain chain = (req, res) -> {
            InvocationContext ctx = InvocationContext.current();
            assertEquals("reported-org-7", ctx.reportedOrgId());
            assertEquals("康养总院", ctx.reportedOrgName());
            assertEquals("张三", ctx.reportedUserName());
            assertEquals("org-9", ctx.orgId(), "自报机构不得覆盖验签 org scope");
            assertEquals("site-3", ctx.siteId());
        };
        filter.doFilter(request, response, chain);
    }

    @Test
    void legacyBranchAlsoCapturesReportedClaims() throws Exception {
        request.addHeader("X-Tenant-Id", "legacy-tenant");
        request.addHeader("X-Yunxi-User", "header-user");
        request.addHeader("X-Yunxi-Reported-Org", "dev-org");
        request.addHeader("X-Yunxi-Reported-Org-Name", "开发机构");
        request.addHeader("X-Yunxi-Reported-User-Name", "李四");
        UserIdCaptureFilter filter =
                new UserIdCaptureFilter(new ProtocolUserIdResolver(), null, false, null);

        FilterChain chain = (req, res) -> {
            InvocationContext ctx = InvocationContext.current();
            assertEquals("dev-org", ctx.reportedOrgId());
            assertEquals("开发机构", ctx.reportedOrgName());
            assertEquals("李四", ctx.reportedUserName());
        };
        filter.doFilter(request, response, chain);
    }

    @Test
    void percentEncodedReportedNamesAreDecoded() throws Exception {
        // HTTP 头仅承载 ASCII：第三方 BFF 对中文展示名做 form-urlencoded 编码，入口须还原。
        request.addHeader("X-Yunxi-Reported-Org-Name",
                java.net.URLEncoder.encode("康养助餐总院", java.nio.charset.StandardCharsets.UTF_8));
        request.addHeader("X-Yunxi-Reported-User-Name",
                java.net.URLEncoder.encode("张三", java.nio.charset.StandardCharsets.UTF_8));
        TenantIdentityResolver spi = headers -> Optional.of(new CallIdentity("t1", "u-1", "app-1"));
        UserIdCaptureFilter filter = new UserIdCaptureFilter(new ProtocolUserIdResolver(), spi, false, null);

        FilterChain chain = (req, res) -> {
            InvocationContext ctx = InvocationContext.current();
            assertEquals("康养助餐总院", ctx.reportedOrgName());
            assertEquals("张三", ctx.reportedUserName());
        };
        filter.doFilter(request, response, chain);
    }

    @Test
    void missingReportedHeadersYieldEmptyClaims() throws Exception {
        TenantIdentityResolver spi = headers -> Optional.of(new CallIdentity("t1", "u-1", "app-1"));
        UserIdCaptureFilter filter = new UserIdCaptureFilter(new ProtocolUserIdResolver(), spi, false, null);

        FilterChain chain = (req, res) -> {
            InvocationContext ctx = InvocationContext.current();
            assertEquals("", ctx.reportedOrgId());
            assertEquals("", ctx.reportedOrgName());
            assertEquals("", ctx.reportedUserName());
        };
        filter.doFilter(request, response, chain);
    }
}
