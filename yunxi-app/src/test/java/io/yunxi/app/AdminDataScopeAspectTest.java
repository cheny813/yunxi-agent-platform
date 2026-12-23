package io.yunxi.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.yunxi.config.InMemoryConfigCenter;
import io.yunxi.definition.AdminAccountStatus;
import io.yunxi.definition.AdminCredential;
import io.yunxi.definition.AdminTenantScope;
import io.yunxi.definition.RegisteredApplication;
import java.lang.reflect.Method;
import java.util.List;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.reflect.MethodSignature;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.PathVariable;

/** 数据权限织入点：汇总多个租户来源、按注解识别资源、收缩全局集合结果。 */
class AdminDataScopeAspectTest {

    private record MultiSourceRequest(String appId, String agentId) {
    }

    private record TenantRow(String tenantId) {
    }

    private AdminIdentityResolver identityResolver;
    private AdminDataScopeAspect aspect;
    private AdminCredential limited;

    @BeforeEach
    void setUp() {
        InMemoryConfigCenter configCenter = new InMemoryConfigCenter();
        configCenter.registerApplication(RegisteredApplication.active(
                "app-1", "t1", "应用一", false));
        identityResolver = mock(AdminIdentityResolver.class);
        limited = new AdminCredential("ops", "hash", "now",
                AdminAccountStatus.ACTIVE, List.of("*"), AdminTenantScope.LIST, List.of("t1"));
        when(identityResolver.current()).thenReturn(limited);
        aspect = new AdminDataScopeAspect(identityResolver,
                new AdminDataScopeResourceResolver(configCenter));
    }

    public void multiSourceEndpoint(MultiSourceRequest request) {
    }

    public void annotatedEndpoint(@PathVariable("appId") String id) {
    }

    public List<TenantRow> listRows() {
        return List.of();
    }

    @Test
    void collectsEveryResourceTenantFromRequestBody() throws Exception {
        Method method = getClass().getDeclaredMethod("multiSourceEndpoint", MultiSourceRequest.class);

        assertEquals(List.of("t1", "t2"), aspect.extractTenantIds(method,
                new Object[]{new MultiSourceRequest("app-1", "custom.t2.recipe-helper")}));
    }

    @Test
    void recognizesResourceFromPathVariableAnnotation() throws Exception {
        Method method = getClass().getDeclaredMethod("annotatedEndpoint", String.class);

        assertEquals(List.of("t1"), aspect.extractTenantIds(method, new Object[]{"app-1"}));
    }

    @Test
    void rejectsWhenAnyResourceTenantIsOutsideWhitelist() throws Throwable {
        Method method = getClass().getDeclaredMethod("multiSourceEndpoint", MultiSourceRequest.class);
        ProceedingJoinPoint joinPoint = joinPoint(method,
                new Object[]{new MultiSourceRequest("app-1", "custom.t2.recipe-helper")});

        assertThrows(AccessDeniedException.class, () -> aspect.checkTenantScope(joinPoint));
        verify(joinPoint, never()).proceed();
    }

    @Test
    void filtersResponseEntityCollectionForRestrictedAdmin() throws Throwable {
        Method method = getClass().getDeclaredMethod("listRows");
        ProceedingJoinPoint joinPoint = joinPoint(method, new Object[0]);
        when(joinPoint.proceed()).thenReturn(ResponseEntity.ok(
                List.of(new TenantRow("t1"), new TenantRow("t2"))));

        Object result = aspect.checkTenantScope(joinPoint);

        assertTrue(result instanceof ResponseEntity<?>);
        Object body = ((ResponseEntity<?>) result).getBody();
        assertTrue(body instanceof List<?>);
        assertEquals(List.of(new TenantRow("t1")), body);
    }

    private static ProceedingJoinPoint joinPoint(Method method, Object[] args) {
        MethodSignature signature = mock(MethodSignature.class);
        when(signature.getDeclaringType()).thenReturn(method.getDeclaringClass());
        when(signature.getName()).thenReturn(method.getName());
        when(signature.getParameterTypes()).thenReturn(method.getParameterTypes());
        ProceedingJoinPoint joinPoint = mock(ProceedingJoinPoint.class);
        when(joinPoint.getSignature()).thenReturn(signature);
        when(joinPoint.getArgs()).thenReturn(args);
        return joinPoint;
    }
}
