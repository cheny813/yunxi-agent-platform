package io.yunxi.app.mcp;

import io.yunxi.runtime.memory.FactStatusResolver;
import io.yunxi.runtime.memory.FactStatusResolver.Claim;
import io.yunxi.runtime.memory.FactStatusResolver.Resolved;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * MCP 能力真值刷新时对既有长期记忆执行确定性失效。
 *
 * <p>框架记忆合并器只有在出现新每日流水时才运行；若新的记忆提取提示词正确阻止了瞬时工具状态落盘，
 * 既有 MEMORY.md 中的过期「工具不可用 / 被拒」结论便没有机会被覆盖。本类在能力真值刷新时
 * 将这些与终态工具清单冲突的条目标记 [superseded] 并移出活跃正文，同时向当日流水追加一条
 * 能力真值观察，触发框架下一次合并。不删除、不清空任何记忆文件或历史流水。</p>
 */
@Component
public class MemoryCapabilityInvalidation {

    /** 已失效条目区标题。 */
    public static final String SUPERSEDED_HEADER = "## 已失效（能力真值刷新）";

    private static final Logger log = LoggerFactory.getLogger(MemoryCapabilityInvalidation.class);

    private static final List<String> CONFLICT_MARKERS = List.of(
            "permission denied by rules",
            "blocked by caller policy",
            "permission denied by user",
            "is not permitted for this caller",
            "skill not found",
            "resource not found",
            "工具不可用",
            "工具缺失",
            "未找到人群标准",
            "was not available");

    /** 明确否定历史状态当前效力的护栏不视为过期结论，避免误伤长期约束。 */
    private static final List<String> NEGATION_MARKERS = List.of(
            "不得据此",
            "不作为当前",
            "已过时",
            "已解决",
            "已失效",
            "not a current",
            "must not be used",
            "historical attempt only",
            "superseded by",
            "只以本次请求实际可见");

    private final Path workspaceRoot;

    /** 按框架工作区解析顺序构造平台组件。 */
    public MemoryCapabilityInvalidation() {
        this(resolveWorkspaceRoot());
    }

    /** 指定工作区根目录构造，供测试隔离使用。 */
    public MemoryCapabilityInvalidation(Path workspaceRoot) {
        this.workspaceRoot = workspaceRoot;
    }

    /** 与框架一致的默认工作区解析顺序：系统属性 → 环境变量 → 当前目录下 .agentscope/workspace。 */
    static Path resolveWorkspaceRoot() {
        String property = System.getProperty("agentscope.workspace");
        if (property != null && !property.isBlank()) {
            return Path.of(property.strip());
        }
        String env = System.getenv("AGENTSCOPE_WORKSPACE");
        if (env != null && !env.isBlank()) {
            return Path.of(env.strip());
        }
        return Path.of(System.getProperty("user.dir"), ".agentscope", "workspace");
    }

    /**
     * 纯函数：把与当前终态工具清单冲突的旧结论标记 [superseded] 并移出活跃正文。
     *
     * @return 新的完整 MEMORY.md 内容；无冲突条目时返回 null（调用方不写文件）
     */
    public static String supersede(String memoryMd, Set<String> equippedToolNames,
            String agentId, String date) {
        if (memoryMd == null || memoryMd.isBlank()
                || equippedToolNames == null || equippedToolNames.isEmpty()) {
            return null;
        }
        String[] lines = memoryMd.split("\n", -1);
        List<String> active = new ArrayList<>();
        List<String> obsolete = new ArrayList<>();
        List<Claim> claims = new ArrayList<>();
        for (String line : lines) {
            Claim claim = FactStatusResolver.parse(line);
            if (claim != null) {
                claims.add(claim);
            } else if (hasConflict(line, equippedToolNames)) {
                String text = line.stripLeading().replaceFirst("^-\\s*", "");
                obsolete.add("- [superseded] " + text);
            } else {
                active.add(line);
            }
        }
        for (Resolved resolved : FactStatusResolver.resolve(claims, date)) {
            String raw = resolved.claim().rawLine();
            if (resolved.status() == io.yunxi.runtime.memory.FactStatusResolver.Status.SUPERSEDED) {
                obsolete.add("- [superseded] " + raw.stripLeading().replaceFirst("^-\\s*", ""));
            } else if (resolved.status()
                    == io.yunxi.runtime.memory.FactStatusResolver.Status.CONTESTED) {
                active.add(raw + " [contested：事实冲突待澄清]");
            } else {
                active.add(raw);
            }
        }
        if (obsolete.isEmpty()) {
            return null;
        }
        while (!active.isEmpty() && active.get(active.size() - 1).isBlank()) {
            active.remove(active.size() - 1);
        }
        StringBuilder result = new StringBuilder();
        for (String line : active) {
            result.append(line).append('\n');
        }
        result.append('\n').append(SUPERSEDED_HEADER).append('\n');
        result.append("- 能力真值刷新：").append(date).append(" ").append(agentId)
                .append(" 终态工具清单：").append(toolList(equippedToolNames)).append('\n');
        for (String line : obsolete) {
            result.append(line).append('\n');
        }
        return result.toString();
    }

