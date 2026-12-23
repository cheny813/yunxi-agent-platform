package io.yunxi.app.mcp;

import org.springframework.context.ApplicationEvent;

/**
 * MCP 目录能力变更事件：注册 / 启停 / 刷新 / 注销后由管理端发布。
 *
 * <p>监听方据此找出订阅该服务器的 Agent 并触发实例重建，重建时从工具箱终态重新派生能力真值，
 * 使长期记忆中的过期工具可用性断言按新事实失效。{@code enabled} 仅在启停时为非 null。</p>
 */
public class McpCatalogChangedEvent extends ApplicationEvent {

    /** 变更的 MCP 服务器名。 */
    private final String serverName;
    /** 启停后的状态；注册 / 刷新 / 注销为 null。 */
    private final Boolean enabled;

    /** 构造目录变更事件，事件源取服务器名。 */
    public McpCatalogChangedEvent(String serverName, Boolean enabled) {
        super(serverName);
        this.serverName = serverName;
        this.enabled = enabled;
    }

    /** 变更的 MCP 服务器名。 */
    public String serverName() {
        return serverName;
    }

    /** 启停后的状态；非启停操作为 null。 */
    public Boolean enabled() {
        return enabled;
    }
}
