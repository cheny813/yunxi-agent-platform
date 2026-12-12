package io.yunxi.intelligence.muse.storage;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.harness.agent.filesystem.remote.store.BaseStore;
import io.agentscope.harness.agent.filesystem.remote.store.StoreItem;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Object;

/**
 * S3 兼容对象存储的 {@link BaseStore} 实现：华为 OBS / RustFS / MinIO / 腾讯 COS（S3 协议）共用。
 *
 * <p><strong>为什么需要这个类</strong>：框架原生提供 {@code CosBaseStore}/{@code OssBaseStore}，
 * 但缺 S3 通用实现。本类严格照 {@code CosBaseStore} 的对象布局协议实现——data 对象存 JSON、
 * version 对象存递增版本号、{@link #putIfVersion} 做 CAS——因此可与框架 {@code RemoteFilesystem}
 * 无缝对接，也可与 Cos/Oss 实现互换，不另起一套存储协议。
 *
 * <p><strong>单一真相</strong>：所有文件相关功能（Agent 运行时 RemoteFilesystem、MUSE 技能正文
 * SkillContentStore）共用同一个 BaseStore bean 和同一处配置，避免"框架一套 + 自写一套"的分叉。
 *
 * <p>对象布局：{@code <keyPrefix><namespace...>/<key>.json}（数据）与同名 {@code .version}（版本）。
 * namespace 各段由调用方传入（MUSE 侧含 tenantId），天然多租户隔离。
 */
public class S3BaseStore implements BaseStore {

    /** 数据对象后缀。 */
    private static final String JSON_SUFFIX = ".json";
    /** 版本对象后缀。 */
    private static final String VERSION_SUFFIX = ".version";
    /** 默认 key 前缀。 */
    private static final String DEFAULT_KEY_PREFIX = "yunxi/store/";

    /** 外部注入的 S3 客户端（endpoint/凭证由配置决定）。 */
    private final S3Client s3Client;
    /** 桶名。 */
    private final String bucketName;
    /** key 前缀，构造期归一化。 */
    private final String keyPrefix;
    /** JSON 编解码器（与项目其余 JSON 行为一致）。 */
    private final ObjectMapper mapper;

    /** 构造存储：keyPrefix 为空时用默认值并归一化，mapper 为空时新建 ObjectMapper。 */
    public S3BaseStore(S3Client s3Client, String bucketName, String keyPrefix, ObjectMapper mapper) {
        this.s3Client = Objects.requireNonNull(s3Client, "s3Client must not be null");
        if (bucketName == null || bucketName.isBlank()) {
            throw new IllegalArgumentException("bucketName must not be blank");
        }
        this.bucketName = bucketName;
        this.keyPrefix = normalizePrefix(keyPrefix);
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
    }

    /**
     * 读取条目：data 对象 JSON 反序列化为 value，version 对象读出版本号；不存在返回 null。
     */
    @Override
    public StoreItem get(List<String> namespace, String key) {
        String dataKey = dataObjectKey(namespace, key);
        String json = getString(dataKey);
        if (json == null) {
            return null;
        }
        try {
            Map<String, Object> value = mapper.readValue(json, new TypeReference<>() { });
            return new StoreItem(key, value, readVersion(versionObjectKey(namespace, key)));
        } catch (JsonProcessingException e) {
            throw new RuntimeException("Failed to decode S3 item: " + key, e);
        }
    }

    /**
     * 写入条目：先写 data 再递增 version（与 CosBaseStore 同协议，last-write-wins）。
     */
    @Override
    public void put(List<String> namespace, String key, Map<String, Object> value) {
        try {
            putString(dataObjectKey(namespace, key), mapper.writeValueAsString(value));
            String versionKey = versionObjectKey(namespace, key);
            putString(versionKey, String.valueOf(readVersion(versionKey) + 1));
        } catch (JsonProcessingException e) {
            throw new RuntimeException("Failed to encode S3 item: " + key, e);
        }
    }

