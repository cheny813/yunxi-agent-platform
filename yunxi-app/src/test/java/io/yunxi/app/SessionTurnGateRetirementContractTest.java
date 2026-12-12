package io.yunxi.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * 架构契约：旧会话轮次闸门（SessionTurnGuard 及其装配路径）退役后，生产源码必须零命中。
 *
 * <p>统一执行内核（Durable）落地后，轮次串行化由内核 lease/fencing 承载。本测试扫描
 * yunxi-app / yunxi-runtime / yunxi-fabric / yunxi-intelligence 四个模块的生产源码，锁定：
 * 会话执行路径不得再引用 {@code SessionTurnGuard}，框架网关不得再经 {@code setSessionTurnGate}
 * 注入闸门，分布式运行时契约不得再暴露 {@code sessionTurnGate}。Redis keyed 租约锁
 * （RedisSessionTurnGate，框架 SessionTurnGate 语义）仅服务 MUSE 演进等离线批处理互斥，不在本断言范围。</p>
 */
class SessionTurnGateRetirementContractTest {

    /** 扫描范围：四个相关模块的生产源码根。 */
    private static final List<String> MODULE_MAIN_ROOTS = List.of(
            "src/main/java",
            "../yunxi-runtime/src/main/java",
            "../yunxi-fabric/src/main/java",
            "../yunxi-intelligence/src/main/java");

    /** 退役 token：生产源码零命中。 */
    private static final List<String> RETIRED_TOKENS = List.of(
            "SessionTurnGuard",
            "setSessionTurnGate");

    @Test
    void retiredTurnGatePathsHaveZeroProductionReferences() throws IOException {
        List<String> sources = readProductionSources();
        assertThat(sources).isNotEmpty();

        for (String token : RETIRED_TOKENS) {
            List<String> offenders = new ArrayList<>();
            for (String source : sources) {
                if (source.contains(token)) {
                    offenders.add(token);
                }
            }
            assertThat(offenders)
                    .as("退役 token %s 在生产源码中必须零命中（命中 %d 处）", token, offenders.size())
                    .isEmpty();
        }
    }

    @Test
    void distributedRuntimeConfigNoLongerExposesSessionTurnGate() throws IOException {
        List<String> sources = readProductionSources();
        String contract = sources.stream()
                .filter(source -> source.contains("interface DistributedRuntimeConfig"))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("DistributedRuntimeConfig 源码未找到"));
        assertThat(contract).doesNotContain("sessionTurnGate");
    }

    private static List<String> readProductionSources() throws IOException {
        List<String> sources = new ArrayList<>();
        for (String root : MODULE_MAIN_ROOTS) {
            Path dir = Path.of(root);
            if (!Files.isDirectory(dir)) {
                continue;
            }
            try (Stream<Path> paths = Files.walk(dir)) {
                paths.filter(p -> p.toString().endsWith(".java")).forEach(p -> {
                    try {
                        sources.add(Files.readString(p));
                    } catch (IOException e) {
                        throw new java.io.UncheckedIOException(e);
                    }
                });
            }
        }
        return sources;
    }
}
