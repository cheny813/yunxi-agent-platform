package io.yunxi.app.mcp;

import io.yunxi.capability.McpServerSpec;
import java.util.List;
import java.util.Map;

/**
 * 应用平面。Nacos 目录条目 / REST 请求体的统一数据结构，字段对齐 MCP 官方 {@code server.json} 规范
 * （MCP 动态注册）。{@code status} 为运行时只读字段，不参与持久化。
 */
public class McpServerConfig {

    /** MCP 服务器名称（唯一标识）。 */
    private String name;
    /** 传输方式：{@code stdio} 或 {@code sse}（大小写不敏感）。 */
    private String transport;
    /** SSE 传输的服务端 URL。 */
    private String url;
    /** stdio 传输的启动命令。 */
    private String command;
    /** stdio 传输的命令行参数列表。 */
    private List<String> args;
    /** HTTP 请求头：key 为头名，value 为头值。 */
    private Map<String, String> headers;
    /** stdio 子进程环境变量：key 为变量名，value 为变量值。 */
    private Map<String, String> env;
    /** 超时时间（单位由调用方约定，如秒或毫秒）。 */
    private Integer timeout;
    /** 是否启用；默认 true。 */
    private Boolean enabled = true;
    /** 服务器描述。 */
    private String description;
    /** 服务器所属分组。 */
    private String group;
    /** 模型可见工具名的可选命名空间前缀。 */
    private String toolNamePrefix;
    /** 运行时状态（只读，不参与持久化）。 */
    private String status;

    /** 把目录条目转换为框架 MCP 规格：transport 为 stdio 走 stdio 规格，否则一律 SSE。 */
    public McpServerSpec toSpec() {
        McpServerSpec.Transport t = "stdio".equalsIgnoreCase(transport)
                ? McpServerSpec.Transport.STDIO : McpServerSpec.Transport.SSE;
        McpServerSpec spec = t == McpServerSpec.Transport.STDIO
                ? McpServerSpec.stdio(name, command, args != null ? args : List.of(), env)
                : McpServerSpec.sse(name, url);
        return spec.withToolNamePrefix(toolNamePrefix == null ? "" : toolNamePrefix.trim());
    }

    /** 从框架 MCP 规格反向构造目录条目（status 等运行时字段不回填）。 */
    public static McpServerConfig fromSpec(McpServerSpec s) {
        McpServerConfig c = new McpServerConfig();
        c.setName(s.name());
        c.setTransport(s.transport() == McpServerSpec.Transport.STDIO ? "stdio" : "sse");
        c.setUrl(s.url());
        c.setCommand(s.command());
        c.setArgs(s.args());
        c.setEnv(s.env());
        c.setEnabled(s.enabled());
        c.setToolNamePrefix(s.toolNamePrefix());
        return c;
    }

    /** 返回服务器名称。 */
    public String getName() { return name; }
    /** 设置服务器名称。 */
    public void setName(String name) { this.name = name; }

    /** 返回传输方式（stdio / sse）。 */
    public String getTransport() { return transport; }
    /** 设置传输方式。 */
    public void setTransport(String transport) { this.transport = transport; }

    /** 返回 SSE 服务端 URL。 */
    public String getUrl() { return url; }
    /** 设置 SSE 服务端 URL。 */
    public void setUrl(String url) { this.url = url; }

    /** 返回 stdio 启动命令。 */
    public String getCommand() { return command; }
    /** 设置 stdio 启动命令。 */
    public void setCommand(String command) { this.command = command; }

    /** 返回 stdio 命令行参数列表。 */
    public List<String> getArgs() { return args; }
    /** 设置 stdio 命令行参数列表。 */
    public void setArgs(List<String> args) { this.args = args; }

    /** 返回 HTTP 请求头（头名→头值）。 */
    public Map<String, String> getHeaders() { return headers; }
    /** 设置 HTTP 请求头。 */
    public void setHeaders(Map<String, String> headers) { this.headers = headers; }

    /** 返回 stdio 子进程环境变量（变量名→变量值）。 */
    public Map<String, String> getEnv() { return env; }
    /** 设置 stdio 子进程环境变量。 */
    public void setEnv(Map<String, String> env) { this.env = env; }

    /** 返回超时时间。 */
    public Integer getTimeout() { return timeout; }
    /** 设置超时时间。 */
    public void setTimeout(Integer timeout) { this.timeout = timeout; }

    /** 返回是否启用。 */
    public Boolean getEnabled() { return enabled; }
    /** 设置是否启用。 */
    public void setEnabled(Boolean enabled) { this.enabled = enabled; }

    /** 返回服务器描述。 */
    public String getDescription() { return description; }
    /** 设置服务器描述。 */
    public void setDescription(String description) { this.description = description; }

    /** 返回所属分组。 */
    public String getGroup() { return group; }
    /** 设置所属分组。 */
    public void setGroup(String group) { this.group = group; }

    /** 返回模型可见工具名前缀。 */
    public String getToolNamePrefix() { return toolNamePrefix; }
    /** 设置模型可见工具名前缀。 */
    public void setToolNamePrefix(String toolNamePrefix) { this.toolNamePrefix = toolNamePrefix; }

    /** 返回运行时状态。 */
    public String getStatus() { return status; }
    /** 设置运行时状态。 */
    public void setStatus(String status) { this.status = status; }
}
