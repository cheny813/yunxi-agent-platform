package io.yunxi.app;

import org.quartz.spi.TriggerFiredBundle;
import org.springframework.beans.factory.config.AutowireCapableBeanFactory;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.springframework.scheduling.quartz.SpringBeanJobFactory;

/** 让 Quartz 创建的 Job 也经 Spring 注入平台 Bean，避免静态全局上下文。 */
public class YunxiSpringBeanJobFactory extends SpringBeanJobFactory
        implements ApplicationContextAware {

    /** Spring Bean 工厂：用于对 Quartz 创建的 Job 实例执行依赖注入。 */
    private AutowireCapableBeanFactory beanFactory;

    /** 保存 Spring 上下文暴露的 Bean 工厂，供 Job 实例注入使用。 */
    @Override
    public void setApplicationContext(ApplicationContext applicationContext) {
        this.beanFactory = applicationContext.getAutowireCapableBeanFactory();
    }

    /** 创建 Job 实例后交给 Spring 完成自动注入（工厂为空时直接返回原实例）。 */
    @Override
    protected Object createJobInstance(TriggerFiredBundle bundle) throws Exception {
        Object job = super.createJobInstance(bundle);
        if (beanFactory != null) {
            beanFactory.autowireBean(job);
        }
        return job;
    }
}
