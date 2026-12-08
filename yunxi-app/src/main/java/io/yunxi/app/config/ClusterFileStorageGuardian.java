package io.yunxi.app.config;

import io.yunxi.app.storage.FileStorageProperties;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 集群形态文件存储一致性门禁。
 *
 * <p>{@code yunxi.cluster.mode=cluster} 表示多实例部署，此时文件（工作区 / MEMORY.md / RAG 分块 /
 * 技能正文）必须由所有实例共享的后端承载——即 {@code s3} 或 {@code cos}。若仍用 {@code local}
 * （进程内 {@code InMemoryStore}），各副本文件目录会静默分叉，产生双份真相。
 *
 * <p>本校验无条件 fail-closed（用户 2026-11-30 裁决"cluster 必须强制显式配 s3/cos"）：
 * cluster + local/空 → 启动即拒。standalone 形态不检查（单机 local 合法）。
 */
@Component
public class ClusterFileStorageGuardian {

    /** 部署形态：cluster 时才需要共享文件后端。 */
    private final String clusterMode;
    /** 文件存储配置：校验 backend 是否为 s3/cos。 */
    private final FileStorageProperties fileStorage;

    /** 纯函数校验用（单测直接调 check），Spring 注入走两参构造器。 */
    public ClusterFileStorageGuardian() {
        this(null, null);
    }

    /** Spring 注入构造器：接收部署形态与文件存储配置。 */
    @Autowired
    public ClusterFileStorageGuardian(
            @Value("${yunxi.cluster.mode:standalone}") String clusterMode,
            FileStorageProperties fileStorage) {
        this.clusterMode = clusterMode;
        this.fileStorage = fileStorage;
    }

    /** 上下文就绪后执行校验：无注入（纯函数单测）时跳过。 */
    @PostConstruct
    public void validate() {
        if (clusterMode == null || fileStorage == null) {
            return;
        }
        check(clusterMode, fileStorage);
    }

    /** 纯函数校验入口（便于单测覆盖各分支）。 */
    public void check(String mode, FileStorageProperties props) {
        if (!"cluster".equalsIgnoreCase(mode)) {
            return;
        }
        String backend = props.getBackend() == null ? "" : props.getBackend().trim();
        if ("s3".equalsIgnoreCase(backend) || "cos".equalsIgnoreCase(backend)) {
            return;
        }
        throw new IllegalStateException(
                "yunxi.cluster.mode=cluster requires yunxi.file-storage.backend=s3 or cos "
                        + "(shared object storage); got '" + backend + "'. "
                        + "Set YUNXI_FILE_STORAGE_BACKEND=s3|cos with bucket/credentials, "
                        + "or use yunxi.cluster.mode=standalone for local single-instance development.");
    }
}
