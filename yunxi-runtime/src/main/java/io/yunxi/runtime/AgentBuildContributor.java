package io.yunxi.runtime;

import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.core.tool.Toolkit;
import io.yunxi.definition.AgentSpec;
import org.springframework.lang.Nullable;

/**
 * 构建期贡献点。允许产品平面在 Agent 构建前注入横切中间件与工具，
 * 而不破坏「运行时唯一装配点」边界：运行时只认识本 SPI 与 AgentSpec，不感知任何具体集成实现。
 *
 * <p>实现类由产品平面提供，按 AgentSpec 判定是否贡献。</p>
 */
public interface AgentBuildContributor {

    /** 返回该 Agent 需要在 build 期额外注册的横切中间件；不贡献则返回 null。 */
    @Nullable
    default MiddlewareBase buildTimeMiddleware(AgentSpec spec) {
        return null;
    }

    /**
     * 构建期工具贡献：向该 Agent 已组装的 toolkit 注册平台工具；不贡献则默认 no-op。
     * 调用时机在 toolkit 组装完成之后、动态工具发现中间件创建之前，注册的工具对工具搜索同样可见。
     */
    default void contributeTools(AgentSpec spec, Toolkit toolkit) {
    }
}
