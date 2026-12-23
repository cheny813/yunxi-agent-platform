package io.yunxi.app;

import io.yunxi.definition.AdminCredential;
import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * 管理端数据权限切面：统一解析请求中的租户归属并按当前账号白名单裁决。
 *
 * <p>汇总显式 tenantId 与所有资源 ID 反查结果（appId / agentId，含请求体字段）逐条校验；多个租户任一越权即拒绝。
 * 前端菜单隐藏只是体验，后端切面才是安全边界。全局列表端点按白名单收缩返回结果。</p>
 */
@Aspect
@Component
public class AdminDataScopeAspect {

    private final AdminIdentityResolver identityResolver;
    private final AdminDataScopeResourceResolver resourceResolver;

    public AdminDataScopeAspect(AdminIdentityResolver identityResolver,
            AdminDataScopeResourceResolver resourceResolver) {
        this.identityResolver = Objects.requireNonNull(identityResolver, "identityResolver");
        this.resourceResolver = Objects.requireNonNull(resourceResolver, "resourceResolver");
    }

    /** 在控制器方法执行前解析租户并校验归属。 */
    @Around("execution(* io.yunxi.app.admin..*Controller.*(..))"
            + " || execution(* io.yunxi.app.config..*Controller.*(..))"
            + " || execution(* io.yunxi.app.database..*Controller.*(..))")
    public Object checkTenantScope(ProceedingJoinPoint joinPoint) throws Throwable {
        Method method = joinPoint.getSignature().getDeclaringType().getMethod(
                joinPoint.getSignature().getName(),
                ((org.aspectj.lang.reflect.MethodSignature) joinPoint.getSignature()).getParameterTypes());
        List<String> tenantIds = extractTenantIds(method, joinPoint.getArgs());
        AdminCredential credential = identityResolver.current();

        if (!tenantIds.isEmpty()) {
            AdminDataScopeGuard.requireTenants(tenantIds, credential);
            return joinPoint.proceed();
        }

        Object result = joinPoint.proceed();
        if (result instanceof Collection<?>) {
            return AdminDataScopeGuard.filterByTenantScope(result, credential);
        }
        if (result instanceof ResponseEntity<?> response
                && response.getBody() instanceof Collection<?>) {
            return ResponseEntity.status(response.getStatusCode())
                    .headers(response.getHeaders())
                    .body(AdminDataScopeGuard.filterByTenantScope(response.getBody(), credential));
        }
        return result;
    }

    /** 汇总显式 tenantId 与所有间接资源 ID（路径参数、请求体中的 appId / agentId）对应的租户。 */
    List<String> extractTenantIds(Method method, Object[] args) {
        List<String> tenantIds = new ArrayList<>();
        String explicit = AdminDataScopeGuard.extractTenantId(method, args);
        if (explicit != null) {
            tenantIds.add(explicit);
        }
        if (args == null) {
            return tenantIds;
        }
        Parameter[] params = method.getParameters();
        for (int i = 0; i < params.length && i < args.length; i++) {
            String fromParam = resourceResolver.resolve(resourceType(params[i]), args[i]);
            if (fromParam != null && !fromParam.isBlank()) {
                tenantIds.add(fromParam);
            }
            tenantIds.addAll(resourceResolver.resolveAllFromBean(args[i]));
        }
        return tenantIds;
    }

    /** 资源类型优先取参数名，其次取 @PathVariable / @RequestParam 的 value / name。 */
    static String resourceType(Parameter parameter) {
        String name = parameter.getName();
        if ("appId".equals(name) || "agentId".equals(name)) {
            return name;
        }
        for (Annotation annotation : parameter.getAnnotations()) {
            if (annotation instanceof PathVariable path) {
                String resource = fromNames(path.value(), path.name());
                if (resource != null) {
                    return resource;
                }
            } else if (annotation instanceof RequestParam param) {
                String resource = fromNames(param.value(), param.name());
                if (resource != null) {
                    return resource;
                }
            }
        }
        return name;
    }

    /** 命中 appId / agentId 注解别名时返回资源类型，否则返回 null。 */
    private static String fromNames(String value, String name) {
        if ("appId".equals(value) || "appId".equals(name)) {
            return "appId";
        }
        if ("agentId".equals(value) || "agentId".equals(name)) {
            return "agentId";
        }
        return null;
    }
}
