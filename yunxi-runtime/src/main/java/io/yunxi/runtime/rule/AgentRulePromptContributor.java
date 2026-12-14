package io.yunxi.runtime.rule;

import io.agentscope.core.middleware.MiddlewareBase;
import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.AgentSpec;
import io.yunxi.runtime.AgentBuildContributor;
import org.springframework.stereotype.Component;

/**
 * 工作区规则装配贡献点：由既有统一贡献点循环为每个 Agent 挂上规则提示词中间件。
 *
 * <p>规则是否注入由请求期租户与 ConfigCenter 内容决定，构建期只负责挂接中间件。
 */
@Component
public class AgentRulePromptContributor implements AgentBuildContributor {

    /** 规则真相源。 */
    private final ConfigCenter configCenter;

    /** 构造期注入 ConfigCenter。 */
    public AgentRulePromptContributor(ConfigCenter configCenter) {
        this.configCenter = configCenter;
    }

    /** 为所有 Agent 贡献规则中间件；空规则租户在请求期零行为变化。 */
    @Override
    public MiddlewareBase buildTimeMiddleware(AgentSpec spec) {
        return new AgentRulePromptMiddleware(configCenter);
    }
}
