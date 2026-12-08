package io.yunxi.runtime.rag;

import io.milvus.v2.client.ConnectConfig;
import io.milvus.v2.client.MilvusClientV2;
import io.milvus.v2.common.DataType;
import io.milvus.v2.common.IndexParam;
import io.milvus.v2.service.collection.request.CreateCollectionReq;
import io.milvus.v2.service.collection.request.HasCollectionReq;
import io.milvus.v2.service.collection.request.LoadCollectionReq;
import io.milvus.v2.service.vector.request.DeleteReq;
import io.milvus.v2.service.vector.request.SearchReq;
import io.milvus.v2.service.vector.request.UpsertReq;
import io.milvus.v2.service.vector.request.data.FloatVec;
import io.milvus.v2.service.vector.response.SearchResp;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.util.ArrayList;
import java.util.List;

/**
 * 基于 Milvus 的向量索引实现（{@link VectorIndex}）。
 *
 * <p>集合 schema：{@code chunk_id}(VarChar 主键) / {@code user_id}(VarChar) / {@code collection}(VarChar)
 * / {@code embedding}(FloatVector)。向量仅作派生索引，正排内容由 {@link BaseStore} 承载，
 * 因此本索引可随时由正排重建，不构成第二真相源。</p>
 *
 * <p>集合名 = {@code yunxi.rag.milvus.collection-prefix}（默认 {@code yunxi_rag}），多租户/多知识库通过
 * {@code collection} 字段过滤隔离。</p>
 */
@Component("vectorIndex")
@ConditionalOnProperty(name = "yunxi.rag.enabled", havingValue = "true", matchIfMissing = true)
@ConditionalOnBean(EmbeddingClient.class)
public class MilvusVectorIndex implements VectorIndex {

    /** 日志器，记录索引就绪、初始化失败与关闭异常。 */
    private static final Logger log = LoggerFactory.getLogger(MilvusVectorIndex.class);

    /** RAG 配置，提供 Milvus 连接与集合参数。 */
    private final RagProperties properties;
    /** Milvus 客户端，初始化失败时为 null。 */
    private MilvusClientV2 client;
    /** 实际使用的集合名。 */
    private String collectionName;
    /** 健康标志：true 表示 Milvus 已连接且集合就绪；false 时检索/写入抛明确异常。 */
    private volatile boolean healthy = false;

    /** 基于 RAG 配置构造向量索引。 */
    public MilvusVectorIndex(RagProperties properties) {
        this.properties = properties;
    }

    /** 初始化：连接 Milvus、确保集合与索引存在并加载；失败时标记不健康但不阻断启动。 */
    @PostConstruct
    public void init() {
        RagProperties.Milvus m = properties.getMilvus();
        collectionName = m.getCollectionPrefix();
        try {
            ConnectConfig connect = ConnectConfig.builder()
                    .uri("http://" + m.getHost() + ":" + m.getPort())
                    .username(m.getUsername())
                    .password(m.getPassword())
                    .dbName(m.getDatabase())
                    .build();
            client = new MilvusClientV2(connect);
            ensureCollection(m.getDimension());
            healthy = true;
            log.info("[RAG] Milvus 向量索引就绪: collection={}", collectionName);
        } catch (Exception e) {
            // 仅向量模式：Milvus 不可用时不可静默降级到关键词，但也不应拖垮整个平台启动。
            // 标记为不健康，检索/写入时抛出明确异常，由 rag_retrieve 工具返回友好提示。
            healthy = false;
            log.error("[RAG] Milvus 向量索引初始化失败（检索将不可用）: {}", e.getMessage());
        }
    }

    /** 向量索引是否健康可用；不可用时上层应给出友好提示而非静默降级。 */
    public boolean isHealthy() {
        return healthy;
    }

