package io.yunxi.app.config;

import io.yunxi.config.ConfigCenter;
import io.yunxi.config.ConfigFragment;
import io.yunxi.definition.ModelCatalogEntry;
import io.yunxi.observability.AdminAuditEvent;
import io.yunxi.observability.AdminAuditSink;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 模型路由 defaults 管理面（管理员职责）：默认模型分类（llm / decision / embedding）的读取与热调整。
 *
 * <p>defaults 唯一真相源是 {@link ConfigCenter} 通用片段（id={@code model_routing}，缺失回落 yml
 * 装配默认），写入后经既有跨实例失效广播驱动全部实例热生效（本实例同步重载）。校验口径：分类必须
 * 属于 llm / decision / embedding，值必须存在于模型目录（ConfigCenter 条目）且 type 与分类一致；
 * 坏配置不落库。每次变更落管理审计。
 *
 * <p>{@code auto.fine-ranking} 段是启动期 bean 结构选择（精排器构造期持有判定客户端 / 模型实例），
 * 此处只读展示（{@code readOnly=true}），不接受写入。
 */
@RestController
@RequestMapping("/v1/admin/model-routing")
public class ModelRoutingAdminController {

    /** 管理审计事件类型：模型路由 defaults 变更。 */
    public static final String AUDIT_MODEL_ROUTING_CHANGE = "model.routing.change";

    /** defaults 允许的分类集合（与目录条目 type 同一口径）。 */
    private static final Set<String> CATEGORIES = Set.of("llm", "decision", "embedding");

    /** defaults 快照：生效值读取与本实例重载的唯一出入口。 */
    private final ModelRoutingSnapshot snapshot;
    /** 共享配置中心：defaults 片段的唯一写入方与目录校验来源。 */
    private final ConfigCenter configCenter;
    /** 精排开关（只读展示）。 */
    private final boolean fineRankingEnabled;
    /** 精排通道（只读展示）。 */
    private final String fineRankingImpl;
    /** 精排模型 id（只读展示）。 */
    private final String fineRankingModelId;
    /** 管理审计出口提供者：可选，缺失时变更不留管理审计（不阻断主链路）。 */
    private final ObjectProvider<AdminAuditSink> auditSinkProvider;

    /** 注入快照、配置中心、精排展示配置与审计出口提供者。 */
    public ModelRoutingAdminController(
            ModelRoutingSnapshot snapshot,
            ConfigCenter configCenter,
            @Value("${yunxi.models.auto.fine-ranking.enabled:false}") boolean fineRankingEnabled,
            @Value("${yunxi.models.auto.fine-ranking.impl:systemone}") String fineRankingImpl,
            @Value("${yunxi.models.auto.fine-ranking.model-id:}") String fineRankingModelId,
            ObjectProvider<AdminAuditSink> auditSinkProvider) {
        this.snapshot = Objects.requireNonNull(snapshot, "snapshot");
        this.configCenter = Objects.requireNonNull(configCenter, "configCenter");
        this.fineRankingEnabled = fineRankingEnabled;
        this.fineRankingImpl = Objects.requireNonNull(fineRankingImpl, "fineRankingImpl");
        this.fineRankingModelId = fineRankingModelId;
        this.auditSinkProvider = auditSinkProvider;
    }

    /** defaults 调整请求体：分类 → 逻辑名（只写给出的分类，未给出的沿用现状）。 */
    public record ModelRoutingRequest(Map<String, String> defaults) {
    }

    /** 当前 defaults 现状：生效值 / 片段配置值 / 来源 / auto 段（只读）/ 目录清单。 */
    @GetMapping
    public Map<String, Object> get() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("defaults", snapshot.defaults());
        Optional<Map<String, String>> configured = snapshot.configured();
        if (configured.isPresent()) {
            result.put("configured", configured.orElseThrow());
            result.put("source", "fragment");
        } else {
            result.put("source", "fallback");
        }
        Map<String, Object> auto = new LinkedHashMap<>();
        auto.put("enabled", fineRankingEnabled);
        auto.put("impl", fineRankingImpl);
        auto.put("modelId", fineRankingModelId);
        auto.put("readOnly", true);
        result.put("auto", auto);
        result.put("catalog", catalogProjection());
        return result;
    }

    /** 目录清单投影（逻辑名 + type），供前端 defaults 下拉选择与 type 校验展示。 */
    private java.util.List<Map<String, Object>> catalogProjection() {
        return configCenter.listModelCatalogEntries().stream()
                .map(entry -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("logicalName", entry.logicalName());
                    item.put("type", entry.type());
                    return item;
                })
                .toList();
    }

    /** 热调整 defaults：校验 → 落片段（广播生效）→ 本实例重载 → 审计；非法参数 400 不落库。 */
    @PutMapping
    public ResponseEntity<Object> put(@RequestBody ModelRoutingRequest request) {
        Map<String, String> given = request == null ? null : request.defaults();
        if (given == null || given.isEmpty()) {
            return badRequest("defaults 至少给出一个分类（llm / decision / embedding）");
        }
        for (Map.Entry<String, String> entry : given.entrySet()) {
            String invalid = validate(entry.getKey(), entry.getValue());
            if (invalid != null) {
                return badRequest(invalid);
            }
        }
        configCenter.registerFragment(new ConfigFragment(
                ModelRoutingSnapshot.FRAGMENT_ID,
                ModelRoutingSnapshot.FRAGMENT_KIND,
                Map.of("defaults", Map.copyOf(given))));
        snapshot.reload();
        emitAudit(given);
        return ResponseEntity.ok(Map.of("defaults", snapshot.defaults()));
    }

    /** 单条 defaults 校验：分类合法、目录存在、type 与分类一致；合法返回 null。 */
    private String validate(String category, String logicalName) {
        if (!CATEGORIES.contains(category)) {
            return "未知分类[" + category + "]，允许值：llm / decision / embedding";
        }
        if (logicalName == null || logicalName.isBlank()) {
            return "分类[" + category + "] 的逻辑名不能为空";
        }
        Optional<ModelCatalogEntry> entry = configCenter.listModelCatalogEntries().stream()
                .filter(e -> e.logicalName().equals(logicalName))
                .findFirst();
        if (entry.isEmpty()) {
            return "逻辑名[" + logicalName + "] 不在模型目录中，请先在模型目录页维护该条目";
        }
        if (!category.equals(entry.orElseThrow().type())) {
            return "分类[" + category + "] 要求 type=" + category + "，但目录条目[" + logicalName
                    + "] 的 type=" + entry.orElseThrow().type();
        }
        return null;
    }

    /** 400 响应体（与 resilience / jev 管理端点同构）。 */
    private ResponseEntity<Object> badRequest(String message) {
        return ResponseEntity.badRequest().body(Map.of(
                "error", "invalid_request",
                "message", message));
    }

    /** 变更审计：新 defaults 进 payload，供 /v1/admin/audit 追溯。 */
    private void emitAudit(Map<String, String> given) {
        AdminAuditSink sink = auditSinkProvider.getIfAvailable();
        if (sink != null) {
            sink.emit(new AdminAuditEvent(Instant.now(), "admin", "", AUDIT_MODEL_ROUTING_CHANGE,
                    ModelRoutingSnapshot.FRAGMENT_ID, "SUCCESS", Map.copyOf(given)));
        }
    }
}
