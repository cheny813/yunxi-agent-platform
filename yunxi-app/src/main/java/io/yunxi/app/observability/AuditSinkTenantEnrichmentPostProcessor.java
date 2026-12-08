package io.yunxi.app.observability;

import io.yunxi.observability.AuditSink;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * 审计租户维度的统一装配：所有 {@link AuditSink} bean 在初始化后自动包装为
 * {@link TenantEnrichingAuditSink}，出口从统一身份上下文注入 tenantId。
 *
 * <p>这是"单一真相源"的 Spring 原生实现——standalone / cluster / 自定义 sink 全部覆盖，
 * 业务写入点零改动；重复包装由类型判断避免（已是 TenantEnrichingAuditSink 的不再包装）。</p>
 */
@Component
@Order(1)
public class AuditSinkTenantEnrichmentPostProcessor implements BeanPostProcessor {

    /** Bean 初始化后：把未包装的 AuditSink 自动包成 TenantEnrichingAuditSink。 */
    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof AuditSink && !(bean instanceof TenantEnrichingAuditSink)) {
            return new TenantEnrichingAuditSink((AuditSink) bean);
        }
        return bean;
    }
}
