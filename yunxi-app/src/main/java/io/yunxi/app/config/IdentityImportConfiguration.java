package io.yunxi.app.config;

import io.yunxi.config.identity.StaticIdentitySource;
import java.nio.file.Path;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * 身份来源批量导入装配：仅当运维显式配置 {@code yunxi.identity.import.csv-path} 时才装配
 * 静态身份来源（默认关）。来源名经 {@code yunxi.identity.import.source-name} 自定义（默认 static）。
 */
@Configuration
public class IdentityImportConfiguration {

    /**
     * 静态身份来源：CSV 清单路径来自 {@code yunxi.identity.import.csv-path}；
     * 未配置即无 bean，导入端点无此来源可选。
     */
    @Bean
    @ConditionalOnProperty(name = "yunxi.identity.import.csv-path")
    public StaticIdentitySource staticIdentitySource(Environment env) {
        return new StaticIdentitySource(
                env.getProperty("yunxi.identity.import.source-name", "static"),
                Path.of(env.getProperty("yunxi.identity.import.csv-path")));
    }
}