    /**
     * CAS 写入：仅当当前版本等于 expectedVersion 时写入并递增，否则返回 false。
     * 注意：对象存储无原子 CAS，此为.read-compare-write 的尽力实现；强一致场景应依赖上层单写者闸门。
     */
    @Override
    public boolean putIfVersion(
            List<String> namespace, String key, Map<String, Object> value, long expectedVersion) {
        String versionKey = versionObjectKey(namespace, key);
        if (readVersion(versionKey) != expectedVersion) {
            return false;
        }
        try {
            putString(dataObjectKey(namespace, key), mapper.writeValueAsString(value));
            putString(versionKey, String.valueOf(expectedVersion + 1));
            return true;
        } catch (JsonProcessingException e) {
            throw new RuntimeException("Failed to encode S3 item: " + key, e);
        }
    }

    /**
     * 列举命名空间下条目并按 offset/limit 分页返回。
     *
     * <p>性能优化（2026-11-30）：不再全量列举所有 key 后本地切片。改为两阶段——
     * ① 用 {@code start-after} 服务端跳过 offset 个 data key（只列 key，不读对象内容）；
     * ② 从 offset 位置只拉 limit 个 key 并逐个读内容。复杂度从 O(全量 key) 降为 O(offset+limit)。
     *
     * <p>限制：本分页依赖 S3 通用桶的 UTF-8 key 字典序（AWS 官方文档保证）。目录桶（directory bucket）
     * 不保证排序，在本实现下 offset 语义可能偏移——生产须使用通用桶（MinIO/OBS/COS 均满足）。
     * {@link Collections#sort} 仅对当前页内排序，作用是防御单页乱序，不保证跨页全局序。
     */
    @Override
    public List<StoreItem> search(List<String> namespace, int limit, int offset) {
        String prefix = namespacePrefix(namespace);
        List<String> dataKeys = listDataKeys(prefix, offset, limit);
        List<StoreItem> items = new ArrayList<>();

        for (String dataKey : dataKeys) {
            // 直接用完整对象 key 读取：不能再经 get(namespace, itemKey) 重拼，
            // 那会把 namespace 段重复拼接（前缀列举时已包含 namespace），导致永远读不到。
            String json = getString(dataKey);
            if (json == null) {
                continue;
            }
            try {
                Map<String, Object> value = mapper.readValue(json, new TypeReference<>() { });
                String itemKey = dataKey.substring(prefix.length(), dataKey.length() - JSON_SUFFIX.length());
                String versionKey = versionObjectKeyFromDataKey(dataKey);
                items.add(new StoreItem(itemKey, value, readVersion(versionKey)));
            } catch (JsonProcessingException e) {
                throw new RuntimeException("Failed to decode S3 item: " + dataKey, e);
            }
        }
        return items;
    }

    /**
     * 两阶段列举目标 data key：先跳 offset，再取 limit。只列 key 不读内容。
     * version 对象与 data 对象混在同一前缀下，故需过滤 {@code .json} 且排除 {@code .version}。
     */
    private List<String> listDataKeys(String prefix, int offset, int limit) {
        if (limit <= 0) {
            return List.of();
        }
        int skipped = 0;
        String startAfter = null;
        // 阶段①：跳过 offset 个 data key（服务端分页，单页上限 1000）。
        // data 与 version 对象在同前缀下交替出现，故每页用满 1000 而非 offset-skipped，
        // 避免 version 对象占位导致跳不足。
        while (skipped < offset) {
            ListObjectsV2Request.Builder req = ListObjectsV2Request.builder()
                    .bucket(bucketName)
                    .prefix(prefix)
                    .maxKeys(1000);
            if (startAfter != null) {
                req.startAfter(startAfter);
            }
            ListObjectsV2Response response = s3Client.listObjectsV2(req.build());
            List<S3Object> objects = response.contents();
            if (objects.isEmpty()) {
                return List.of();
            }
            for (S3Object object : objects) {
                String k = object.key();
                if (k.endsWith(JSON_SUFFIX) && !k.endsWith(VERSION_SUFFIX)) {
                    skipped++;
                }
                startAfter = k;
                if (skipped >= offset) {
                    break;
                }
            }
            if (!response.isTruncated()) {
                return List.of();
            }
        }
        // 阶段②：从当前位置拉 limit 个 data key（可能跨多页）。
        List<String> out = new ArrayList<>();
        while (out.size() < limit) {
            int want = Math.min(1000, limit - out.size());
            ListObjectsV2Request.Builder req = ListObjectsV2Request.builder()
                    .bucket(bucketName)
                    .prefix(prefix)
                    .maxKeys(want);
            if (startAfter != null) {
                req.startAfter(startAfter);
            }
            ListObjectsV2Response response = s3Client.listObjectsV2(req.build());
            List<S3Object> objects = response.contents();
            if (objects.isEmpty()) {
                break;
            }
            for (S3Object object : objects) {
                String k = object.key();
                startAfter = k;
                if (k.endsWith(JSON_SUFFIX) && !k.endsWith(VERSION_SUFFIX)) {
                    out.add(k);
                    if (out.size() >= limit) {
                        break;
                    }
                }
            }
            if (!response.isTruncated()) {
                break;
            }
        }
        Collections.sort(out);
        return out;
    }

