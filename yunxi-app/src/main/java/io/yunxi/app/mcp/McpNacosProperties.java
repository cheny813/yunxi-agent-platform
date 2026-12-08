package io.yunxi.app.mcp;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 应用平面。MCP 动态注册的 Nacos 协调底座配置。对应文档《06. 配置指南 · MCP 动态注册配置》。
 *
 * <p>Nacos 为必备基础设施：每个 MCP 服务器条目以全量快照形式持久化到 Nacos {@code dataId}
 * （默认 {@code yunxi.mcp-servers.json}），多实例共享同一权威目录；连接/发布失败 fail-fast。
 * {@code staticServers} 仅在 Nacos 快照为空时作首次引导种子，之后 Nacos 是唯一真相源。
 */
@ConfigurationProperties(prefix = "yunxi.mcp.nacos")
public class McpNacosProperties {

    /** Nacos 服务地址（host:port）。 */
    private String serverAddr = "127.0.0.1:8848";
    /** Nacos 命名空间。 */
    private String namespace = "public";
    /** MCP 服务器条目所在的 Nacos 分组。 */
    private String group = "YUNXI_MCP_GROUP";
    /** 全量快照持久化的 Nacos dataId。 */
    private String dataId = "yunxi.mcp-servers.json";
    /** 协调服务名（用于多实例选举/协调）。 */
    private String coordinatorService = "yunxi-mcp-coordinator";
    /** 协调服务所在分组。 */
    private String coordinatorGroup = "YUNXI_MCP_GROUP";

    /** 首次引导种子（仅 Nacos dataId 快照为空时使用；之后 Nacos 是唯一真相源）。 */
    private List<McpServerConfig> staticServers;

    /** 返回 Nacos 服务地址。 */
    public String getServerAddr() {
        return serverAddr;
    }

    /** 设置 Nacos 服务地址。 */
    public void setServerAddr(String serverAddr) {
        this.serverAddr = serverAddr;
    }

    /** 返回 Nacos 命名空间。 */
    public String getNamespace() {
        return namespace;
    }

    /** 设置 Nacos 命名空间。 */
    public void setNamespace(String namespace) {
        this.namespace = namespace;
    }

    /** 返回 MCP 快照所在分组。 */
    public String getGroup() {
        return group;
    }

    /** 设置 MCP 快照所在分组。 */
    public void setGroup(String group) {
        this.group = group;
    }

    /** 返回快照 dataId。 */
    public String getDataId() {
        return dataId;
    }

    /** 设置快照 dataId。 */
    public void setDataId(String dataId) {
        this.dataId = dataId;
    }

    /** 返回协调服务名。 */
    public String getCoordinatorService() {
        return coordinatorService;
    }

    /** 设置协调服务名。 */
    public void setCoordinatorService(String coordinatorService) {
        this.coordinatorService = coordinatorService;
    }

    /** 返回协调服务分组。 */
    public String getCoordinatorGroup() {
        return coordinatorGroup;
    }

    /** 设置协调服务分组。 */
    public void setCoordinatorGroup(String coordinatorGroup) {
        this.coordinatorGroup = coordinatorGroup;
    }

    /** 返回首次引导种子服务器列表（快照为空时使用）。 */
    public List<McpServerConfig> getStaticServers() {
        return staticServers;
    }

    /** 设置首次引导种子服务器列表。 */
    public void setStaticServers(List<McpServerConfig> staticServers) {
        this.staticServers = staticServers;
    }
}
