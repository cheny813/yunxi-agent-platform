package io.yunxi.app.admin;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.tool.AgentTool;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.spring.boot.admin.registry.AgentRegistry;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 控制面：运行中 Agent 的真实工具目录（工具名 + 展示名）。
 *
 * <p>数据源是框架 admin {@link AgentRegistry} 里已布建 Agent 的 live Toolkit——每个 Agent 构建期
 * 装备的工具（框架默认工具、平台治理工具、MCP 订阅工具）随布建动态变化，本端点聚合真实清单，
 * 不维护静态工具名副本。展示名取框架 {@link AgentTool#getTitle()}：MCP 工具的 title 由框架
 * 透传 MCP 服务器侧声明的 title，因此 MCP 服务器更新工具展示名后无需改动前端；title 为 null 时
 * 由前端按内置映射 → 工具名的回退链展示。供管理端自定义 Agent 表单的工具多选控件作候选数据源；
 * 候选不完整时表单仍允许手输工具名（死名由构建期审计告警兜底）。
 */
@RestController
@RequestMapping("/v1/admin/tool-catalog")
public class ToolCatalogAdminController {

    /** 单个工具条目：name 为工具注册名，title 为框架透传的展示名（MCP 工具来自服务器声明，可为 null）。 */
    public record ToolInfo(String name, String title) {}

    /** 工具目录视图：排序去重后的工具条目并集与扫描的 Agent 数。 */
    public record ToolCatalogView(List<ToolInfo> tools, int agentCount) {}

    private final ObjectProvider<AgentRegistry> agentRegistryProvider;

    public ToolCatalogAdminController(ObjectProvider<AgentRegistry> agentRegistryProvider) {
        this.agentRegistryProvider = agentRegistryProvider;
    }

    /** 聚合全部已布建 Agent 的工具目录；注册表缺失或无 Agent 时返回空目录。同名工具取首个非空 title。 */
    @GetMapping
    public ToolCatalogView get() {
        AgentRegistry registry = agentRegistryProvider.getIfAvailable();
        if (registry == null) {
            return new ToolCatalogView(List.of(), 0);
        }
        List<Agent> agents = registry.list();
        TreeSet<String> names = new TreeSet<>();
        Map<String, String> titles = new LinkedHashMap<>();
        for (Agent agent : agents) {
            Toolkit toolkit = agent.getToolkit();
            if (toolkit == null || toolkit.getToolNames() == null) {
                continue;
            }
            names.addAll(toolkit.getToolNames());
            for (String name : toolkit.getToolNames()) {
                if (titles.containsKey(name)) {
                    continue;
                }
                AgentTool tool = toolkit.getTool(name);
                String title = tool == null ? null : tool.getTitle();
                if (title != null) {
                    titles.put(name, title);
                }
            }
        }
        List<ToolInfo> tools = names.stream()
                .map(name -> new ToolInfo(name, titles.get(name)))
                .toList();
        return new ToolCatalogView(tools, agents.size());
    }
}
