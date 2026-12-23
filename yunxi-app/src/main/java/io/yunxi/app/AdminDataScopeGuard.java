package io.yunxi.app;

import io.yunxi.definition.AdminCredential;
import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.Collection;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * 管理端数据权限的单点判定：从控制器方法参数中提取 tenantId，并按当前账号的租户范围裁决。
 *
 * <p>纯函数实现，不依赖 Spring 上下文；切面与端点共用同一判定，避免多份口径。</p>
 */
public final class AdminDataScopeGuard {

    private AdminDataScopeGuard() {
    }

    /**
     * 从方法参数中提取 tenantId，优先级：
     * ① {@code @PathVariable} / {@code @RequestParam} 标注且名为 tenantId 的字符串参数；
     * ② 参数对象（record / bean）的 {@code tenantId()} / {@code getTenantId()} 访问器。
     * 未命中返回 null（全局端点不参与数据过滤）。
     */
    public static String extractTenantId(Method method, Object[] args) {
        if (args == null) {
            return null;
        }
        Parameter[] params = method.getParameters();
        for (int i = 0; i < params.length && i < args.length; i++) {
            Object arg = args[i];
            if (arg == null) {
                continue;
            }
            if (arg instanceof String value
                    && ("tenantId".equals(params[i].getName()) || isTenantIdParam(params[i]))) {
                return value.isBlank() ? null : value;
            }
            String nested = extractFromBean(arg);
            if (nested != null) {
                return nested;
            }
        }
        return null;
    }

    /** 判定参数注解是否指向 tenantId。 */
    private static boolean isTenantIdParam(Parameter parameter) {
        for (Annotation annotation : parameter.getAnnotations()) {
            if (annotation instanceof PathVariable path) {
                if ("tenantId".equals(path.value()) || "tenantId".equals(path.name())) {
                    return true;
                }
            } else if (annotation instanceof RequestParam param) {
                if ("tenantId".equals(param.value()) || "tenantId".equals(param.name())) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 从参数对象读取 tenantId 访问器（record 或 JavaBean）。 */
    private static String extractFromBean(Object bean) {
        for (String name : new String[]{"tenantId", "getTenantId"}) {
            try {
                Method accessor = bean.getClass().getMethod(name);
                Object value = accessor.invoke(bean);
                if (value instanceof String str && !str.isBlank()) {
                    return str;
                }
            } catch (ReflectiveOperationException ignored) {
                // 不是带 tenantId 访问器的请求对象。
            }
        }
        return null;
    }

    /** 账号是否可访问给定租户；缺少身份时拒绝，tenantId 为空表示全局端点不参与过滤。 */
    public static boolean canAccess(AdminCredential credential, String tenantId) {
        return credential != null && (tenantId == null || credential.canAccessTenant(tenantId));
    }

    /** 批量写入前逐条校验租户归属，任一越权即整体拒绝。 */
    public static void requireTenants(Collection<String> tenantIds, AdminCredential credential) {
        if (tenantIds == null) {
            return;
        }
        for (String tenantId : tenantIds) {
            if (!canAccess(credential, tenantId)) {
                throw new AccessDeniedException(deniedMessage(tenantId));
            }
        }
    }

    /** 越权拒绝消息。 */
    public static String deniedMessage(String tenantId) {
        return "无权访问租户 " + tenantId + " 的数据";
    }

    /**
     * 对无 tenantId 参数的全局列表结果按租户白名单收缩：带 tenantId 访问器的元素仅保留已授权租户，
     * 无 tenantId 的全局元素保留；ALL 范围原样返回。身份缺失直接拒绝；非集合类型原样返回。
     */
    public static Object filterByTenantScope(Object result, AdminCredential credential) {
        if (credential == null) {
            throw new AccessDeniedException("管理面缺少身份");
        }
        if (result == null
                || credential.tenantScope() == io.yunxi.definition.AdminTenantScope.ALL
                || !(result instanceof java.util.Collection<?> collection)) {
            return result;
        }
        java.util.List<Object> filtered = new java.util.ArrayList<>();
        for (Object item : collection) {
            String tenantId = item == null ? null : extractFromBean(item);
            if (tenantId == null || credential.canAccessTenant(tenantId)) {
                filtered.add(item);
            }
        }
        return filtered;
    }
}
