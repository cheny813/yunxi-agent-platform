package io.yunxi.capability;

import java.util.List;
import java.util.Map;

/**
 * 能力平面。单个 MCP 服务器的声明式描述。这是产品平面中 MCP 服务器唯一允许的形态；{@link McpDirectory} 是唯一通过
 * AgentScope-Java 的 {@code McpClientBuilder} 把定义变成存活的 {@code McpClientWrapper} 的组件。
 */
/**
 * @param name      服务器唯一名称（注册与查找键）
 * @param transport 传输方式：STDIO（本地子进程）或 SSE（远程 HTTP）
 * @param command   STDIO 模式的可执行文件路径；SSE 模式为 null
 * @param args      STDIO 模式传给 command 的参数列表；SSE 模式为空列表
 * @param url       SSE 模式的服务器 URL；STDIO 模式为 null
 * @param env       STDIO 模式注入子进程的环境变量；SSE 模式为空 Map
 * @param enabled   是否启用：true 启用该服务器定义，false 禁用
 * @param toolNamePrefix 模型可见工具名的可选命名空间前缀；空串表示直接使用远端工具名
 */
public record McpServerSpec(
        String name,
        Transport transport,
        String command,
        List<String> args,
        String url,
        Map<String, String> env,
        boolean enabled,
        String toolNamePrefix) {

    /** MCP 传输方式：STDIO=本地子进程 stdin/stdout；SSE=远程 Server-Sent Events。 */
    public enum Transport { STDIO, SSE }

    /** 便捷工厂：构建 STDIO 传输的服务器定义（默认启用、无工具名前缀）。 */
    public static McpServerSpec stdio(String name, String command, List<String> args, Map<String, String> env) {
        return new McpServerSpec(name, Transport.STDIO, command, args, null, env, true, "");
    }

    /** 便捷工厂：构建 SSE 传输的服务器定义（默认启用、无工具名前缀）。 */
    public static McpServerSpec sse(String name, String url) {
        return new McpServerSpec(name, Transport.SSE, null, List.of(), url, Map.of(), true, "");
    }

    /** 返回带工具名前缀的副本；前缀用于让远端工具与内置工具同名时仍能共存。 */
    public McpServerSpec withToolNamePrefix(String prefix) {
        return new McpServerSpec(name, transport, command, args, url, env, enabled,
                prefix == null ? "" : prefix.trim());
    }
}
