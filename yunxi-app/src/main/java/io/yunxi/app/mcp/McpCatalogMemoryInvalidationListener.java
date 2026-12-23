package io.yunxi.app.mcp;

import io.yunxi.app.AgentCapabilityChangeNotifier;
import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.AgentSpec;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * MCP 目录变更 → 受影响 Agent 实例的统一能力真值刷新写入端。
 *
 * <p>按 {@code serverName} 找出订阅该 MCP 服务器的 Agent，逐个交由统一通知器跨实例广播重建。
 * 重建时能力真值随终态工具箱刷新，过期结论由长期记忆治理规则失效。</p>
 */
@Component
public class McpCatalogMemoryInvalidationListener {

    private final ConfigCenter configCenter;
    private final AgentCapabilityChangeNotifier notifier;

    public McpCatalogMemoryInvalidationListener(ConfigCenter configCenter,
            AgentCapabilityChangeNotifier notifier) {
        this.configCenter = configCenter;
        this.notifier = notifier;
    }

    /** 对订阅该 MCP 服务器的每个 Agent 触发重建，刷新能力真值。 */
    @EventListener
    public void onCatalogChanged(McpCatalogChangedEvent event) {
        for (AgentSpec spec : configCenter.listAgentSpecs()) {
            if (spec.mcp() == null || spec.mcp().servers() == null
                    || !spec.mcp().servers().contains(event.serverName())) {
                continue;
            }
            notifier.notifyChanged(spec.identity().agentId());
        }
    }
}
