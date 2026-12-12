package io.yunxi.example.nutritionist.bff;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

/**
 * 独立运行的营养师前端后端代理服务入口。
 */
@SpringBootApplication
@EnableConfigurationProperties(BffProperties.class)
public class NutritionistBffApplication {

    public static void main(String[] args) {
        SpringApplication.run(NutritionistBffApplication.class, args);
    }
}
