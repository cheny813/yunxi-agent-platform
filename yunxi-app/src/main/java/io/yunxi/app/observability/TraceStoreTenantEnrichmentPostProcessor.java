package io.yunxi.app.observability;

import io.yunxi.observability.TraceStore;
import io.yunxi.runtime.tenant.TenantConfig;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * 轨迹租户维度的统一装配：所有 {@link TraceStore} bean 初始化后自动包装为
 * {@link TenantEnrichingTraceStore}，出口从统一身份上下文注入 tenantId，空租户归一为默认租户。
 *
 * <p>与 {@link AuditSinkTenantEnrichmentPostProcessor} 同机制：standalone / cluster / 自定义 store 全覆盖，
 * 业务写入点零改动；重复包装由类型判断避免。默认租户取 {@link TenantConfig#defaultTenant()}，
 * 与入站解析的回落语义同源。</p>
 */
@Component
@Order(1)
public class TraceStoreTenantEnrichmentPostProcessor implements BeanPostProcessor {

    /** 多租户轴配置提供者：延迟到 TraceStore 实例化时解析，避免 BPP 构造期提前触发 @Configuration 装配。 */
    private final ObjectProvider<TenantConfig> tenantConfigProvider;

    public TraceStoreTenantEnrichmentPostProcessor(ObjectProvider<TenantConfig> tenantConfigProvider) {
        this.tenantConfigProvider = tenantConfigProvider;
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof TraceStore && !(bean instanceof TenantEnrichingTraceStore)) {
            return new TenantEnrichingTraceStore((TraceStore) bean,
                    tenantConfigProvider.getObject().defaultTenant());
        }
        return bean;
    }
}
