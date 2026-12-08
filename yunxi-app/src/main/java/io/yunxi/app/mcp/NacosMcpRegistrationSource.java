package io.yunxi.app.mcp;

import com.alibaba.nacos.api.NacosFactory;
import com.alibaba.nacos.api.config.ConfigService;
import com.alibaba.nacos.api.config.listener.Listener;
import com.alibaba.nacos.api.exception.NacosException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.yunxi.capability.McpDirectory;
import io.yunxi.capability.McpServerSpec;
import io.yunxi.runtime.Json;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 应用平面。MCP 动态注册的 Nacos 协调底座（唯一实现，无降级路径）。负责：
 *
 * <ul>
 *   <li>启动时从 Nacos {@code dataId} 读取全量目录快照并同步进内存权威目录 {@link McpDirectory}；</li>
 *   <li>注册 Nacos 配置监听器，目录内容变更时实时对齐；</li>
 *   <li>运行时 {@code register/unregister} 先更新内存目录、再发布全量快照回 Nacos（解决多实例读-改-写竞态）；</li>
 *   <li>Nacos 是必备基础设施：不可达 / 读取 / 发布失败一律 fail-fast，杜绝"本地目录 vs Nacos 目录"双路径分叉。</li>
 * </ul>
 *
 * <p><b>首次引导</b>：Nacos dataId 不存在（快照为空）时，用 {@code static-servers} 中 enabled 项
 * 初始化并发布为首次快照；此后 Nacos 是唯一真相源，static-servers 不再参与。
 * Agent 构建期按名从目录解析，无需写死连接。
 */
@Component
public class NacosMcpRegistrationSource implements AutoCloseable {

    /** MCP 协调日志入口。 */
    private static final Logger log = LoggerFactory.getLogger(NacosMcpRegistrationSource.class);

    /** 内存权威目录：与 Nacos 全量快照镜像对齐。 */
    private final McpDirectory mcpDirectory;
    /** Nacos 协调底座配置。 */
    private final McpNacosProperties props;
    /** JSON 序列化器：与平台 Json 行为一致。 */
    private final ObjectMapper objectMapper = Json.objectMapper();

    /** Nacos 配置服务：启动后由 init 建立，供发布/监听快照。 */
    private volatile ConfigService configService;
    /** 监听器回调专用的单线程执行器：一次创建、全程复用，close 时关闭。 */
    private volatile java.util.concurrent.ExecutorService listenerExecutor;
    /** 已注册监听器引用，供 close 时按 dataId/group 精确移除。 */
    private volatile com.alibaba.nacos.api.config.listener.Listener registeredListener;

    /** 注入内存权威目录与 Nacos 协调底座配置。 */
    public NacosMcpRegistrationSource(McpDirectory mcpDirectory, McpNacosProperties props) {
        this.mcpDirectory = mcpDirectory;
        this.props = props;
    }

