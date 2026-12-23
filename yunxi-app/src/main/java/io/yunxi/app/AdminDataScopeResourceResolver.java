package io.yunxi.app;

import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.CustomAgentDefinition;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Component;

/** 管理数据权限的间接资源解析：从资源 ID 反查租户，供统一切面裁决。 */
@Component
public class AdminDataScopeResourceResolver {

    private final ConfigCenter configCenter;

    public AdminDataScopeResourceResolver(ConfigCenter configCenter) {
        this.configCenter = Objects.requireNonNull(configCenter, "configCenter");
    }

    /** 解析资源参数对应的租户 ID；无法解析或未命中返回 null。 */
    public String resolve(String parameterName, Object value) {
        if (!(value instanceof String id) || id.isBlank()) {
            return null;
        }
        if ("appId".equals(parameterName)) {
            return configCenter.getApplication(id)
                    .map(application -> application.tenantId())
                    .orElse(null);
        }
        if ("agentId".equals(parameterName)) {
            try {
                return CustomAgentDefinition.tenantIdOf(id);
            } catch (IllegalArgumentException ignored) {
                return null;
            }
        }
        return null;
    }

    /** 从请求体对象反查全部租户：appId 与 agentId 同时存在时逐项解析，不允许短路漏检。 */
    public List<String> resolveAllFromBean(Object value) {
        List<String> tenantIds = new ArrayList<>();
        if (value == null) {
            return tenantIds;
        }
        for (String[] source : new String[][]{{"appId", "getAppId"}, {"agentId", "getAgentId"}}) {
            String id = readString(value, source[0], source[1]);
            if (id == null) {
                continue;
            }
            String tenantId = resolve(source[0], id);
            if (tenantId != null && !tenantId.isBlank()) {
                tenantIds.add(tenantId);
            }
        }
        return List.copyOf(tenantIds);
    }

    /** 按 record / JavaBean 两种访问器读取字符串字段，缺失或空白返回 null。 */
    private static String readString(Object bean, String recordAccessor, String beanAccessor) {
        for (String name : new String[]{recordAccessor, beanAccessor}) {
            try {
                Method accessor = bean.getClass().getMethod(name);
                Object value = accessor.invoke(bean);
                if (value instanceof String str && !str.isBlank()) {
                    return str;
                }
            } catch (ReflectiveOperationException ignored) {
                // 该请求对象没有这种访问器。
            }
        }
        return null;
    }
}
