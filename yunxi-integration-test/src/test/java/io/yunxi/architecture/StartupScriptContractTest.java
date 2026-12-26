package io.yunxi.architecture;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 后台启动脚本契约门禁：锁死“后台进程不挂控制台、启动管道不被后台进程持有”这一形态。
 *
 * <p>缺陷形态（Windows）：用 {@code Start-Process} 拉起 cmd.exe，Windows 会为它新建一个可见控制台窗口，
 * 窗口被关闭时系统向窗口内所有进程投递 CTRL_CLOSE_EVENT，JDK 把它映射成 SIGTERM，
 * 后台 JVM 会被直接抹掉、端口瞬间释放；同一形态还会因句柄继承让启动管道永远等不到 EOF。
 *
 * <p>因此约定：所有后台启动一律走 {@code scripts/Start-DetachedProcess.ps1}（DETACHED_PROCESS + 不继承句柄），
 * Linux 侧用 setsid/nohup 脱离会话。本门禁把这些约定写成断言，避免形态被无意改回。
 */
class StartupScriptContractTest {

    /** 承担后台启动的脚本清单（相对仓库根）。 */
    private static final List<String> LAUNCHERS = List.of(
            "start-yunxi.ps1",
            "yunxi-nutritionist-web/start-web.ps1",
            "yunxi-nutritionist-web/start-bff.ps1");

    /** 统一的无控制台启动器。 */
    private static final String LAUNCHER = "scripts/Start-DetachedProcess.ps1";

    @Test
    void launcherScriptsMustNotUseStartProcess() throws IOException {
        List<String> violations = new ArrayList<>();
        for (String script : LAUNCHERS) {
            Path file = findRepoRoot().resolve(script);
            Assertions.assertTrue(Files.isRegularFile(file), "启动脚本不存在: " + script);
            int lineNo = 0;
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                lineNo++;
                if (codePart(line).contains("Start-Process")) {
                    violations.add(script + ":" + lineNo + ": 不得用 Start-Process 启动后台进程");
                }
            }
        }
        if (!violations.isEmpty()) {
            Assertions.fail("后台启动方式回退（会新建可见控制台且持有启动管道）:\n"
                    + String.join("\n", violations));
        }
    }

    @Test
    void launcherScriptsMustUseTheDetachedLauncher() throws IOException {
        List<String> violations = new ArrayList<>();
        for (String script : LAUNCHERS) {
            Path file = findRepoRoot().resolve(script);
            String content = Files.readString(file, StandardCharsets.UTF_8);
            if (!content.contains("Start-DetachedProcess")) {
                violations.add(script + ": 未通过 scripts\\Start-DetachedProcess.ps1 启动后台进程");
            }
        }
        if (!violations.isEmpty()) {
            Assertions.fail("后台启动脚本未使用统一的无控制台启动器:\n" + String.join("\n", violations));
        }
    }

    @Test
    void detachedLauncherMustSpawnWithoutConsoleAndWithoutInheritedHandles() throws IOException {
        Path file = findRepoRoot().resolve(LAUNCHER);
        Assertions.assertTrue(Files.isRegularFile(file), "缺少无控制台启动器: " + LAUNCHER);
        String content = Files.readString(file, StandardCharsets.UTF_8);

        List<String> violations = new ArrayList<>();
        if (!content.contains("DETACHED_PROCESS")) {
            violations.add("启动器必须使用 DETACHED_PROCESS（不关联控制台，收不到控制台控制事件）");
        }
        if (!content.contains("CREATE_NEW_PROCESS_GROUP")) {
            violations.add("启动器必须使用 CREATE_NEW_PROCESS_GROUP（不接收 Ctrl+C）");
        }
        // STARTF_USESTDHANDLES 依赖可继承句柄，而可继承句柄正是启动管道写端泄漏进后台进程的途径，
        // 因此这里必须由 cmd 侧承担重定向，而不是把日志句柄传给子进程。
        if (content.contains("STARTF_USESTDHANDLES")) {
            violations.add("启动器不得使用 STARTF_USESTDHANDLES（日志重定向由 cmd 侧承担）");
        }
        if (codePart(content).contains("Start-Process")) {
            violations.add("启动器不得使用 Start-Process");
        }
        if (!violations.isEmpty()) {
            Assertions.fail("无控制台启动器形态不合规:\n" + String.join("\n", violations));
        }
    }

    @Test
    void shellLauncherMustDetachFromSession() throws IOException {
        Path file = findRepoRoot().resolve("start-yunxi.sh");
        Assertions.assertTrue(Files.isRegularFile(file), "缺少 Linux 启动脚本: start-yunxi.sh");
        String content = Files.readString(file, StandardCharsets.UTF_8);
        boolean detached = content.contains("setsid") || content.contains("nohup");
        Assertions.assertTrue(detached,
                "start-yunxi.sh 必须用 setsid/nohup 让后台进程脱离启动终端所在的会话");
    }

    /** 去掉行内注释与首尾空白，只保留可执行部分。 */
    private static String codePart(String line) {
        int hash = line.indexOf('#');
        String code = hash >= 0 ? line.substring(0, hash) : line;
        return code.trim();
    }

    private static Path findRepoRoot() {
        Path dir = Paths.get("").toAbsolutePath();
        while (dir != null) {
            if (Files.exists(dir.resolve("pom.xml")) && Files.isDirectory(dir.resolve("docs"))) {
                return dir;
            }
            dir = dir.getParent();
        }
        throw new IllegalStateException("未找到仓库根目录");
    }
}
