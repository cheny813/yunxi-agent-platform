package io.yunxi.a2ui;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.middleware.MiddlewareBase;
import java.util.EnumSet;
import java.util.Set;
import reactor.core.publisher.Mono;

/**
 * A2UI 协议说明注入中间件（order=20，框架按 order 降序排列，位于会话工具组激活（50）之内、审计（10）之外）。
 *
 * <p>职责：把 a2ui4j 生成的协议说明追加到 Agent 的 system prompt，使模型知道如何产出
 * {@code <a2ui-json>} 哨兵块——这是 A2UI 渲染协议能被模型正确遵循的前提。
 *
 * <p>归属：协议内容全权由 a2ui4j 的 {@code CatalogPromptBuilder} 生成（单一真相源），
 * 本类只经框架原生 {@code onSystemPrompt} 扩展点接线，不自行拼装或复制任何协议规则。
 * 默认不注册，由 {@code A2uiAgentBuildContributor} 按 per-Agent 声明或全局开关显式启用。
 *
 * <p>无状态：prompt 文本在构造期注入且不可变，所有实例共享同一份配置，天然集群安全。
 */
public class A2uiPromptMiddleware implements MiddlewareBase {

    /** A2UI 协议说明文本（由 a2ui4j 生成，构造期一次性注入）。 */
    private final String a2uiPrompt;

    /** 构造期注入 a2ui4j 生成的协议说明文本；可为 null/空白，此时中间件不追加任何内容。 */
    public A2uiPromptMiddleware(String a2uiPrompt) {
        this.a2uiPrompt = a2uiPrompt;
    }

    /** 洋葱链层级：20，按 order 降序排列，位于会话工具组激活（50）之内、对话审计（10）之外。 */
    @Override
    public int order() {
        return 20;
    }

    /** 只挂载 system prompt 扩展点，不参与模型/工具/事件流。 */
    @Override
    public Set<ExtensionPoint> activePoints() {
        return EnumSet.of(ExtensionPoint.ON_SYSTEM_PROMPT);
    }

    /**
     * 把协议说明追加到当前 prompt 末尾：空说明或空 prompt 时原样返回，避免引入多余空行。
     */
    @Override
    public Mono<String> onSystemPrompt(Agent agent, RuntimeContext ctx, String currentPrompt) {
        if (a2uiPrompt == null || a2uiPrompt.isBlank()) {
            return Mono.justOrEmpty(currentPrompt);
        }
        if (currentPrompt == null || currentPrompt.isBlank()) {
            return Mono.just(a2uiPrompt);
        }
        return Mono.just(currentPrompt + "\n\n" + a2uiPrompt);
    }
}
