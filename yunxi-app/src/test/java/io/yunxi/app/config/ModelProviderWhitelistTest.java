package io.yunxi.app.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Set;
import org.junit.jupiter.api.Test;

/** 模型 Provider 白名单：仅启动期注入的 providerId 集合可用；HTTP 传入的类名/反射串被拒。 */
class ModelProviderWhitelistTest {

    @Test
    void spiDiscoveredProvidersAreAllowed() {
        ModelProviderWhitelist whitelist =
                new ModelProviderWhitelist(Set.of("dashscope", "ollama", "openai"));

        assertThat(whitelist.contains("ollama")).isTrue();
        assertThat(whitelist.contains("openai-compatible")).isTrue();
        assertThat(whitelist.allowedProviderIds()).contains("openai-compatible", "ollama");
    }

    @Test
    void unknownProviderRejected() {
        ModelProviderWhitelist whitelist = new ModelProviderWhitelist(Set.of("dashscope"));

        assertThat(whitelist.contains("evil-provider")).isFalse();
    }

    @Test
    void httpSuppliedClassNameRejected() {
        ModelProviderWhitelist whitelist = new ModelProviderWhitelist(Set.of("dashscope"));

        assertThat(whitelist.contains("com.evil.CustomProviderFactory")).isFalse();
        assertThatThrownBy(() -> whitelist.requireAllowed("com.evil.CustomProviderFactory"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("providerId");
    }

    @Test
    void whitelistIsImmutableSnapshot() {
        Set<String> source = new java.util.HashSet<>(Set.of("dashscope"));
        ModelProviderWhitelist whitelist = new ModelProviderWhitelist(source);
        source.add("later");

        assertThat(whitelist.contains("later")).isFalse();
    }
}
