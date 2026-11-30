package io.yunxi.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.harness.agent.filesystem.remote.store.BaseStore;
import io.agentscope.harness.agent.filesystem.remote.store.StoreItem;
import io.yunxi.intelligence.muse.storage.S3BaseStore;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

/**
 * 在真实 MinIO（S3 兼容）上验证统一文件存储后端 {@link S3BaseStore} 的端到端行为。
 *
 * <p>覆盖集群场景下文件共享的三个核心语义：
 * <ol>
 *   <li>跨实例可见：两个独立 S3BaseStore 实例读写同一份数据（模拟集群多副本）；</li>
 *   <li>租户物理隔离：namespace 含 tenant，不同租户同名 key 互不干扰；</li>
 *   <li>版本 CAS：putIfVersion 仅版本匹配时写入。</li>
 * </ol>
 *
 * <p>默认不运行。显式开启：</p>
 * <pre>
 *   mvn -o -pl yunxi-integration-test -am test -Dyunxi.s3.it=true \
 *       -Dtest=S3FileStorageE2eTest -Dsurefire.failIfNoSpecifiedTests=false
 * </pre>
 */
@EnabledIfSystemProperty(named = "yunxi.s3.it", matches = "true")
class S3FileStorageE2eTest {

    private static final String ENDPOINT = System.getProperty("S3_ENDPOINT", "http://127.0.0.1:9000");
    private static final String BUCKET = "yunxi-e2e-files";
    private static final String ACCESS_KEY = System.getProperty("S3_ACCESS_KEY", "minioadmin");
    private static final String SECRET_KEY = System.getProperty("S3_SECRET_KEY", "minioadmin");

    private S3Client s3Client;
    private BaseStore storeA;
    private BaseStore storeB;
    private final String testId = UUID.randomUUID().toString().substring(0, 8);

    @BeforeEach
    void setUp() {
        s3Client = S3Client.builder()
                .endpointOverride(URI.create(ENDPOINT))
                .region(Region.of("us-east-1"))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(ACCESS_KEY, SECRET_KEY)))
                .build();
        boolean exists = s3Client.listBuckets().buckets().stream()
                .anyMatch(b -> b.name().equals(BUCKET));
        if (!exists) {
            s3Client.createBucket(b -> b.bucket(BUCKET));
        }
        storeA = new S3BaseStore(s3Client, BUCKET, "yunxi/e2e/" + testId + "/", new ObjectMapper());
        storeB = new S3BaseStore(s3Client, BUCKET, "yunxi/e2e/" + testId + "/", new ObjectMapper());
    }

    @AfterEach
    void tearDown() {
        if (s3Client != null) {
            s3Client.close();
        }
    }

    @Test
    @DisplayName("跨实例可见：实例 A 写入，实例 B 立即读到同一份")
    void crossInstanceVisibility() {
        List<String> ns = List.of("yunxi-rag", "tenantA", "kb");
        String key = "chunk-1";
        storeA.put(ns, key, Map.of("content", "shared content", "tenant", "tenantA"));

        StoreItem fromB = storeB.get(ns, key);
        assertNotNull(fromB, "另一实例应能立即读到");
        assertEquals("shared content", fromB.value().get("content"));
        assertEquals(1L, fromB.version());

        // 更新后另一实例再次读取应为新值。
        storeB.put(ns, key, Map.of("content", "updated by B", "tenant", "tenantA"));
        assertEquals("updated by B", storeA.get(ns, key).value().get("content"));
    }

    @Test
    @DisplayName("租户物理隔离：不同 tenant namespace 下同名 key 互不干扰")
    void tenantNamespaceIsolation() {
        storeA.put(List.of("yunxi-rag", "tenantA", "kb"), "same-key", Map.of("content", "A"));
        storeA.put(List.of("yunxi-rag", "tenantB", "kb"), "same-key", Map.of("content", "B"));

        assertEquals("A", storeB.get(List.of("yunxi-rag", "tenantA", "kb"), "same-key").value().get("content"));
        assertEquals("B", storeB.get(List.of("yunxi-rag", "tenantB", "kb"), "same-key").value().get("content"));
        // search 签名是 (namespace, limit, offset)——注意 limit 在前。
        assertEquals(1, storeB.search(List.of("yunxi-rag", "tenantA"), 100, 0).size());
        assertEquals(1, storeB.search(List.of("yunxi-rag", "tenantB"), 100, 0).size());
    }

    @Test
    @DisplayName("putIfVersion CAS：版本匹配才写入")
    void conditionalWrite() {
        List<String> ns = List.of("yunxi-rag", "tenantA", "kb");
        storeA.put(ns, "cas-key", Map.of("content", "v0"));
        StoreItem current = storeB.get(ns, "cas-key");
        assertEquals(1L, current.version());

        assertFalse(storeB.putIfVersion(ns, "cas-key", Map.of("content", "wrong-version"), 99L),
                "过期版本应拒绝");
        assertEquals("v0", storeA.get(ns, "cas-key").value().get("content"));

        assertTrue(storeA.putIfVersion(ns, "cas-key", Map.of("content", "v1"), 1L),
                "正确版本应写入");
        assertEquals("v1", storeB.get(ns, "cas-key").value().get("content"));
        assertEquals(2L, storeB.get(ns, "cas-key").version());
    }

    @Test
    @DisplayName("大数据量分页：跨 continuation 边界 + offset 定位正确")
    void searchPagingAcrossThousandKeys() {
        List<String> ns = List.of("yunxi-rag", "paging-tenant", "kb");
        // 构造 >1000 个 key（跨 AWS 单页 1000 上限），串行 put 避免限流。
        for (int i = 0; i < 1005; i++) {
            storeA.put(ns, String.format("key-%04d", i), Map.of("content", "v" + i));
        }

        // offset=998 跨第 1000 边界取 10 条：应得到 key-0998..key-1004（共 7 条）。
        List<StoreItem> page = storeB.search(ns, 10, 998);
        assertEquals(7, page.size(), "跨 continuation 边界的分页条数应正确");
        assertEquals("key-0998", page.get(0).key());
        assertEquals("key-1004", page.get(page.size() - 1).key());

        // offset 超界返回空。
        assertTrue(storeB.search(ns, 10, 2000).isEmpty());
    }

    @Test
    @DisplayName("删除：data 与 version 对象一并删除，跨实例不可见")
    void deleteRemovesBothObjects() {
        List<String> ns = List.of("yunxi-rag", "tenantA", "kb");
        storeA.put(ns, "delete-key", Map.of("content", "to delete"));
        assertNotNull(storeB.get(ns, "delete-key"));

        storeB.delete(ns, "delete-key");
        assertNull(storeA.get(ns, "delete-key"));
    }
}