    /** 判断单行是否是与当前终态工具清单冲突的瞬时工具状态结论。 */
    static boolean hasConflict(String line, Set<String> equippedToolNames) {
        if (line == null || line.isBlank() || line.contains("[superseded]")
                || equippedToolNames == null || equippedToolNames.isEmpty()) {
            return false;
        }
        String lower = line.toLowerCase(Locale.ROOT);
        boolean mentionsEquippedTool = equippedToolNames.stream()
                .filter(name -> name != null && !name.isBlank())
                .anyMatch(name -> lower.contains(name.toLowerCase(Locale.ROOT)));
        if (!mentionsEquippedTool) {
            return false;
        }
        if (NEGATION_MARKERS.stream().anyMatch(lower::contains)) {
            return false;
        }
        return CONFLICT_MARKERS.stream().anyMatch(lower::contains);
    }

    /**
     * 扫描工作区中的长期记忆文件并失效冲突条目，返回被更新的 MEMORY.md 数量。
     *
     * <p>当日流水追加一条带日期的能力真值观察，让框架记忆合并器按新提示词接管后续重写。</p>
     */
    public int invalidate(String agentId, Set<String> equippedToolNames) {
        if (workspaceRoot == null || !Files.isDirectory(workspaceRoot)
                || equippedToolNames == null || equippedToolNames.isEmpty()) {
            return 0;
        }
        String date = LocalDate.now().toString();
        int updated = 0;
        try (Stream<Path> paths = Files.walk(workspaceRoot, 3)) {
            List<Path> memoryFiles = paths
                    .filter(Files::isRegularFile)
                    .filter(path -> "MEMORY.md".equals(path.getFileName().toString()))
                    .filter(path -> !path.toString().replace('\\', '/').contains("/skills/"))
                    .toList();
            for (Path memoryFile : memoryFiles) {
                String current;
                try {
                    current = Files.readString(memoryFile, StandardCharsets.UTF_8);
                } catch (IOException e) {
                    log.warn("读取长期记忆失败，跳过：{}", memoryFile, e);
                    continue;
                }
                String superseded = supersede(current, equippedToolNames, agentId, date);
                if (superseded == null) {
                    continue;
                }
                writeUtf8(memoryFile, superseded);
                appendDailyTruth(memoryFile.getParent(), agentId, equippedToolNames, date);
                updated++;
                log.info("能力真值刷新已失效过期记忆：agent={} file={}", agentId, memoryFile);
            }
        } catch (IOException e) {
            log.warn("扫描工作区长期记忆失败：root={}", workspaceRoot, e);
        }
        return updated;
    }

    /** 向当日流水追加一次能力真值观察，避免重复追加。 */
    private void appendDailyTruth(Path userDir, String agentId, Set<String> equippedToolNames, String date) {
        Path memoryDir = userDir.resolve("memory");
        try {
            Files.createDirectories(memoryDir);
        } catch (IOException e) {
            log.warn("创建记忆流水目录失败：{}", memoryDir, e);
            return;
        }
        Path daily = memoryDir.resolve(date + ".md");
        String marker = agentId + " 能力真值已刷新";
        try {
            String existing = Files.exists(daily) ? Files.readString(daily, StandardCharsets.UTF_8) : "";
            if (existing.contains(marker)) {
                return;
            }
            String entry = existing
                    + (existing.isEmpty() || existing.endsWith("\n") ? "" : "\n")
                    + "- [current] " + date + ": " + marker + "，当前终态工具清单："
                    + toolList(equippedToolNames)
                    + "；冲突的旧「工具不可用 / 被拒」结论已标记 [superseded] 并移出活跃正文，原始流水保留。\n";
            writeUtf8(daily, entry);
        } catch (IOException e) {
            log.warn("追加能力真值流水失败：{}", daily, e);
        }
    }

    /** 稳定排序的终态工具清单，便于日志与记忆内容比对。 */
    private static String toolList(Set<String> equippedToolNames) {
        return new TreeSet<>(equippedToolNames).stream()
                .filter(name -> name != null && !name.isBlank())
                .map(name -> "`" + name + "`")
                .collect(Collectors.joining(", "));
    }

    /** 以 UTF-8 写入文件：先写同目录临时文件，再原子替换，避免读到半截内容。 */
    private static void writeUtf8(Path target, String content) throws IOException {
        Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
        Files.writeString(tmp, content, StandardCharsets.UTF_8);
        try {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