    /** 确保集合与向量索引存在并已加载；不存在则按 schema 创建（含 tenant 字段）。 */
    private void ensureCollection(int dimension) {
        boolean exists = client.hasCollection(HasCollectionReq.builder()
                .collectionName(collectionName)
                .build());
        if (!exists) {
            List<CreateCollectionReq.FieldSchema> fields = new ArrayList<>();
            fields.add(CreateCollectionReq.FieldSchema.builder()
                    .name("chunk_id").dataType(DataType.VarChar).isPrimaryKey(true).maxLength(64).build());
            fields.add(CreateCollectionReq.FieldSchema.builder()
                    .name("user_id").dataType(DataType.VarChar).maxLength(64).build());
            fields.add(CreateCollectionReq.FieldSchema.builder()
                    .name("collection").dataType(DataType.VarChar).maxLength(128).build());
            fields.add(CreateCollectionReq.FieldSchema.builder()
                    .name("tenant").dataType(DataType.VarChar).maxLength(64).build());
            fields.add(CreateCollectionReq.FieldSchema.builder()
                    .name("embedding").dataType(DataType.FloatVector).dimension(dimension).build());
            client.createCollection(CreateCollectionReq.builder()
                    .collectionName(collectionName)
                    .collectionSchema(CreateCollectionReq.CollectionSchema.builder()
                            .fieldSchemaList(fields)
                            .build())
                    .build());
            client.createIndex(io.milvus.v2.service.index.request.CreateIndexReq.builder()
                    .collectionName(collectionName)
                    .indexParams(List.of(IndexParam.builder()
                            .fieldName("embedding")
                            .indexType(IndexParam.IndexType.AUTOINDEX)
                            .metricType(IndexParam.MetricType.COSINE)
                            .build()))
                    .build());
        }
        client.loadCollection(LoadCollectionReq.builder().collectionName(collectionName).build());
    }

    /** 写入/覆盖一条向量记录（含 tenant/collection/user_id 过滤字段）。 */
    @Override
    public void upsert(String id, String tenant, String collection, String userId, float[] vector) {
        ensureHealthy();
        List<io.milvus.v2.service.vector.request.data.BaseVector> dataVector = new ArrayList<>();
        dataVector.add(new FloatVec(vector));
        com.google.gson.JsonObject row = new com.google.gson.JsonObject();
        row.addProperty("chunk_id", id);
        row.addProperty("user_id", userId);
        row.addProperty("collection", collection);
        row.addProperty("tenant", tenant);
        row.add("embedding", floatArrayToGson(vector));
        client.upsert(UpsertReq.builder()
                .collectionName(collectionName)
                .data(List.of(row))
                .build());
    }

    /** 按 tenant/collection/user_id 过滤做余弦最近邻检索，返回 chunk id（按相似度降序）。 */
    @Override
    public List<String> search(String tenant, String collection, String userId, float[] query, int topK) {
        ensureHealthy();
        List<io.milvus.v2.service.vector.request.data.BaseVector> q = new ArrayList<>();
        q.add(new FloatVec(query));
        String filter = "tenant == \"" + tenant + "\" && collection == \"" + collection
                + "\" && user_id == \"" + userId + "\"";
        SearchResp resp = client.search(SearchReq.builder()
                .collectionName(collectionName)
                .data(q)
                .filter(filter)
                .limit(topK)
                .outputFields(List.of("chunk_id"))
                .build());
        List<String> ids = new ArrayList<>();
        for (List<SearchResp.SearchResult> group : resp.getSearchResults()) {
            for (SearchResp.SearchResult r : group) {
                Object idObj = r.getId();
                if (idObj != null) {
                    ids.add(String.valueOf(idObj));
                }
            }
        }
        return ids;
    }

    /** 按主键删除一条向量记录。 */
    @Override
    public void delete(String id) {
        ensureHealthy();
        client.delete(DeleteReq.builder()
                .collectionName(collectionName)
                .ids(List.of(id))
                .build());
    }

    /** 容器销毁时关闭 Milvus 客户端（20 秒超时）；关闭异常只记 WARN。 */
    @PreDestroy
    public void close() {
        if (client != null) {
            try {
                client.close(20000);
            } catch (Exception e) {
                log.warn("[RAG] Milvus 客户端关闭异常", e);
            }
        }
    }

    /** 写操作前置校验：索引不健康时抛明确异常（不静默降级）。 */
    private void ensureHealthy() {
        if (!healthy || client == null) {
            throw new IllegalStateException(
                    "RAG 向量索引当前不可用（Milvus 未连接或初始化失败），请检查 yunxi.rag.milvus.* 配置与 Milvus 服务可达性。");
        }
    }

    /** 把 float 数组转为 Gson JsonArray（Milvus 请求体所需形态）。 */
    private com.google.gson.JsonArray floatArrayToGson(float[] v) {
        com.google.gson.JsonArray arr = new com.google.gson.JsonArray();
        for (float f : v) {
            arr.add(f);
        }
        return arr;
    }
}
