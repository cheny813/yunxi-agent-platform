package io.yunxi.app.config;

import io.yunxi.capability.ModelEntry;
import io.yunxi.capability.ModelProperties;
import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.ModelCatalogEntry;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 模型目录首启种子播种器：ConfigCenter 的 {@code model_catalog} kind 为空时，把 {@code models.yml}
 * 目录段（yunxi.models.catalog）转换为目录条目写入共享真相源，保证平台升级后既有模型声明仍可用；
 * 库中已有条目（含历史种子或管理端写入）时忽略 yml 目录段——管理端成为唯一维护入口。
 *
 * <p>种子条目均为 env-based（baseUrl / apiKey 为 null，密钥走 apiKeyEnv，端点来源走 baseUrlEnv），
 * 不把明文密钥与明文端点播种入库；重复调用幂等（非空即跳过，不产生重复行）。</p>
 */
public class ModelCatalogSeeder {

    /** 日志器，记录播种与忽略动作。 */
    private static final Logger log = LoggerFactory.getLogger(ModelCatalogSeeder.class);

    /** 配置中心：目录条目的写入入口与空表判定来源。 */
    private final ConfigCenter configCenter;
    /** 模型配置（models.yml 绑定）：播种时的目录段来源。 */
    private final ModelProperties modelProperties;

    /** 注入配置中心与模型配置构造播种器。 */
    public ModelCatalogSeeder(ConfigCenter configCenter, ModelProperties modelProperties) {
        this.configCenter = configCenter;
        this.modelProperties = modelProperties;
    }

    /** 目录为空时播种 yml 目录段；已有条目时打 INFO 忽略（管理端为唯一真相源）。 */
    public void seedIfNeeded() {
        if (!configCenter.listModelCatalogEntries().isEmpty()) {
            log.info("[模型目录] ConfigCenter 已有模型目录条目，忽略 models.yml 目录段（管理端为唯一维护入口）");
            return;
        }
        Map<String, ModelEntry> catalog = modelProperties.getCatalog();
        if (catalog == null || catalog.isEmpty()) {
            log.info("[模型目录] 目录为空且 models.yml 未声明模型，跳过播种");
            return;
        }
        for (Map.Entry<String, ModelEntry> e : catalog.entrySet()) {
            ModelEntry yml = e.getValue();
            configCenter.registerModelCatalogEntry(new ModelCatalogEntry(
                    e.getKey(),
                    yml.getProvider(),
                    yml.getModel(),
                    null,
                    yml.getBaseUrlEnv(),
                    null,
                    yml.getApiKeyEnv(),
                    yml.getType(),
                    yml.getCostTier(),
                    yml.getContextWindow() == null ? 0 : yml.getContextWindow()));
        }
        log.info("[模型目录] 已从 models.yml 目录段播种 {} 条模型目录条目", catalog.size());
    }
}
