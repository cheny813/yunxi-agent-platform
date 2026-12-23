package io.yunxi.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.yunxi.definition.AdminAccountStatus;
import io.yunxi.definition.AdminCredential;
import io.yunxi.definition.AdminTenantScope;
import java.lang.reflect.Method;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

/** 数据权限参数提取与越权判定的单元测试（不依赖 Spring 上下文）。 */
class AdminDataScopeGuardTest {

    private record TenantScopedRequest(String tenantId, String name) {
    }

    private record UnscopedRequest(String name) {
    }

    @SuppressWarnings("unused")
    private static class BeanTenantRequest {
        public String getTenantId() {
            return "t-bean";
        }
    }

    @SuppressWarnings("unused")
    private void pathMethod(@PathVariable String tenantId, String other) {
    }

    @SuppressWarnings("unused")
    private void queryMethod(@RequestParam("tenantId") String tid) {
    }

    @SuppressWarnings("unused")
    private void bodyMethod(TenantScopedRequest request, UnscopedRequest other) {
    }

    @SuppressWarnings("unused")
    private void beanMethod(BeanTenantRequest request) {
    }

    @Test
    void extractTenantIdFromPathVariableAnnotation() throws Exception {
        Method method = getClass().getDeclaredMethod("pathMethod", String.class, String.class);
        assertEquals("t1", AdminDataScopeGuard.extractTenantId(method, new Object[]{"t1", "x"}));
    }

    @Test
    void extractTenantIdFromRequestParamAnnotation() throws Exception {
        Method method = getClass().getDeclaredMethod("queryMethod", String.class);
        assertEquals("t2", AdminDataScopeGuard.extractTenantId(method, new Object[]{"t2"}));
    }

    @Test
    void extractTenantIdFromBodyRecordAccessor() throws Exception {
        Method method = getClass().getDeclaredMethod("bodyMethod",
                TenantScopedRequest.class, UnscopedRequest.class);
        assertEquals("t3", AdminDataScopeGuard.extractTenantId(method,
                new Object[]{new TenantScopedRequest("t3", "n"), new UnscopedRequest("n")}));
    }

    @Test
    void extractTenantIdFromJavaBeanAccessor() throws Exception {
        Method method = getClass().getDeclaredMethod("beanMethod", BeanTenantRequest.class);

        assertEquals("t-bean", AdminDataScopeGuard.extractTenantId(method,
                new Object[]{new BeanTenantRequest()}));
    }

    @Test
    void noTenantIdReturnsNull() throws Exception {
        Method method = getClass().getDeclaredMethod("bodyMethod",
                TenantScopedRequest.class, UnscopedRequest.class);
        assertNull(AdminDataScopeGuard.extractTenantId(method,
                new Object[]{null, new UnscopedRequest("n")}));
        Method path = getClass().getDeclaredMethod("pathMethod", String.class, String.class);
        assertNull(AdminDataScopeGuard.extractTenantId(path, new Object[]{null, "x"}));
    }

    @Test
    void checkAccessHonorsTenantScope() {
        AdminCredential all = new AdminCredential("admin", "hash", "now",
                AdminAccountStatus.ACTIVE, List.of("*"), AdminTenantScope.ALL, List.of());
        AdminCredential limited = new AdminCredential("ops", "hash", "now",
                AdminAccountStatus.ACTIVE, List.of("*"), AdminTenantScope.LIST, List.of("t1"));

        assertTrue(AdminDataScopeGuard.canAccess(all, "t-any"));
        assertTrue(AdminDataScopeGuard.canAccess(limited, "t1"));
        assertFalse(AdminDataScopeGuard.canAccess(limited, "t2"));
        assertTrue(AdminDataScopeGuard.canAccess(limited, null), "无租户参数的全局端点不参与数据过滤");
        assertFalse(AdminDataScopeGuard.canAccess(null, "t1"), "缺少身份时禁止访问租户数据");
    }

    @Test
    void unauthorizedMessageIncludesTenant() {
        assertEquals("无权访问租户 t2 的数据", AdminDataScopeGuard.deniedMessage("t2"));
    }

    @Test
    void filterCollectionByTenantWhitelist() {
        AdminCredential limited = new AdminCredential("ops", "hash", "now",
                AdminAccountStatus.ACTIVE, List.of("*"), AdminTenantScope.LIST, List.of("t1"));
        var input = List.of(new TenantScopedRequest("t1", "a"),
                new TenantScopedRequest("t2", "b"), new UnscopedRequest("c"));

        @SuppressWarnings("unchecked")
        java.util.List<Object> result = (java.util.List<Object>) AdminDataScopeGuard.filterByTenantScope(input, limited);
        assertEquals(2, result.size());
        assertTrue(result.contains(input.get(0)), "授权租户的行保留");
        assertTrue(result.contains(input.get(2)), "无 tenantId 的全局行保留");
    }

    @Test
    void filterCollectionRejectsMissingIdentity() {
        var input = List.of(new TenantScopedRequest("t1", "a"));

        assertThrows(AccessDeniedException.class,
                () -> AdminDataScopeGuard.filterByTenantScope(input, null));
    }

    @Test
    void allScopeDoesNotFilterCollection() {
        AdminCredential all = AdminCredential.fullAccess("admin", "hash");
        var input = List.of(new TenantScopedRequest("t1", "a"), new TenantScopedRequest("t2", "b"));
        assertEquals(input, AdminDataScopeGuard.filterByTenantScope(input, all));
    }

    @Test
    void requireTenantsRejectsAnyDisallowedRow() {
        AdminCredential limited = new AdminCredential("ops", "hash", "now",
                AdminAccountStatus.ACTIVE, List.of("*"), AdminTenantScope.LIST, List.of("t1"));

        assertThrows(AccessDeniedException.class,
                () -> AdminDataScopeGuard.requireTenants(List.of("t1", "t2"), limited));
    }
}
