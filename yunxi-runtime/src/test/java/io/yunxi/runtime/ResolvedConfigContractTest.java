package io.yunxi.runtime;

import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import org.junit.jupiter.api.Test;

/** 配置平面契约：AgentSpec 是定义的唯一真相源，不再保留取而不用的解析视图。 */
class ResolvedConfigContractTest {

    @Test
    void resolvedConfigViewIsRemovedFromProduction() throws IOException {
        Path root = repoRoot();
        Path view = root.resolve("yunxi-config/src/main/java/io/yunxi/config/ResolvedConfig.java");
        assertFalse(Files.exists(view), "ResolvedConfig 已删除，文件不应存在");

        String configCenter = read(root, "yunxi-config/src/main/java/io/yunxi/config/ConfigCenter.java");
        assertFalse(configCenter.contains("ResolvedConfig"), "ConfigCenter 不得再声明解析视图契约");
        assertFalse(configCenter.contains("resolve(AgentSpec"), "ConfigCenter 不得再提供 resolve(AgentSpec)");

        String agentConfigurer = read(root, "yunxi-runtime/src/main/java/io/yunxi/runtime/AgentConfigurer.java");
        assertFalse(agentConfigurer.contains("ResolvedConfig"), "AgentConfigurer 不得再引用解析视图");
        assertFalse(agentConfigurer.contains("configCenter.resolve("), "AgentConfigurer 不得再取而不用地调用 resolve");
    }

    private static Path repoRoot() {
        Path dir = Paths.get("").toAbsolutePath();
        while (dir != null) {
            if (Files.exists(dir.resolve("pom.xml")) && Files.isDirectory(dir.resolve("yunxi-config"))) {
                return dir;
            }
            dir = dir.getParent();
        }
        throw new IllegalStateException("未找到仓库根目录");
    }

    private static String read(Path root, String relative) throws IOException {
        return Files.readString(root.resolve(relative), StandardCharsets.UTF_8);
    }
}
