package io.yunxi.app.config;

import io.agentscope.core.model.spi.ModelProvider;
import java.util.LinkedHashSet;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.TreeSet;

/**
 * 模型 Provider 白名单：可用 providerId 的唯一集合，启动期由框架 {@link ModelProvider} SPI
 * （ServiceLoader，classpath 固定）发现，外加 OpenAI 兼容端点标记；运行期不可变，HTTP 无法扩充。
 *
 * <p>自定义 Provider 工厂的"热注册"路径是框架原生的 SPI：把实现放到 classpath 即被
 * {@code ModelRegistry} 发现并按 providerId 解析；本类只把已发现的 providerId 暴露为白名单，
 * 供目录管理端校验引用，不校验/加载任何请求携带的类名或反射串（框架没有 unregisterFactory，
 * 故运行期不动态装卸工厂，避免幽灵工厂）。</p>
 */
public final class ModelProviderWhitelist {

    /** OpenAI 兼容自定义端点的标记 providerId（创建上下文翻译层使用）。 */
    public static final String OPENAI_COMPATIBLE = "openai-compatible";

    /** 启动期固定的白名单快照（不可变）。 */
    private final Set<String> providerIds;

    /** 以显式 providerId 集合构造（供测试/裁剪）。openai-compatible 始终纳入。 */
    public ModelProviderWhitelist(Set<String> discovered) {
        Set<String> ids = new LinkedHashSet<>();
        if (discovered != null) {
            for (String id : discovered) {
                if (id != null && !id.isBlank()) {
                    ids.add(id.trim());
                }
            }
        }
        ids.add(OPENAI_COMPATIBLE);
        this.providerIds = Set.copyOf(ids);
    }

    /** 从框架 SPI 发现全部 ModelProvider 的 providerId 构造白名单（生产装配入口）。 */
    public static ModelProviderWhitelist fromServiceLoader() {
        Set<String> ids = new LinkedHashSet<>();
        for (ModelProvider provider : ServiceLoader.load(ModelProvider.class)) {
            try {
                String id = provider.providerId();
                if (id != null && !id.isBlank()) {
                    ids.add(id.trim());
                }
            } catch (RuntimeException | LinkageError e) {
                // 单个 provider 声明异常不影响其余白名单装配。
                continue;
            }
        }
        return new ModelProviderWhitelist(ids);
    }

    /** 是否包含给定 providerId（精确匹配；类名/反射串天然不在白名单内）。 */
    public boolean contains(String providerId) {
        return providerId != null && providerIds.contains(providerId.trim());
    }

    /** 校验并断言 providerId 在白名单内，否则抛异常（映射 400）。 */
    public void requireAllowed(String providerId) {
        if (!contains(providerId)) {
            throw new IllegalArgumentException("providerId 不在白名单内: " + String.valueOf(providerId));
        }
    }

    /** 白名单快照（排序后不可变），供管理端展示。 */
    public Set<String> allowedProviderIds() {
        return Set.copyOf(new TreeSet<>(providerIds));
    }

    /** SPI 发现的 providerId（不含 openai-compatible 标记），供展示区分。 */
    public Set<String> spiProviderIds() {
        Set<String> spi = new TreeSet<>(providerIds);
        spi.remove(OPENAI_COMPATIBLE);
        return Set.copyOf(spi);
    }
}
