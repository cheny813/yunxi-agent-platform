package io.yunxi.app.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import io.yunxi.capability.ModelEntry;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

/**
 * models.yml 目录段的绑定契约：catalog 条目的 provider / model / api-key-env / base-url-env
 * 必须绑定到 ModelEntry 的对应属性。
 *
 * <p>键名写错时不会报错——{@code @ConfigurationProperties} 默认忽略未知字段，只会静默取默认值，
 * 该测试把这种静默失效变成可见失败。</p>
 */
class ModelCatalogYmlBindingTest {

    @Test
    void catalogEntries_bindEndpointAndCredentialSources() throws IOException {
        List<PropertySource<?>> sources = new YamlPropertySourceLoader()
                .load("models", new ClassPathResource("config/models.yml"));

        Map<String, ModelEntry> catalog = new Binder(ConfigurationPropertySources.from(sources))
                .bind("yunxi.models.catalog", Bindable.mapOf(String.class, ModelEntry.class))
                .orElseThrow(() -> new IllegalStateException("models.yml 未声明 yunxi.models.catalog"));

        ModelEntry remote = catalog.get("qwen4-max");
        assertNotNull(remote, "models.yml 必须声明 qwen4-max 条目");
        assertEquals("openai", remote.getProvider());
        assertEquals("qwen4-max", remote.getModel());
        assertEquals("OPENAI_API_KEY", remote.getApiKeyEnv(), "凭据来源键必须绑定到 apiKeyEnv");
        assertEquals("OPENAI_BASE_URL", remote.getBaseUrlEnv(), "端点来源键必须绑定到 baseUrlEnv");

        // 含点号的逻辑名必须完整绑定：Map 键中的点号若被当作嵌套分隔符，
        // 条目会被静默丢弃（自动选型的 cheap 文本模型与多模态分支随之消失）。
        assertEquals(9, catalog.size(), "yml 目录段条目数必须完整绑定");
        ModelEntry cheap = catalog.get("qwen3.8-flash");
        assertNotNull(cheap, "含点号的逻辑名 qwen3.8-flash 不得被绑定器静默丢弃");
        assertEquals("qwen3.8-flash", cheap.getModel());
        assertEquals("cheap", cheap.getCostTier());
        ModelEntry omni = catalog.get("qwen3.8-omni-flash");
        assertNotNull(omni, "含点号的逻辑名 qwen3.8-omni-flash 不得被绑定器静默丢弃");
        assertEquals("qwen3.8-omni-flash", omni.getModel());
        assertEquals(List.of("vision", "video", "fast"), omni.getStrengths());
        ModelEntry vl = catalog.get("qwen3-vl-plus");
        assertNotNull(vl, "models.yml 必须声明 qwen3-vl-plus 视觉备选条目");
        assertEquals("qwen3-vl-plus", vl.getModel());
        assertEquals(List.of("vision"), vl.getStrengths());

        ModelEntry local = catalog.get("local-decision");
        assertNotNull(local, "models.yml 必须声明 local-decision 条目");
        assertEquals("ollama", local.getProvider());
        assertNull(local.getBaseUrlEnv(), "未声明端点来源的条目该属性为空");
    }
}
