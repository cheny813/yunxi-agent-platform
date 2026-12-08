package io.yunxi.app.storage;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 文件存储<strong>唯一</strong>配置（{@code yunxi.file-storage.*}）。
 *
 * <p>所有涉及文件的共享功能——Agent 工作区 / MEMORY.md / RAG 分块 / MUSE 技能正文 / BuiltinSkillLoader
 * 测试脚本物化——都由这一个开关决定后端，杜绝"每个功能各配一套、用户漏配踩坑"：
 * <ul>
 *   <li>{@code local}（默认）：进程内 {@code InMemoryStore}，仅开发/单实例验证；</li>
 *   <li>{@code s3}：S3 兼容对象存储（华为 OBS / RustFS / MinIO）；</li>
 *   <li>{@code cos}：腾讯 COS（S3 兼容端点，复用 s3 实现）。</li>
 * </ul>
 *
 * <p>生产集群必须显式配 s3/cos 并给出 bucket/凭证（环境变量注入，源码零明文）；
 * 会话状态、锁、计数仍走 Redis，与文件存储职责分离。
 */
@ConfigurationProperties(prefix = "yunxi.file-storage")
public class FileStorageProperties {

    /** 后端：local（默认，开发）/ s3 / cos。 */
    private String backend = "local";
    /** 对象存储桶名（s3/cos 必填）。 */
    private String bucket = "";
    /** 对象 key 前缀。 */
    private String keyPrefix = "yunxi/files/";
    /** S3 兼容 endpoint（OBS/RustFS/MinIO/COS 自定义端点；AWS 可留空）。 */
    private String endpoint = "";
    /** 区域（自定义端点可填固定值如 us-east-1）。 */
    private String region = "us-east-1";
    /** access key（外部占位注入）。 */
    private String accessKey = "";
    /** secret key（外部占位注入）。 */
    private String secretKey = "";

    /** 返回存储后端名（local / s3 / cos）。 */
    public String getBackend() {
        return backend;
    }

    /** 设置存储后端名。 */
    public void setBackend(String backend) {
        this.backend = backend;
    }

    /** 返回对象存储桶名。 */
    public String getBucket() {
        return bucket;
    }

    /** 设置对象存储桶名。 */
    public void setBucket(String bucket) {
        this.bucket = bucket;
    }

    /** 返回对象 key 前缀。 */
    public String getKeyPrefix() {
        return keyPrefix;
    }

    /** 设置对象 key 前缀。 */
    public void setKeyPrefix(String keyPrefix) {
        this.keyPrefix = keyPrefix;
    }

    /** 返回 S3 兼容端点。 */
    public String getEndpoint() {
        return endpoint;
    }

    /** 设置 S3 兼容端点。 */
    public void setEndpoint(String endpoint) {
        this.endpoint = endpoint;
    }

    /** 返回区域。 */
    public String getRegion() {
        return region;
    }

    /** 设置区域。 */
    public void setRegion(String region) {
        this.region = region;
    }

    /** 返回 access key。 */
    public String getAccessKey() {
        return accessKey;
    }

    /** 设置 access key。 */
    public void setAccessKey(String accessKey) {
        this.accessKey = accessKey;
    }

    /** 返回 secret key。 */
    public String getSecretKey() {
        return secretKey;
    }

    /** 设置 secret key。 */
    public void setSecretKey(String secretKey) {
        this.secretKey = secretKey;
    }
}
