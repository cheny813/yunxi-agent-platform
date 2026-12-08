package io.yunxi.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * 架构契约：管理动作的写入入口必须有生产调用方，防止「闸门做完了但没人能触发」的半成品。
 *
 * <p>扫描 {@code yunxi-app/src/main/java} 全部生产源码（排除测试），对每个管理写入方法名
 * 断言：除定义处外至少出现一次调用。E2E 走查曾发现 {@code registerApplication} /
 * {@code markSuspended} / {@code markArchived} 只有测试桩调用、生产路径全断，
 * 导致「应用停用即时生效」形同虚设。此测试把该类缺陷锁在提交前。</p>
 */
class ManagementWritePathContractTest {

    private static final Path APP_MAIN = Path.of("src", "main", "java");

    /** 管理写入方法 → 至少一个生产调用方（方法名出现次数 > 定义次数）。 */
    private static final List<String> MANAGEMENT_WRITES = List.of(
            "registerApplication",
            "markSuspended",
            "markArchived");

    @Test
    void everyManagementWriteHasProductionCaller() throws IOException {
        List<String> sources;
        try (Stream<Path> paths = Files.walk(APP_MAIN)) {
            sources = paths.filter(p -> p.toString().endsWith(".java"))
                    .map(p -> {
                        try {
                            return Files.readString(p);
                        } catch (IOException e) {
                            throw new java.io.UncheckedIOException(e);
                        }
                    })
                    .toList();
        }
        assertThat(sources).isNotEmpty();

        for (String method : MANAGEMENT_WRITES) {
            long definitions = sources.stream()
                    .flatMap(source -> Stream.of(source.split("\\R")))
                    .filter(line -> line.contains(method + "(")
                            && (line.contains("void " + method) || line.contains("public " + method)))
                    .count();
            long occurrences = sources.stream()
                    .mapToLong(source -> countOccurrences(source, method + "("))
                    .sum();
            assertThat(occurrences)
                    .as("管理写入 %s 必须在 yunxi-app 生产代码中有调用方（当前仅 %d 处，其中 %d 处为定义）",
                            method, occurrences, definitions)
                    .isGreaterThan(definitions);
        }
    }

    private static long countOccurrences(String text, String token) {
        long count = 0;
        int from = 0;
        while ((from = text.indexOf(token, from)) >= 0) {
            count++;
            from += token.length();
        }
        return count;
    }
}
