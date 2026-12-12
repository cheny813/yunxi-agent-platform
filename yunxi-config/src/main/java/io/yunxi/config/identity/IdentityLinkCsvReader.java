package io.yunxi.config.identity;

import io.yunxi.definition.IdentityLink;
import io.yunxi.definition.IdentityLinkStatus;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * 身份绑定 CSV 读取器（纯函数，无外部依赖）：把通讯录 / IdP 导出的 CSV 解析为
 * {@link IdentityLink} 列表。
 *
 * <p>格式约定：UTF-8，逗号分隔；列序固定为
 * {@code tenantId,channel,externalUserKey,canonicalUserId[,status]}（第 5 列可选，
 * 缺省 ACTIVE）。首条非空行若第一列为 {@code tenantId} 即视为表头跳过。字段可用双引号
 * 包裹（引号内逗号不分割、成对双引号转义为单引号）；每行一条记录，不支持跨行字段。
 * 空行跳过；列数、状态枚举或必填键非法时抛 {@link IllegalArgumentException} 且携带行号。</p>
 */
public final class IdentityLinkCsvReader {

    private IdentityLinkCsvReader() {
    }

    /** 读取并解析 CSV 文件；文件不存在抛 {@link IllegalStateException}。 */
    public static List<IdentityLink> read(Path csvPath) {
        try (BufferedReader reader = Files.newBufferedReader(csvPath, StandardCharsets.UTF_8)) {
            return parse(reader);
        } catch (NoSuchFileException e) {
            throw new IllegalStateException("身份绑定 CSV 文件不存在: " + csvPath, e);
        } catch (IOException e) {
            throw new IllegalStateException("身份绑定 CSV 文件读取失败: " + csvPath, e);
        }
    }

    /**
     * 解析 CSV 文本内容（如管理面上传的文件正文，须为 UTF-8 解码后的文本）；格式约定同文件读取。
     * 容忍首部 UTF-8 BOM：电子表格软件另存的 UTF-8 文件常带 BOM，不剥离会破坏表头探测。
     */
    public static List<IdentityLink> read(String content) {
        String normalized = content.startsWith("\uFEFF") ? content.substring(1) : content;
        try {
            return parse(new BufferedReader(new StringReader(normalized)));
        } catch (IOException e) {
            throw new IllegalStateException("身份绑定 CSV 内容读取失败", e);
        }
    }

    private static List<IdentityLink> parse(BufferedReader reader) throws IOException {
        List<IdentityLink> links = new ArrayList<>();
        String line;
        int lineNo = 0;
        boolean headerChecked = false;
        while ((line = reader.readLine()) != null) {
            lineNo++;
            if (line.isBlank()) {
                continue;
            }
            List<String> cells = splitLine(line, lineNo);
            if (!headerChecked) {
                headerChecked = true;
                if ("tenantId".equals(cells.get(0).trim())) {
                    continue;
                }
            }
            links.add(parseLine(lineNo, cells.toArray(new String[0])));
        }
        return List.copyOf(links);
    }

    /** 单行解析（供测试直入）：按列数与必填校验产出绑定，错误携带行号。 */
    public static IdentityLink parseLine(int lineNo, String[] cells) {
        try {
            if (cells.length != 4 && cells.length != 5) {
                throw new IllegalArgumentException("列数须为 4 或 5，实际 " + cells.length);
            }
            IdentityLinkStatus status = cells.length == 5 && !cells[4].isBlank()
                    ? IdentityLinkStatus.valueOf(cells[4].trim().toUpperCase(java.util.Locale.ROOT))
                    : IdentityLinkStatus.ACTIVE;
            return new IdentityLink(
                    cells[0].trim(), cells[1].trim(), cells[2].trim(), cells[3].trim(),
                    status, Instant.now().toString(), 1);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("身份绑定 CSV 第 " + lineNo + " 行非法: " + e.getMessage(), e);
        }
    }

    /**
     * 单行 CSV 分词：双引号包裹的字段内逗号不分割、成对双引号转义；行内引号未闭合即拒绝
     * （不支持跨行字段）。
     */
    private static List<String> splitLine(String line, int lineNo) {
        List<String> cells = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < line.length() && line.charAt(i + 1) == '"') {
                        current.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    current.append(c);
                }
            } else if (c == '"' && current.isEmpty()) {
                inQuotes = true;
                quoted = true;
            } else if (c == ',') {
                cells.add(current.toString());
                current.setLength(0);
                quoted = false;
            } else {
                current.append(c);
            }
        }
        if (inQuotes) {
            throw new IllegalArgumentException("第 " + lineNo + " 行引号字段未闭合（不支持跨行字段）");
        }
        String last = current.toString();
        if (last.isBlank() && !quoted && cells.isEmpty() && line.indexOf(',') < 0) {
            throw new IllegalArgumentException("空记录行");
        }
        cells.add(last);
        return cells;
    }
}
