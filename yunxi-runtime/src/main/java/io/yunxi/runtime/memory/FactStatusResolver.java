package io.yunxi.runtime.memory;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 通用事实声明的状态裁决：三态（current / contested / superseded）、双时间轴盖章与来源优先级。
 *
 * <p>本类只做确定性裁决，不读写文件、不调用模型。模型负责抽取并标注声明，本类负责在同一复合键内
 * 判定谁生效、谁失效。事实真相仍由工作区记忆文件持有，外部索引只能作为派生视图。</p>
 */
public final class FactStatusResolver {

    /** 声明来源，优先级从低到高：外部导入 < 系统推断 < 用户直述 < 系统真值。 */
    public enum Source {
        EXTERNAL(1), INFERRED(2), USER(3), SYSTEM(4);

        private final int rank;

        Source(int rank) {
            this.rank = rank;
        }

        public int rank() {
            return rank;
        }
    }

    /** 声明状态。 */
    public enum Status {
        CURRENT, CONTESTED, SUPERSEDED
    }

    /**
     * 一条结构化事实声明。{@code key} 是「主体|关系或属性|对象|语境」复合键，
     * 只有键相同的声明才互为冲突候选。
     */
    public record Claim(String key, Source source, String validAt, String statedAt,
            String value, boolean correction, String rawLine) {

        /** 返回带纠错标记的副本。 */
        public Claim withCorrection(boolean corrected) {
            return new Claim(key, source, validAt, statedAt, value, corrected, rawLine);
        }
    }

    /** 裁决结果：状态与失效盖章；未失效时两个时间戳为 null。 */
    public record Resolved(Claim claim, Status status, String invalidAt, String expiredAt) {}

    private static final Pattern KEY = Pattern.compile("(?:^|\\s)key=(\\S+)");
    private static final Pattern SOURCE = Pattern.compile("(?:^|\\s)source=(\\S+)");
    private static final Pattern STATED = Pattern.compile("(?:^|\\s)stated=(\\S+)");
    private static final Pattern VALID = Pattern.compile("(?:^|\\s)valid=(\\S+)");
    private static final Pattern VALUE = Pattern.compile("(?:^|\\s)value=(\\S+)");

    private static final Comparator<Claim> LATEST = Comparator.comparing(
            Claim::validAt, Comparator.nullsFirst(Comparator.naturalOrder()));

    private FactStatusResolver() {}

    /** 解析一条形如 {@code - [claim] key=... source=... stated=... valid=... value=...} 的声明行。 */
    public static Claim parse(String line) {
        if (line == null || !line.contains("[claim]")) {
            return null;
        }
        String key = group(KEY, line);
        String sourceText = group(SOURCE, line);
        String value = group(VALUE, line);
        if (key == null || sourceText == null || value == null) {
            return null;
        }
        Source source;
        try {
            source = Source.valueOf(sourceText.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
        return new Claim(key, source, group(VALID, line), group(STATED, line), value,
                line.contains("[correction]"), line);
    }

    /**
     * 按复合键裁决一组声明，返回与入参顺序一致的结果。
     *
     * <p>规则：显式纠错优先；否则按来源优先级取最高；同优先级异值标 contested（待澄清，不自动选边）；
     * 同优先级同值取最新为 current。被覆盖的声明以胜出者的 validAt 作为 invalidAt，
     * 以系统日期作为 expiredAt，历史保留不删除。</p>
     */
    public static List<Resolved> resolve(List<Claim> claims, String systemDate) {
        Map<String, List<Claim>> groups = new LinkedHashMap<>();
        for (Claim claim : claims) {
            groups.computeIfAbsent(claim.key(), key -> new ArrayList<>()).add(claim);
        }
        Map<Claim, Resolved> results = new IdentityHashMap<>();
        for (List<Claim> group : groups.values()) {
            resolveGroup(group, systemDate, results);
        }
        return claims.stream().map(results::get).collect(Collectors.toList());
    }

    /** 对同一复合键的声明裁决状态：纠错优先，其次来源优先级，同优先级异值标待澄清。 */
    private static void resolveGroup(List<Claim> group, String systemDate,
            Map<Claim, Resolved> results) {
        if (group.size() == 1) {
            Claim only = group.get(0);
            results.put(only, new Resolved(only, Status.CURRENT, null, null));
            return;
        }
        Claim correction = group.stream().filter(Claim::correction).max(LATEST).orElse(null);
        if (correction != null) {
            supersedeOthers(group, correction, systemDate, results);
            return;
        }
        int highest = group.stream().mapToInt(claim -> claim.source().rank()).max().orElse(0);
        List<Claim> top = group.stream()
                .filter(claim -> claim.source().rank() == highest)
                .toList();
        Set<String> values = top.stream().map(Claim::value).collect(Collectors.toSet());
        if (values.size() > 1) {
            for (Claim claim : group) {
                results.put(claim, new Resolved(claim, Status.CONTESTED, null, null));
            }
            return;
        }
        supersedeOthers(group, top.stream().max(LATEST).orElse(top.get(0)), systemDate, results);
    }

    /** 将同键的其余声明标记为失效，以胜出者的事实有效时间和系统日期盖章。 */
    private static void supersedeOthers(List<Claim> group, Claim winner, String systemDate,
            Map<Claim, Resolved> results) {
        for (Claim claim : group) {
            if (claim == winner) {
                results.put(claim, new Resolved(claim, Status.CURRENT, null, null));
            } else {
                results.put(claim, new Resolved(claim, Status.SUPERSEDED,
                        winner.validAt(), systemDate));
            }
        }
    }

    /** 提取声明行中指定字段的值，缺失时返回 null。 */
    private static String group(Pattern pattern, String line) {
        Matcher matcher = pattern.matcher(line);
        return matcher.find() ? matcher.group(1) : null;
    }
}
