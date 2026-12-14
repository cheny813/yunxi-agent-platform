package io.yunxi.app.admin;

import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ModelCreationContext;
import io.agentscope.core.model.ModelRegistry;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.ModelBinding;
import io.yunxi.definition.ModelCatalogEntry;
import io.yunxi.observability.AdminAuditEvent;
import io.yunxi.observability.AdminAuditSink;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 模型目录与租户绑定的管理端服务：保存期校验（坏配置不得入库）+ ConfigCenter 写入 + 管理审计。
 *
 * <p>保存期校验：自定义条目（apiKey 或 baseUrl 非空）v1 仅接受
 * OpenAI 兼容端点（provider=openai-compatible），且 apiKey 与 apiKeyEnv 二选一、
 * baseUrl 与 baseUrlEnv 二选一（端点来源二选一：显式端点或环境变量名）；
 * 逻辑名禁用
 * 框架保留字符（@ / #，组合身份语法保留）。加载期坏配置走快照层 WARN 沿用旧快照，两者分层。</p>
 *
 * <p>明文 key 只在写入时出现一次：库中按明文存储（库泄露面由部署层防控），管理端任何读取路径
 * 走掩码投影（{@link ModelCatalogEntry#maskedApiKey()}）；日志与审计 payload 一律不带明文。</p>
 */
@Service
public class ModelCatalogAdminService {

    /** 审计事件类型：目录变更（创建 / 更新 / 删除）。 */
    public static final String AUDIT_CATALOG_CHANGE = "model.catalog.change";
    /** 审计事件类型：租户绑定变更（创建 / 删除）。 */
    public static final String AUDIT_BINDING_CHANGE = "model.binding.change";

    /** v1 自定义条目唯一允许的 provider 值（OpenAI 兼容端点）。 */
    public static final String OPENAI_COMPATIBLE = "openai-compatible";

    /** 逻辑名字符集：禁用框架组合身份保留字符 @ / #（: 允许但映射上下文时由翻译层校验）。 */
    private static final Pattern LOGICAL_NAME_PATTERN = Pattern.compile("[A-Za-z0-9._-]+");

    /** 日志器，记录保存 / 删除 / 连通性测试动作（明文 key 不落日志）。 */
    private static final Logger log = LoggerFactory.getLogger(ModelCatalogAdminService.class);

    /** 共享配置中心：目录与绑定的唯一真相源。 */
    private final ConfigCenter configCenter;
    /** 管理审计出口。 */
    private final AdminAuditSink auditSink;
    /** 启动期固定的 Provider 白名单：拒绝 HTTP 传入的类名/未知 providerId。 */
    private final io.yunxi.app.config.ModelProviderWhitelist providerWhitelist;

    /** 注入共享配置中心、管理审计出口与 Provider 白名单构造服务。 */
    public ModelCatalogAdminService(ConfigCenter configCenter, AdminAuditSink auditSink,
            io.yunxi.app.config.ModelProviderWhitelist providerWhitelist) {
        this.configCenter = configCenter;
        this.auditSink = auditSink;
        this.providerWhitelist = providerWhitelist;
    }

    /** 管理端读取投影：不含明文 apiKey，掩码经 {@link ModelCatalogEntry#maskedApiKey()}。 */
    public record CatalogView(
            String logicalName, String provider, String modelName, String baseUrl,
            String baseUrlEnv, String apiKeyEnv, String type, String costTier, int contextWindow,
            String maskedApiKey) {

        static CatalogView of(ModelCatalogEntry entry) {
            return new CatalogView(entry.logicalName(), entry.provider(), entry.modelName(),
                    entry.baseUrl(), entry.baseUrlEnv(), entry.apiKeyEnv(), entry.type(),
                    entry.costTier(), entry.contextWindow(), entry.maskedApiKey());
        }
    }

    /** 连通性测试结果：真实最小调用成败与耗时；错误消息已做明文 key 脱敏。 */
    public record ProbeResult(boolean ok, long latencyMs, String error) {
    }

    /**
     * 保存（创建或覆盖）一条目录条目；校验不通过抛 IllegalArgumentException（controller 映射 400）。
     * OpenAI 兼容自定义条目（provider=openai-compatible 且带 baseUrl）保存期自动执行连通性测试
     * （真实最小调用），未通过不入库（坏配置不得入库）；本地 provider 与环境变量密钥条目没有
     * 可单独探测的 OpenAI 兼容端点，维持静态校验。
     */
    public ModelCatalogEntry save(ModelCatalogEntry entry, String operator) {
        validate(entry);
        if (OPENAI_COMPATIBLE.equals(entry.provider())
                && entry.baseUrl() != null && !entry.baseUrl().isBlank()) {
            ProbeResult probe = testConnectivity(
                    entry.modelName(), entry.baseUrl(), entry.apiKey(), entry.provider());
            if (!probe.ok()) {
                throw new IllegalArgumentException(
                        "连通性测试未通过，条目未入库（" + probe.error() + "）");
            }
        }
        configCenter.registerModelCatalogEntry(entry);
        audit(operator, AUDIT_CATALOG_CHANGE, entry.logicalName(), "",
                Map.of("logicalName", entry.logicalName(),
                        "provider", entry.provider(),
                        "modelName", entry.modelName(),
                        "custom", entry.apiKey() != null || entry.baseUrl() != null,
                        "maskedApiKey", entry.maskedApiKey()));
        log.info("[模型目录管理] 已保存条目: {} provider={}（明文不入日志/审计）",
                entry.logicalName(), entry.provider());
        return entry;
    }

    /** 删除目录条目；被租户绑定引用时抛 IllegalArgumentException（400 指出引用租户，拒绝而非级联）。 */
    public void delete(String logicalName, String operator) {
        List<String> referencing = configCenter.listModelBindings().stream()
                .filter(b -> b.modelLogicalName().equals(logicalName))
                .map(ModelBinding::tenantId)
                .toList();
        if (!referencing.isEmpty()) {
            throw new IllegalArgumentException(
                    "模型目录条目被租户绑定引用，删除被拒绝，请先摘除绑定: " + referencing);
        }
        configCenter.removeModelCatalogEntry(logicalName);
        audit(operator, AUDIT_CATALOG_CHANGE, logicalName, "",
                Map.of("logicalName", logicalName, "op", "delete"));
        log.info("[模型目录管理] 已删除条目: {}", logicalName);
    }

    /** 全部目录条目的掩码投影（管理端唯一读取形态）。 */
    public List<CatalogView> list() {
        return configCenter.listModelCatalogEntries().stream()
                .map(CatalogView::of)
                .toList();
    }

    /** 保存租户绑定；绑定的目录条目必须存在（保存期校验），写入即审计。 */
    public ModelBinding saveBinding(ModelBinding binding, String operator) {
        if (configCenter.getModelCatalogEntry(binding.modelLogicalName()).isEmpty()) {
            throw new IllegalArgumentException(
                    "绑定的模型目录条目不存在: " + binding.modelLogicalName());
        }
        configCenter.registerModelBinding(binding);
        audit(operator, AUDIT_BINDING_CHANGE, binding.tenantId(), binding.tenantId(),
                Map.of("tenantId", binding.tenantId(),
                        "modelLogicalName", binding.modelLogicalName()));
        return binding;
    }

    /** 摘除租户绑定（租户回到平台静态路由），写入即审计。 */
    public void deleteBinding(String tenantId, String operator) {
        configCenter.removeModelBinding(tenantId);
        audit(operator, AUDIT_BINDING_CHANGE, tenantId, tenantId,
                Map.of("tenantId", tenantId, "op", "delete"));
    }

    /** 全部租户绑定。 */
    public List<ModelBinding> listBindings() {
        return configCenter.listModelBindings();
    }

    /**
     * 连通性测试：对候选端点发起真实最小调用（框架 OpenAI 兼容模型，流式一步验证，maxTokens=1），
     * 成败以调用是否在超时内完成判定。候选配置未入库、未通过本调用不入库。
     * provider 为 null 视为 OpenAI 兼容端点；非 OpenAI 兼容 provider 一律拒绝（无可探测端点）。
     */
    public ProbeResult testConnectivity(String modelName, String baseUrl, String apiKey, String provider) {
        if (provider != null && !OPENAI_COMPATIBLE.equals(provider)) {
            throw new IllegalArgumentException(
                    "连通性测试仅支持 OpenAI 兼容端点（provider=openai-compatible），"
                            + "本地 provider 与环境变量密钥条目由 provider 默认端点决定，无法单独探测");
        }
        if (modelName == null || modelName.isBlank() || baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalArgumentException("连通性测试要求 modelName 与 baseUrl 均非空");
        }
        long start = System.currentTimeMillis();
        try {
            // 与生产翻译层同一条解析路径：openai 兼容 provider 由框架运行时 SPI 提供
            // （编译期不耦合具体 provider 扩展），apiKey/baseUrl 经创建上下文传入（优先于环境变量）。
            Model model = ModelRegistry.resolve("openai:" + modelName,
                    ModelCreationContext.builder()
                            .apiKey(apiKey)
                            .baseUrl(baseUrl)
                            .build());
            Msg msg = Msg.builder().role(MsgRole.USER).textContent("ping").build();
            GenerateOptions options = GenerateOptions.builder()
                    .temperature(0.0)
                    .maxTokens(1)
                    .build();
            model.stream(List.of(msg), null, options)
                    .blockFirst(Duration.ofSeconds(15));
            return new ProbeResult(true, System.currentTimeMillis() - start, "");
        } catch (RuntimeException e) {
            String message = sanitize(e.getClass().getSimpleName() + ": " + e.getMessage(), apiKey);
            log.info("[模型目录管理] 连通性测试失败: {}", message);
            return new ProbeResult(false, System.currentTimeMillis() - start, message);
        }
    }

    /** 保存期校验全量：违反任何一条即抛 IllegalArgumentException（映射 400）。 */
    private void validate(ModelCatalogEntry entry) {
        // Provider 白名单闸门：启动期 SPI 发现的 providerId + openai-compatible 标记才可用，
        // 任何 HTTP 传入的类名 / 反射串 / 未知 providerId 在此被拒（映射 400），不进入后续解析。
        providerWhitelist.requireAllowed(entry.provider());
        if (entry.logicalName() == null || !LOGICAL_NAME_PATTERN.matcher(entry.logicalName()).matches()) {
            throw new IllegalArgumentException("逻辑名仅允许字母/数字/点/下划线/连字符（禁用框架保留字符）: "
                    + entry.logicalName());
        }
        if (entry.apiKey() != null && entry.apiKeyEnv() != null) {
            throw new IllegalArgumentException("apiKey 与 apiKeyEnv 二选一，不得同时配置: "
                    + entry.logicalName());
        }
        if (entry.baseUrl() != null && entry.baseUrlEnv() != null) {
            throw new IllegalArgumentException("baseUrl 与 baseUrlEnv 二选一，不得同时配置: "
                    + entry.logicalName());
        }
        // baseUrlEnv 只声明端点来源（env-based 条目），不构成显式端点，故不计入自定义判定。
        boolean custom = entry.apiKey() != null || entry.baseUrl() != null;
        if (OPENAI_COMPATIBLE.equals(entry.provider()) && !custom) {
            // env-based 条目按 provider:model 直传框架，openai-compatible 不是框架已注册的
            // providerId，放行必然运行期解析失败，保存期即拒绝。
            throw new IllegalArgumentException(
                    "provider=openai-compatible 仅用于自定义端点条目（需显式 apiKey 或 baseUrl）；"
                            + "环境变量来源条目请使用框架 provider（如 openai）: " + entry.logicalName());
        }
        if (custom && !OPENAI_COMPATIBLE.equals(entry.provider())) {
            throw new IllegalArgumentException("自定义条目（apiKey/baseUrl 非空）v1 仅支持 OpenAI 兼容端点"
                    + "（provider=openai-compatible），收到: " + entry.provider());
        }
        if (!List.of("llm", "decision", "embedding").contains(entry.type())) {
            throw new IllegalArgumentException("用途类型必须为 llm / decision / embedding: " + entry.type());
        }
        if (entry.contextWindow() < 0) {
            throw new IllegalArgumentException("上下文窗口不得为负: " + entry.contextWindow());
        }
    }

    /** 错误消息脱敏：明文 key 出现处替换为 ****（防御性，正常异常不回显请求头）。 */
    private static String sanitize(String message, String apiKey) {
        String result = message == null ? "" : message;
        if (apiKey != null && !apiKey.isBlank()) {
            result = result.replace(apiKey, "****");
        }
        return result.length() > 200 ? result.substring(0, 200) : result;
    }

    /** 统一审计写入：operator 取安全上下文主体，兜底 unknown；payload 不含明文 key。 */
    private void audit(String operator, String action, String target, String tenantId,
            Map<String, Object> payload) {
        String resolved = operator == null || operator.isBlank() ? "unknown" : operator;
        Map<String, Object> full = new LinkedHashMap<>(payload);
        full.put("target", target);
        auditSink.emit(new AdminAuditEvent(Instant.now(), resolved, tenantId, action, target,
                "SUCCESS", full));
    }
}
