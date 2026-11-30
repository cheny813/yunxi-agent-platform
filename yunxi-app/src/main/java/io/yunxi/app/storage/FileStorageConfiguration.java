package io.yunxi.app.storage;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.harness.agent.filesystem.remote.store.BaseStore;
import io.agentscope.harness.agent.filesystem.remote.store.InMemoryStore;
import io.yunxi.intelligence.muse.storage.BaseStoreSkillContentStore;
import io.yunxi.intelligence.muse.storage.LocalSkillContentStore;
import io.yunxi.intelligence.muse.storage.S3BaseStore;
import io.yunxi.intelligence.muse.storage.SkillContentStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;

import java.net.URI;

/**
 * 文件存储<strong>唯一装配平面</strong>：一个 {@link BaseStore} bean 供所有文件功能共用。
 *
 * <p>消费方全部从这同一个 bean 取，不再各配各的：
 * <ul>
 *   <li>Agent 工作区 / MEMORY.md / RAG 分块 → {@code RedisDistributedRuntimeConfig.baseStore}</li>
 *   <li>MUSE 技能正文 → {@link SkillContentStore}（{@link BaseStoreSkillContentStore}）</li>
 * </ul>
 *
 * <p>一处配置 {@code yunxi.file-storage.*} 决定后端；local 用框架 {@link InMemoryStore}，
 * s3/cos 用 {@link S3BaseStore}（华为 OBS / RustFS / MinIO / 腾讯 COS 的 S3 兼容端点）。
 * 会话状态/锁/计数仍走 Redis，与文件存储职责分离。
 */
@Configuration
@EnableConfigurationProperties(FileStorageProperties.class)
public class FileStorageConfiguration {

    /** 后端选择日志入口。 */
    private static final Logger log = LoggerFactory.getLogger(FileStorageConfiguration.class);

    /**
     * 唯一 BaseStore bean：local 用 InMemoryStore（开发/单实例），s3/cos 用 S3BaseStore。
     * 其他装配点不得再 new BaseStore——由本 bean 单一提供。
     */
    @Bean
    @org.springframework.context.annotation.Primary
    public BaseStore unifiedBaseStore(FileStorageProperties props, ObjectMapper mapper) {
        String backend = props.getBackend() == null ? "local" : props.getBackend().toLowerCase();
        log.info("[FileStorage] 统一文件存储后端: {}", backend);
        if ("s3".equals(backend) || "cos".equals(backend)) {
            if (props.getBucket() == null || props.getBucket().isBlank()) {
                throw new IllegalStateException("yunxi.file-storage.bucket 必填（backend=" + backend + "）");
            }
            return new S3BaseStore(buildS3Client(props), props.getBucket(), props.getKeyPrefix(), mapper);
        }
        // local 是开发默认；未识别的 backend 按 local 处理并告警，避免静默用错后端。
        if (!"local".equals(backend)) {
            log.warn("[FileStorage] 未识别的后端 {}，回退 local（仅开发用）", backend);
        }
        return new InMemoryStore();
    }

    /**
     * 技能正文存储：local 用本地磁盘实现（评估器读测试）；s3/cos 复用统一 BaseStore。
     * 统一由 {@code yunxi.file-storage.backend} 决定，不再有独立的 skill.storage 配置。
     */
    @Bean
    public SkillContentStore skillContentStore(
            FileStorageProperties props,
            BaseStore unifiedBaseStore) {
        String backend = props.getBackend() == null ? "local" : props.getBackend().toLowerCase();
        if ("s3".equals(backend) || "cos".equals(backend)) {
            return new BaseStoreSkillContentStore(unifiedBaseStore);
        }
        return new LocalSkillContentStore();
    }

    /** 构造 S3 兼容客户端：endpoint/region/凭证全部来自统一配置。 */
    private static S3Client buildS3Client(FileStorageProperties props) {
        S3ClientBuilder builder = S3Client.builder()
                .region(Region.of(props.getRegion()))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(props.getAccessKey(), props.getSecretKey())));
        if (props.getEndpoint() != null && !props.getEndpoint().isBlank()) {
            builder.endpointOverride(URI.create(props.getEndpoint()));
        }
        return builder.build();
    }
}
