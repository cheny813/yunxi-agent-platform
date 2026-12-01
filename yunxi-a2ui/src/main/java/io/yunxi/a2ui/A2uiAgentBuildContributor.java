package io.yunxi.a2ui;

import io.a2ui4j.catalog.CatalogPromptBuilder;
import io.a2ui4j.catalog.JsonCatalog;
import io.agentscope.core.middleware.MiddlewareBase;
import io.yunxi.definition.AgentSpec;
import io.yunxi.runtime.AgentBuildContributor;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * A2UI 装配贡献点：per-Agent 声明（spec 的 a2ui 段）永远优先于全局开关
 * yunxi.agent.a2ui.enabled——局部显式 enabled=true 强制开启，显式 enabled=false 强制关闭（覆盖全局），
 * 仅当局部未声明（a2ui 段缺失）时才跟随全局开关。
 *
 * <p>判定只在本类一处实现；接线由运行时统一的 AgentBuildContributor 循环完成，
 * 运行时不感知 a2ui 具体实现。</p>
 */
@Component
public class A2uiAgentBuildContributor implements AgentBuildContributor {

    @Value("${yunxi.agent.a2ui.enabled:false}")
    private boolean globalEnabled;

    @Override
    public MiddlewareBase buildTimeMiddleware(AgentSpec spec) {
        // 局部显式声明优先于全局开关：enabled=false 覆盖全局开启，
        // enabled=true 在全局关闭时仍开启；局部未声明时才跟随全局。
        if (spec.a2ui() != null) {
            return spec.a2ui().enabled() ? new A2uiPromptMiddleware(basicCatalogPrompt()) : null;
        }
        return globalEnabled ? new A2uiPromptMiddleware(basicCatalogPrompt()) : null;
    }

    private static String basicCatalogPrompt() {
        try (InputStream in = A2uiAgentBuildContributor.class
                .getResourceAsStream("/spec/v1_0/catalogs/basic/catalog.json")) {
            if (in == null) {
                throw new IllegalStateException("basic catalog 资源缺失");
            }
            String json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            return CatalogPromptBuilder.systemPrompt(JsonCatalog.load(new ObjectMapper().readTree(json)), null);
        } catch (IOException e) {
            throw new IllegalStateException("读取 basic catalog 失败", e);
        }
    }
}