    /** 删除条目：data 与 version 对象一并删除。 */
    @Override
    public void delete(List<String> namespace, String key) {
        s3Client.deleteObject(b -> b.bucket(bucketName).key(dataObjectKey(namespace, key)));
        s3Client.deleteObject(b -> b.bucket(bucketName).key(versionObjectKey(namespace, key)));
    }

    /** S3 对象存储天然支持跨节点共享，日志存储原子性由上层单写者闸门保证。 */
    @Override
    public boolean supportsAtomicJournalStorage() {
        return false;
    }

    /** 数据对象 key：namespace 前缀 + 去前导斜杠的 key + .json。 */
    private String dataObjectKey(List<String> namespace, String key) {
        return namespacePrefix(namespace) + stripLeadingSlashes(key) + JSON_SUFFIX;
    }

    /** 版本对象 key：namespace 前缀 + 去前导斜杠的 key + .version。 */
    private String versionObjectKey(List<String> namespace, String key) {
        return namespacePrefix(namespace) + stripLeadingSlashes(key) + VERSION_SUFFIX;
    }

    /** 由 data 对象 key 推导对应 version 对象 key（去掉 .json 加 .version）。 */
    private static String versionObjectKeyFromDataKey(String dataKey) {
        return dataKey.substring(0, dataKey.length() - JSON_SUFFIX.length()) + VERSION_SUFFIX;
    }

    /** 拼接 namespace 前缀：keyPrefix + 各 namespace 段 + "/"；namespace 可为 null。 */
    private String namespacePrefix(List<String> namespace) {
        StringBuilder sb = new StringBuilder(keyPrefix);
        if (namespace != null) {
            for (String component : namespace) {
                sb.append(component).append('/');
            }
        }
        return sb.toString();
    }

    /** 去掉字符串开头的所有斜杠；null 或空串原样返回。 */
    private static String stripLeadingSlashes(String s) {
        if (s == null || s.isEmpty()) {
            return s;
        }
        int i = 0;
        while (i < s.length() && s.charAt(i) == '/') {
            i++;
        }
        return i == 0 ? s : s.substring(i);
    }

    /** 归一化 key 前缀：空时用默认值，非空时确保以 "/" 结尾。 */
    private static String normalizePrefix(String prefix) {
        if (prefix == null || prefix.isBlank()) {
            return DEFAULT_KEY_PREFIX;
        }
        return prefix.endsWith("/") ? prefix : prefix + "/";
    }

    /** 读取版本号：对象不存在或内容非数字时返回 0。 */
    private long readVersion(String versionKey) {
        String content = getString(versionKey);
        if (content == null) {
            return 0L;
        }
        try {
            return Long.parseLong(content.trim());
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    /** 以 UTF-8 字节写对象（覆盖式）。 */
    private void putString(String objectKey, String content) {
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        s3Client.putObject(
                PutObjectRequest.builder().bucket(bucketName).key(objectKey).build(),
                RequestBody.fromBytes(bytes));
    }

    /** 读取对象为 UTF-8 字符串；对象不存在（NoSuchKey）时返回 null。 */
    private String getString(String objectKey) {
        try {
            return s3Client.getObjectAsBytes(
                    GetObjectRequest.builder().bucket(bucketName).key(objectKey).build())
                    .asUtf8String();
        } catch (NoSuchKeyException e) {
            return null;
        }
    }
}