    /** 启动期初始化：Nacos 是必备真相源；连接/读取失败 fail-fast，快照空则用 static-servers 首次引导。 */
    @PostConstruct
    public void init() {
        try {
            Properties p = new Properties();
            p.setProperty("serverAddr", props.getServerAddr());
            if (props.getNamespace() != null && !props.getNamespace().isBlank()) {
                p.setProperty("namespace", props.getNamespace());
            }
            configService = NacosFactory.createConfigService(p);
            String content = configService.getConfig(props.getDataId(), props.getGroup(), 5000);
            if (content == null || content.isBlank()) {
                // 首次启动：用 enabled 种子初始化，CAS 发布（casMd5="" 表示期望 dataId 不存在）。
                // 多实例并发引导时仅一个 CAS 成功；失败者重读 Nacos 快照，绝不覆盖对方已写入的运行时注册项。
                List<McpServerConfig> seeds = seedFromStaticServers();
                if (!publishSnapshotCas(seeds, "")) {
                    String latest = configService.getConfig(props.getDataId(), props.getGroup(), 5000);
                    syncFromContent(latest); // 以先到者为准
                    log.info("[MCP] 首次引导 CAS 冲突，已改以 Nacos 现有快照为准");
                } else {
                    log.info("[MCP] Nacos 快照为空，已用 static-servers 引导并发布首次快照");
                }
            } else {
                syncFromContent(content);
            }
            listenerExecutor = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "nacos-mcp-snapshot-listener");
                t.setDaemon(true);
                return t;
            });
            com.alibaba.nacos.api.config.listener.Listener listener = new Listener() {
                /** 复用唯一执行器：串行处理快照变更，避免每次回调新建线程造成泄漏。 */
                @Override
                public Executor getExecutor() {
                    return listenerExecutor;
                }

                /** 快照变更回调：同步内存目录；失败仅记 ERROR 并保留旧目录，不清空。 */
                @Override
                public void receiveConfigInfo(String cfg) {
                    try {
                        syncFromContent(cfg);
                    } catch (RuntimeException e) {
                        // 监听路径不 fail-fast 整个进程（运行中），但保留旧目录、拒绝清空。
                        log.error("[MCP] Nacos 快照同步失败，保留当前内存目录：{}", e.getMessage(), e);
                    }
                }
            };
            registeredListener = listener;
            configService.addListener(props.getDataId(), props.getGroup(), listener);
            log.info("[MCP] 已接入 Nacos 协调底座 {}，监听 dataId={} group={}",
                    props.getServerAddr(), props.getDataId(), props.getGroup());
        } catch (NacosException | RuntimeException e) {
            // fail-fast：Nacos 不可达 / 读取 / 发布失败直接阻止启动，杜绝"本地目录 vs Nacos"双路径。
            // 保留原始异常消息（cause 链完整），便于日志检索区分连接/解析/发布阶段。
            String phase = e instanceof IllegalStateException ? e.getMessage() : "Nacos 连接或读取失败";
            throw new IllegalStateException("Nacos MCP 目录初始化失败（" + phase + "）: "
                    + e.getMessage(), e);
        }
    }

    /**
     * 首次引导：把 static-servers 中 enabled 项写入内存目录，并返回原始配置列表。
     * 返回原始列表而非从 spec 反推，是为了保留 description/headers/timeout/group 等
     * {@link McpServerSpec} 不承载的字段——它们在 Nacos 中是唯一真相源，往返会永久丢失。
     */
    private List<McpServerConfig> seedFromStaticServers() {
        List<McpServerConfig> configured = props.getStaticServers();
        if (configured == null || configured.isEmpty()) {
            return List.of();
        }
        List<McpServerConfig> enabled = new ArrayList<>();
        for (McpServerConfig c : configured) {
            if (c == null || c.getName() == null || !Boolean.TRUE.equals(c.getEnabled())) {
                continue;
            }
            mcpDirectory.register(c.toSpec());
            enabled.add(c);
        }
        log.info("[MCP] 首次引导种子：{}", enabled.stream().map(McpServerConfig::getName).toList());
        return enabled;
    }

    /** 把 Nacos 快照内容对齐进内存目录（启用项注册、禁用/缺失项移除），使目录成为 Nacos 全量快照的镜像。 */
    private void syncFromContent(String content) {
        List<McpServerConfig> desired = parse(content);
        Set<String> desiredNames = new HashSet<>();
        for (McpServerConfig c : desired) {
            if (c == null || c.getName() == null) {
                continue;
            }
            if (!Boolean.TRUE.equals(c.getEnabled())) {
                mcpDirectory.unregister(c.getName());
                continue;
            }
            mcpDirectory.register(c.toSpec());
            desiredNames.add(c.getName());
        }
        // 移除目录中不再出现在快照里的条目（内存权威目录 + Nacos 全量快照）
        for (McpServerSpec existing : mcpDirectory.all()) {
            if (!desiredNames.contains(existing.name())) {
                mcpDirectory.unregister(existing.name());
            }
        }
        log.info("[MCP] 目录已与 Nacos 快照对齐，当前服务器：{}",
                mcpDirectory.all().stream().map(McpServerSpec::name).toList());
    }

    /**
     * 解析快照 JSON 为配置列表；解析失败抛异常（Nacos 是唯一真相源，静默返回空列表会导致
     * syncFromContent 把内存目录全部清空——误改 Nacos 内容为非法 JSON 时灾难性）。
     */
    private List<McpServerConfig> parse(String content) {
        if (content == null || content.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(content, new TypeReference<List<McpServerConfig>>() {});
        } catch (Exception e) {
            throw new IllegalStateException("解析 Nacos MCP 目录快照失败（拒绝清空内存目录）: "
                    + e.getMessage(), e);
        }
    }

    /** 运行时注册一个服务器（供 REST API 调用），更新内存目录并回写全量快照到 Nacos。 */
    public synchronized void register(McpServerConfig cfg) {
        if (cfg == null || cfg.getName() == null) {
            throw new IllegalArgumentException("MCP 服务器 name 不能为空");
        }
        if (cfg.getEnabled() == null) {
            cfg.setEnabled(true);
        }
        mcpDirectory.register(cfg.toSpec());
        publishSnapshot();
    }

    /** 运行时注销一个服务器（供 REST API 调用），更新内存目录并回写全量快照到 Nacos。 */
    public synchronized void unregister(String name) {
        mcpDirectory.unregister(name);
        publishSnapshot();
    }

    /** 把内存目录序列化为全量快照发布到 Nacos；失败抛异常让写操作失败（fail-fast）。 */
    private void publishSnapshot() {
        ConfigService cs = configService;
        try {
            cs.publishConfig(props.getDataId(), props.getGroup(), serializeSnapshot());
        } catch (Exception e) {
            // fail-fast：发布失败必须让写操作失败，否则内存目录与 [Nacos] 真相源分叉。
            throw new IllegalStateException("发布 Nacos 快照失败（MCP 目录必须与 Nacos 一致）: "
                    + e.getMessage(), e);
        }
    }

    /** CAS 发布快照；casMd5="" 表示期望 dataId 不存在。返回 false 表示并发冲突（已有写入）。 */
    private boolean publishSnapshotCas(String casMd5) {
        return publishSnapshotCas(serializeSnapshot(), casMd5);
    }

    /** CAS 发布指定内容（首次引导用原始种子，保留扩展字段）。 */
    private boolean publishSnapshotCas(List<McpServerConfig> snapshot, String casMd5) {
        try {
            return publishSnapshotCas(objectMapper.writeValueAsString(snapshot), casMd5);
        } catch (Exception e) {
            throw new IllegalStateException("序列化 MCP 首次引导快照失败: " + e.getMessage(), e);
        }
    }

    /** CAS 发布指定 JSON 快照；casMd5="" 表示期望 dataId 不存在，冲突返回 false。 */
    private boolean publishSnapshotCas(String json, String casMd5) {
        ConfigService cs = configService;
        try {
            return cs.publishConfigCas(props.getDataId(), props.getGroup(), json, casMd5);
        } catch (NacosException e) {
            throw new IllegalStateException("CAS 发布 Nacos MCP 快照失败: " + e.getMessage(), e);
        }
    }

    /** 把内存目录全部条目序列化为快照 JSON（经 spec 反推，运行时注册项）。 */
    private String serializeSnapshot() {
        try {
            List<McpServerConfig> snapshot = new ArrayList<>();
            for (McpServerSpec s : mcpDirectory.all()) {
                snapshot.add(McpServerConfig.fromSpec(s));
            }
            return objectMapper.writeValueAsString(snapshot);
        } catch (Exception e) {
            throw new IllegalStateException("序列化 MCP 快照失败: " + e.getMessage(), e);
        }
    }

    /** 返回内存目录当前全部条目（Nacos 托管，状态恒 UP）。 */
    public List<McpServerConfig> currentEntries() {
        List<McpServerConfig> list = new ArrayList<>();
        for (McpServerSpec s : mcpDirectory.all()) {
            McpServerConfig c = McpServerConfig.fromSpec(s);
            c.setStatus("UP");
            list.add(c);
        }
        return list;
    }

    /** 当前是否被 Nacos 托管（Nacos 为必备基础设施，恒 true）。 */
    public boolean isNacosManaged() {
        return true;
    }

    /** 应用关闭时移除 Nacos 监听、关闭回调线程；未初始化时无操作（幂等）。 */
    @Override
    public void close() {
        ConfigService service = configService;
        com.alibaba.nacos.api.config.listener.Listener listener = registeredListener;
        if (service != null && listener != null) {
            try {
                service.removeListener(props.getDataId(), props.getGroup(), listener);
            } catch (RuntimeException e) {
                log.warn("[MCP] 移除 Nacos 监听器失败：{}", e.getMessage());
            }
        }
        java.util.concurrent.ExecutorService executor = listenerExecutor;
        if (executor != null) {
            executor.shutdownNow();
        }
    }
}
