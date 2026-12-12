package io.yunxi.app.config;

import io.agentscope.core.model.ModelCreationContext;
import io.agentscope.core.model.ModelRegistry;
import io.yunxi.definition.ModelCatalogEntry;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 模型目录 → 框架 ModelRegistry 翻译层：把快照中的自定义条目（apiKey / baseUrl 非空）翻译注册为
 * 框架创建上下文，模型实例解析唯一真相源仍是框架 {@link ModelRegistry}——本层不自建 Provider、
 * 不自建 Model 缓存、不自管 Model 生命周期。
 *
 * <p>映射规则（{@link #frameworkModelId}）：</p>
 * <ul>
 *   <li>自定义条目：组合身份 {@code yunxi-model:<逻辑名>@openai:<模型名>}——框架 OpenAI 兼容
 *       provider（providerId=openai）从创建上下文取 apiKey/baseUrl（优先于环境变量），
 *       端点与密钥随组合身份走；</li>
 *   <li>env-based 条目（apiKey 与 baseUrl 均空）：保持 {@code provider:<模型名>} 直传，现状零变化，
 *       不注册创建上下文。</li>
 * </ul>
 *
 * <p>热生效：目录快照每次成功重载后联动同步——配置有变化的条目重注册创建上下文（框架旋转语义：
 * 开新代并驱逐旧代缓存，重注册之后的解析即取新配置）；已摘除的条目反注册（组合身份不可解析）。
 * 未变化的条目不重注册，避免无关变更（如租户绑定调整）造成缓存无谓驱逐。</p>
 */
public class ModelCatalogRegistryBridge {

    /** 组合身份的上下文命名空间前缀（不含 {@code @} / {@code #}，满足框架保留字符约束）。 */
    public static final String CONTEXT_ID_PREFIX = "yunxi-model:";
    /** 自定义条目落到的框架 OpenAI 兼容 providerId（组合身份的 modelId 段使用）。 */
    public static final String OPENAI_COMPATIBLE_PROVIDER = "openai";

    /** 日志器，记录创建上下文的注册与反注册动作。 */
    private static final Logger log = LoggerFactory.getLogger(ModelCatalogRegistryBridge.class);

    /** 目录快照：同步的条目来源与重载联动对象。 */
    private final ModelCatalogSnapshot snapshot;
    /** 上次同步的上下文指纹：contextId → 配置指纹；用于只在配置真正变化时才重注册。 */
    private final Map<String, String> syncedFingerprints = new LinkedHashMap<>();

    /** 构造即同步一次快照内容，并订阅后续每次重载联动。 */
    public ModelCatalogRegistryBridge(ModelCatalogSnapshot snapshot) {
        this.snapshot = snapshot;
        sync();
        snapshot.addReloadListener(this::sync);
    }

    /** 释放联动（停止跟随快照重载；已注册的框架上下文按框架语义保持）。 */
    public void close() {
        // 快照监听器随快照对象消亡；此处显式清理指纹表即可。
        syncedFingerprints.clear();
    }

    /** 目录条目对应的框架模型身份字符串（路由解析的单一映射点）。 */
    public static String frameworkModelId(ModelCatalogEntry entry) {
        if (isCustom(entry)) {
            return CONTEXT_ID_PREFIX + entry.logicalName()
                    + "@" + OPENAI_COMPATIBLE_PROVIDER + ":" + entry.modelName();
        }
        return entry.provider() + ":" + entry.modelName();
    }

    /** 自定义条目判定：apiKey 或 baseUrl 任一显式配置即走创建上下文通道。 */
    private static boolean isCustom(ModelCatalogEntry entry) {
        return entry.apiKey() != null || entry.baseUrl() != null;
    }

    /** 上下文标识：框架保留字符（@ / #）在逻辑名层校验，缺省信任 ConfigCenter 已拒绝。 */
    private static String contextId(ModelCatalogEntry entry) {
        return CONTEXT_ID_PREFIX + entry.logicalName();
    }

    /**
     * 按快照当前目录同步框架注册：有变化的重注册（旋转换代），已摘除的反注册，未变化的不动。
     */
    private synchronized void sync() {
        Map<String, String> current = new LinkedHashMap<>();
        for (ModelCatalogEntry entry : snapshot.catalogEntries()) {
            if (!isCustom(entry)) {
                continue;
            }
            String id = contextId(entry);
            String fingerprint = entry.modelName() + "|" + entry.baseUrl() + "|" + entry.apiKey();
            current.put(id, fingerprint);
            if (fingerprint.equals(syncedFingerprints.get(id))) {
                continue;
            }
            ModelRegistry.registerCreationContext(id, ModelCreationContext.builder()
                    .apiKey(entry.apiKey())
                    .baseUrl(entry.baseUrl())
                    .build());
            log.info("[模型目录翻译] 已注册创建上下文（配置变更即换代热生效）: {} -> openai:{}",
                    id, entry.modelName());
        }
        for (String stale : syncedFingerprints.keySet()) {
            if (!current.containsKey(stale)) {
                ModelRegistry.unregisterCreationContext(stale);
                log.info("[模型目录翻译] 已反注册创建上下文（条目摘除）: {}", stale);
            }
        }
        syncedFingerprints.clear();
        syncedFingerprints.putAll(current);
    }
}
