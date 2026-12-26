package io.yunxi.app;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 应用平面。yunxi 目标架构的可执行入口。启动后装配全部核心 Bean，并将四协议聚合入口
 * （{@code IngressGateway}）暴露为 HTTP 服务。
 *
 * <p>调度器由 {@link SchedulerConfiguration} 按配置自建并持有，生命周期由应用上下文统一收口。</p>
 */
@SpringBootApplication(
        scanBasePackages = {"io.yunxi.app", "io.yunxi.runtime", "io.yunxi.intelligence", "io.yunxi.a2ui"})
public class YunxiApplication {

    /** 平台入口：启动 Spring Boot 应用，装配全部核心 Bean 并暴露四协议聚合入口。 */
    public static void main(String[] args) {
        SpringApplication.run(YunxiApplication.class, args);
    }
}
