package io.yunxi.runtime;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import io.yunxi.definition.AgentSpec;
import io.yunxi.definition.CapabilityFragment;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 产品平面能力编译器：模板 AgentSpec + 已审核片段版本 + 技能白名单裁剪 → 编译产物。
 *
 * <p>编译是纯函数：相同输入（片段顺序无关）产生完全相同的 AgentSpec、能力 diff 与规格哈希。
 * 片段只能替换一种能力段，技能只能从模板白名单内收缩；跨租户、凭据、脚本与同类型多片段一律拒绝。
 * 发布门禁与安全校验不在本类执行，由调用方在 derive/publish/rollback 重跑。</p>
 */
public final class CapabilityFragmentCompiler {

    /** 输出编码使用稳定排序，确保 Maps 的迭代顺序不影响哈希与 diff。 */
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .configure(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY, true)
            .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);

    /** 凭据形态： provider token、私钥块与常见云密钥前缀。 */
    private static final Pattern SECRET_VALUE = Pattern.compile(
            "(?i)(sk-[A-Za-z0-9]{16,}|ghp_[A-Za-z0-9]{20,}|xox[baprs]-[A-Za-z0-9-]{10,}"
                    + "|AKIA[0-9A-Z]{16}|-----BEGIN [A-Z ]*PRIVATE KEY-----)");

    /** 长 Base64 串以数据形式夹带凭据；常规配置文本远短于该阈值。 */
    private static final Pattern BASE64_BLOB = Pattern.compile("[A-Za-z0-9+/]{120,}={0,2}");

    /** 可执行脚本形态：shell 管道执行、内联解释器和动态执行调用。 */
    private static final Pattern SCRIPT_VALUE = Pattern.compile(
            "(?i)(\\bcurl\\b[^\\n]*\\|\\s*\\b(bash|sh)\\b|\\bbash\\s+-c\\b"
                    + "|\\bpowershell\\b[^\\n]*-enc\\b|\\beval\\s*\\("
                    + "|Runtime\\.getRuntime\\(\\)\\.exec|os\\.system\\s*\\(|\\$\\()");

    /** 无歧义凭据字段：secret / password / credential / api_key / access_key 等，允许任意命名风格。 */
    private static final Pattern SECRET_FIELD = Pattern.compile(
            "(?i)(secret|password|credential|authorization|private[-_]?key|access[-_]?key|api[-_]?key)");

    /** token 与推理参数天然冲突，只拦截明确的认证类组合，不拦截 max_tokens / token_limit。 */
    private static final Pattern AUTH_TOKEN_FIELD = Pattern.compile(
            "(?i)(^|[-_]|[a-z0-9])(auth[-_]?token|access[-_]?token|refresh[-_]?token"
                    + "|bearer[-_]?token|id[-_]?token)([-_]|$|[A-Z]|$)");

    /** 编译产物：AgentSpec 本体、可解释能力差异与确定性哈希。 */
    public record CompiledAgentSpec(
            /** 合并后的定义本体，身份段始终来自调用方传入的模板派生结果。 */
            AgentSpec spec,
            /** 相对模板的能力变化，按能力类型稳定排序。 */
            List<String> capabilityDiff,
            /** 编译产物的 SHA-256 十六进制摘要，用于发布前后比对。 */
            String capabilityHash) {

        /** 返回不可变 diff 快照。 */
        public CompiledAgentSpec {
            capabilityDiff = List.copyOf(capabilityDiff);
        }
    }

    /** 编译入口：校验片段并确定性合并。 */
    public CompiledAgentSpec compile(String tenantId, AgentSpec base,
            List<CapabilityFragment> fragments, List<String> skillWhitelist) {
        Objects.requireNonNull(base, "base");
        Objects.requireNonNull(base.identity(), "base.identity");
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("tenantId 不得为空");
        }

        List<CapabilityFragment> ordered = fragments == null ? List.of() : fragments.stream()
                .sorted(Comparator.comparing(CapabilityFragment::kind)
                        .thenComparing(CapabilityFragment::fragmentId)
                        .thenComparingInt(CapabilityFragment::version))
                .toList();

        Set<CapabilityFragment.Kind> usedKinds = new java.util.HashSet<>();
        AgentSpec compiled = base;
        for (CapabilityFragment fragment : ordered) {
            if (!tenantId.equals(fragment.tenantId())) {
                throw new IllegalArgumentException("能力片段跨租户引用被拒绝: "
                        + fragment.itemId() + " 期望租户 " + tenantId);
            }
            validateSingleCapability(fragment);
            rejectUnsafeContent(fragment);
            if (!usedKinds.add(fragment.kind())) {
                throw new IllegalArgumentException("同一能力类型只允许一个片段: " + fragment.kind());
            }
            compiled = apply(compiled, fragment);
        }

        if (skillWhitelist != null && !skillWhitelist.isEmpty()) {
            compiled = narrowSkills(compiled, skillWhitelist);
        }
        return new CompiledAgentSpec(compiled, diff(base, compiled), hash(compiled));
    }

    /** 片段只能声明与 kind 对应的一个能力段，且该段不得为空。 */
    private static void validateSingleCapability(CapabilityFragment fragment) {
        Map<CapabilityFragment.Kind, Object> populated = new LinkedHashMap<>();
        if (fragment.skill() != null) {
            populated.put(CapabilityFragment.Kind.SKILLS, fragment.skill());
        }
        if (fragment.mcp() != null) {
            populated.put(CapabilityFragment.Kind.MCP, fragment.mcp());
        }
        if (fragment.state() != null) {
            populated.put(CapabilityFragment.Kind.STATE, fragment.state());
        }
        if (fragment.permission() != null) {
            populated.put(CapabilityFragment.Kind.PERMISSION, fragment.permission());
        }
        if (fragment.toolkit() != null) {
            populated.put(CapabilityFragment.Kind.TOOLKIT, fragment.toolkit());
        }
        if (fragment.subagents() != null) {
            populated.put(CapabilityFragment.Kind.SUBAGENTS, fragment.subagents());
        }
        if (fragment.sandbox() != null) {
            populated.put(CapabilityFragment.Kind.SANDBOX, fragment.sandbox());
        }
        if (fragment.schedule() != null) {
            populated.put(CapabilityFragment.Kind.SCHEDULE, fragment.schedule());
        }
        if (fragment.plan() != null) {
            populated.put(CapabilityFragment.Kind.PLAN, fragment.plan());
        }
        if (fragment.intent() != null) {
            populated.put(CapabilityFragment.Kind.INTENT, fragment.intent());
        }
        if (fragment.a2ui() != null) {
            populated.put(CapabilityFragment.Kind.A2UI, fragment.a2ui());
        }
        if (fragment.generate() != null) {
            populated.put(CapabilityFragment.Kind.GENERATE, fragment.generate());
        }
        if (populated.size() != 1 || !populated.containsKey(fragment.kind())) {
            throw new IllegalArgumentException("能力片段必须且只能声明 kind 对应的一个能力段: "
                    + fragment.itemId() + " kind=" + fragment.kind());
        }
    }

    /** 扫描字段名与文本值，拒绝凭据形态与可执行脚本。 */
    private static void rejectUnsafeContent(CapabilityFragment fragment) {
        JsonNode root = MAPPER.valueToTree(fragment);
        if (containsUnsafe(root, false)) {
            throw new IllegalArgumentException("能力片段含凭据或密钥，拒绝: " + fragment.itemId());
        }
        if (containsUnsafe(root, true)) {
            throw new IllegalArgumentException("能力片段含可执行脚本，拒绝: " + fragment.itemId());
        }
    }

    /** 递归扫描 JSON 树；script=true 扫脚本，false 扫凭据。 */
    private static boolean containsUnsafe(JsonNode node, boolean script) {
        if (node == null) {
            return false;
        }
        if (node.isObject()) {
            var fields = node.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> entry = fields.next();
                if (!script && (SECRET_FIELD.matcher(entry.getKey()).find()
                        || AUTH_TOKEN_FIELD.matcher(entry.getKey()).find())) {
                    return true;
                }
                if (containsUnsafe(entry.getValue(), script)) {
                    return true;
                }
            }
            return false;
        }
        if (node.isArray()) {
            for (JsonNode child : node) {
                if (containsUnsafe(child, script)) {
                    return true;
                }
            }
            return false;
        }
        if (!node.isTextual()) {
            return false;
        }
        String value = node.asText();
        if (!script) {
            return SECRET_VALUE.matcher(value).find() || BASE64_BLOB.matcher(value).find();
        }
        return SCRIPT_VALUE.matcher(value).find();
    }

    /** 按类型应用片段；技能片段只能从当前白名单内收缩。 */
    private static AgentSpec apply(AgentSpec spec, CapabilityFragment fragment) {
        Object segment = segmentOf(fragment);
        switch (fragment.kind()) {
            case SKILLS -> {
                AgentSpec.SkillConfig skill = (AgentSpec.SkillConfig) segment;
                if (skill.skillMode() != AgentSpec.SkillMode.WHITELIST || skill.skills() == null) {
                    throw new IllegalArgumentException("技能片段只能声明 WHITELIST 模式: " + fragment.itemId());
                }
                List<String> allowed = currentWhitelist(spec);
                for (String name : skill.skills()) {
                    if (!allowed.contains(name)) {
                        throw new IllegalArgumentException("技能片段越权引用模板外技能: " + name);
                    }
                }
                return replace(spec, skill, null, null, null, null, null, null,
                        null, null, null, null, null);
            }
            case MCP -> {
                return replace(spec, null, (AgentSpec.McpConfig) segment, null, null, null, null, null,
                        null, null, null, null, null);
            }
            case STATE -> {
                return replace(spec, null, null, (AgentSpec.StateConfig) segment, null, null, null, null,
                        null, null, null, null, null);
            }
            case PERMISSION -> {
                return replace(spec, null, null, null, (AgentSpec.PermissionConfig) segment, null, null, null,
                        null, null, null, null, null);
            }
            case TOOLKIT -> {
                return replace(spec, null, null, null, null, (AgentSpec.ToolkitConfig) segment, null, null,
                        null, null, null, null, null);
            }
            case SUBAGENTS -> {
                return replace(spec, null, null, null, null, null, (AgentSpec.SubagentsConfig) segment, null,
                        null, null, null, null, null);
            }
            case SANDBOX -> {
                return replace(spec, null, null, null, null, null, null, (AgentSpec.SandboxConfig) segment,
                        null, null, null, null, null);
            }
            case SCHEDULE -> {
                return replace(spec, null, null, null, null, null, null, null,
                        (AgentSpec.ScheduleConfig) segment, null, null, null, null);
            }
            case PLAN -> {
                return replace(spec, null, null, null, null, null, null, null,
                        null, (AgentSpec.PlanConfig) segment, null, null, null);
            }
            case INTENT -> {
                return replace(spec, null, null, null, null, null, null, null,
                        null, null, (AgentSpec.IntentConfig) segment, null, null);
            }
            case A2UI -> {
                return replace(spec, null, null, null, null, null, null, null,
                        null, null, null, (AgentSpec.A2uiConfig) segment, null);
            }
            case GENERATE -> {
                return replace(spec, null, null, null, null, null, null, null,
                        null, null, null, null, (AgentSpec.GenerateConfig) segment);
            }
            default -> throw new IllegalStateException("未覆盖的能力类型: " + fragment.kind());
        }
    }

    /** 当前技能白名单；非白名单模板不允许片段或请求裁剪。 */
    private static List<String> currentWhitelist(AgentSpec spec) {
        AgentSpec.SkillConfig skill = spec.skill();
        if (skill == null || skill.skillMode() != AgentSpec.SkillMode.WHITELIST || skill.skills() == null) {
            throw new IllegalArgumentException("技能裁剪只允许在 WHITELIST 模板上进行");
        }
        return skill.skills();
    }

    /** 技能白名单裁剪：只允许从当前白名单内收缩，不引入新技能。 */
    private static AgentSpec narrowSkills(AgentSpec spec, List<String> requested) {
        List<String> allowed = currentWhitelist(spec);
        for (String name : requested) {
            if (!allowed.contains(name)) {
                throw new IllegalArgumentException("技能裁剪越出模板白名单，被拒绝的技能: " + name);
            }
        }
        AgentSpec.SkillConfig narrowed = new AgentSpec.SkillConfig(List.copyOf(requested),
                AgentSpec.SkillMode.WHITELIST);
        return replace(spec, narrowed, null, null, null, null, null, null,
                null, null, null, null, null);
    }

    /** 返回片段中唯一非空的能力段。 */
    private static Object segmentOf(CapabilityFragment fragment) {
        Map<CapabilityFragment.Kind, Object> populated = new LinkedHashMap<>();
        if (fragment.skill() != null) {
            populated.put(CapabilityFragment.Kind.SKILLS, fragment.skill());
        }
        if (fragment.mcp() != null) {
            populated.put(CapabilityFragment.Kind.MCP, fragment.mcp());
        }
        if (fragment.state() != null) {
            populated.put(CapabilityFragment.Kind.STATE, fragment.state());
        }
        if (fragment.permission() != null) {
            populated.put(CapabilityFragment.Kind.PERMISSION, fragment.permission());
        }
        if (fragment.toolkit() != null) {
            populated.put(CapabilityFragment.Kind.TOOLKIT, fragment.toolkit());
        }
        if (fragment.subagents() != null) {
            populated.put(CapabilityFragment.Kind.SUBAGENTS, fragment.subagents());
        }
        if (fragment.sandbox() != null) {
            populated.put(CapabilityFragment.Kind.SANDBOX, fragment.sandbox());
        }
        if (fragment.schedule() != null) {
            populated.put(CapabilityFragment.Kind.SCHEDULE, fragment.schedule());
        }
        if (fragment.plan() != null) {
            populated.put(CapabilityFragment.Kind.PLAN, fragment.plan());
        }
        if (fragment.intent() != null) {
            populated.put(CapabilityFragment.Kind.INTENT, fragment.intent());
        }
        if (fragment.a2ui() != null) {
            populated.put(CapabilityFragment.Kind.A2UI, fragment.a2ui());
        }
        if (fragment.generate() != null) {
            populated.put(CapabilityFragment.Kind.GENERATE, fragment.generate());
        }
        return populated.get(fragment.kind());
    }

    /** 从 AgentSpec 读取指定能力段，用于 diff。 */
    private static Object segmentOf(AgentSpec spec, CapabilityFragment.Kind kind) {
        return switch (kind) {
            case SKILLS -> spec.skill();
            case MCP -> spec.mcp();
            case STATE -> spec.state();
            case PERMISSION -> spec.permission();
            case TOOLKIT -> spec.toolkit();
            case SUBAGENTS -> spec.subagents();
            case SANDBOX -> spec.sandbox();
            case SCHEDULE -> spec.schedule();
            case PLAN -> spec.plan();
            case INTENT -> spec.intent();
            case A2UI -> spec.a2ui();
            case GENERATE -> spec.generate();
        };
    }

    /** 生成相对模板的能力变化明细，按能力类型顺序稳定输出。 */
    private static List<String> diff(AgentSpec before, AgentSpec after) {
        List<String> lines = new ArrayList<>();
        for (CapabilityFragment.Kind kind : CapabilityFragment.Kind.values()) {
            Object oldSegment = segmentOf(before, kind);
            Object newSegment = segmentOf(after, kind);
            if (!Objects.equals(oldSegment, newSegment)) {
                lines.add(kind.name() + ": " + encode(oldSegment) + " -> " + encode(newSegment));
            }
        }
        return lines;
    }

    /** 确定性规格摘要：JSON 序列化结果取 SHA-256，十六进制输出。 */
    private static String hash(AgentSpec spec) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(MAPPER.writeValueAsBytes(spec));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException | com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException("计算能力编译产物哈希失败", e);
        }
    }

    /** 稳定编码配置段，供 diff 输出。 */
    private static String encode(Object segment) {
        if (segment == null) {
            return "null";
        }
        try {
            return MAPPER.writeValueAsString(segment);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            return String.valueOf(segment);
        }
    }

    /** 复制 AgentSpec 并覆盖指定能力段；null 表示沿用原值。 */
    private static AgentSpec replace(AgentSpec spec,
            AgentSpec.SkillConfig skill,
            AgentSpec.McpConfig mcp,
            AgentSpec.StateConfig state,
            AgentSpec.PermissionConfig permission,
            AgentSpec.ToolkitConfig toolkit,
            AgentSpec.SubagentsConfig subagents,
            AgentSpec.SandboxConfig sandbox,
            AgentSpec.ScheduleConfig schedule,
            AgentSpec.PlanConfig plan,
            AgentSpec.IntentConfig intent,
            AgentSpec.A2uiConfig a2ui,
            AgentSpec.GenerateConfig generate) {
        return new AgentSpec(
                spec.identity(),
                skill == null ? spec.skill() : skill,
                mcp == null ? spec.mcp() : mcp,
                state == null ? spec.state() : state,
                permission == null ? spec.permission() : permission,
                toolkit == null ? spec.toolkit() : toolkit,
                subagents == null ? spec.subagents() : subagents,
                sandbox == null ? spec.sandbox() : sandbox,
                schedule == null ? spec.schedule() : schedule,
                plan == null ? spec.plan() : plan,
                intent == null ? spec.intent() : intent,
                a2ui == null ? spec.a2ui() : a2ui,
                generate == null ? spec.generate() : generate);
    }
}
