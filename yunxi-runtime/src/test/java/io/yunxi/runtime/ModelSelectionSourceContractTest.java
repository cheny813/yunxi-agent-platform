package io.yunxi.runtime;

import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import org.junit.jupiter.api.Test;

/** 模型选择单一真相源契约：请求期选型只能由逐调用中间件承担。 */
class ModelSelectionSourceContractTest {

    @Test
    void productionCodeDoesNotUseAutoModelProvider() throws IOException {
        Path sourceRoot = Paths.get("src", "main", "java", "io", "yunxi", "runtime");
        Path legacyProvider = sourceRoot.resolve("AutoModelProvider.java");

        assertFalse(Files.exists(legacyProvider), "AutoModelProvider 入口选型已删除，文件不应存在");

        Path agentConfigurer = sourceRoot.resolve("AgentConfigurer.java");
        String source = Files.readString(agentConfigurer, StandardCharsets.UTF_8);
        assertFalse(source.contains("new AutoModelProvider("),
                "AgentConfigurer 不得再注入 AutoModelProvider");
    }
}
