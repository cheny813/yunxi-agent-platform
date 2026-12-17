package io.yunxi.example.nutritionist.bff;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.event.EventListener;

/**
 * 独立运行的营养师前端后端代理服务入口。
 */
@SpringBootApplication
@EnableConfigurationProperties(BffProperties.class)
public class NutritionistBffApplication {

    private static final Logger log = LoggerFactory.getLogger(NutritionistBffApplication.class);

    private final BffProperties properties;

    public NutritionistBffApplication(BffProperties properties) {
        this.properties = properties;
    }

    public static void main(String[] args) {
        SpringApplication.run(NutritionistBffApplication.class, args);
    }

    /**
     * 启动就绪即打印关键运行参数（端口 / 上游地址 / 断言开关 / 会话存储），
     * 后台启动时凭这行日志确认服务真正起来并开始监听。
     */
    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        log.info("Nutritionist BFF 启动完成: port={}, upstream={}, end-user-assertion={}, session-store={}",
                properties.getPort(), properties.getBaseUrl(), properties.isEndUserAssertionEnabled(),
                properties.getSessionStorePath() == null || properties.getSessionStorePath().isBlank()
                        ? "memory" : properties.getSessionStorePath());
    }
}
