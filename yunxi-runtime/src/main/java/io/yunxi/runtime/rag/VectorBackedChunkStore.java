package io.yunxi.runtime.rag;

import io.agentscope.harness.agent.filesystem.remote.store.BaseStore;
import io.agentscope.harness.agent.filesystem.remote.store.StoreItem;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * 向量检索驱动的 DocumentChunkStore 实现（仅向量模式）。
 *
 * <p>设计要点：
 * <ul>
 *   <li>正排内容以 {@link BaseStore} 为唯一真相源（命名空间 {@code ["yunxi-rag", tenant, collection]}，
 *       租户维度纳入存储层级做物理隔离），向量仅作为派生索引；</li>
 *   <li>写入时先嵌入文本再写向量索引（{@link VectorIndex}），并同步落 BaseStore；</li>
 *   <li>检索时先嵌入查询，走向量最近邻，再回查 BaseStore 还原内容；</li>
 *   <li>向量库不可用（Milvus 缺失/未启动）时，检索/写入将抛出明确异常，由上层工具返回友好提示（不静默降级到关键词）。</li>
 * </ul>
 *
 * 当 {@code yunxi.rag.enabled=true} 且依赖齐备时，本类作为主键 {@code DocumentChunkStore} Bean，
 * 取代关键词版的 {@link SharedStoreBackedDocumentChunkStore}。
 */
@Component
@Primary
@ConditionalOnProperty(name = "yunxi.rag.enabled", havingValue = "true", matchIfMissing = true)
@ConditionalOnBean({BaseStore.class, EmbeddingClient.class, VectorIndex.class})
public class VectorBackedChunkStore implements DocumentChunkStore {

    /** 日志器，记录向量写入 debug 信息。 */
    private static final Logger log = LoggerFactory.getLogger(VectorBackedChunkStore.class);
    /** 分块在 BaseStore 中的命名空间首级前缀。 */
    private static final List<String> NAMESPACE_PREFIX = List.of("yunxi-rag");

    /** 正排内容存储（唯一真相源）。 */
    private final BaseStore store;
    /** 文本嵌入客户端。 */
    private final EmbeddingClient embedding;
    /** 向量索引（派生索引，可由正排重建）。 */
    private final VectorIndex index;

    /** 基于正排存储、嵌入客户端与向量索引构造仓库。 */
    public VectorBackedChunkStore(BaseStore store,
                                  EmbeddingClient embedding,
                                  @Qualifier("vectorIndex") VectorIndex index) {
        this.store = store;
        this.embedding = embedding;
        this.index = index;
    }

    /** 保存：嵌入文本 → 写向量索引 → 正排内容落 BaseStore。 */
    @Override
    public void save(DocumentChunk chunk) {
        float[] vector = embedding.embed(chunk.content());
        index.upsert(chunk.id(), chunk.tenant(), chunk.collection(), chunk.userId(), vector);
        store.put(namespace(chunk.tenant(), chunk.collection()), chunk.id(),
                Map.of("json", chunk.toJson()));
        log.debug("[RAG] 向量写入 chunk={}, collection={}, user={}", chunk.id(), chunk.collection(), chunk.userId());
    }

    /** 检索：嵌入查询 → 向量最近邻取 id → 回查 BaseStore 还原内容并按 tenant 过滤。 */
    @Override
    public List<DocumentChunk> findRelevant(String tenant, String collection, String userId, String query, int topK) {
        float[] qv = embedding.embed(query);
        // 检索键纳入 tenant：多租户且 userId 撞车（如都走 anonymous）时，仅召回本租户分块，保证完整召回。
        List<String> ids = index.search(tenant, collection, userId, qv, topK);
        List<DocumentChunk> out = new ArrayList<>();
        for (String id : ids) {
            StoreItem item = store.get(namespace(tenant, collection), id);
            if (item != null) {
                DocumentChunk.fromJson((String) item.value().get("json"))
                        .filter(c -> Objects.equals(c.tenant(), tenant))
                        .ifPresent(out::add);
            }
        }
        return out;
    }

    /** 删除：先定位所在 namespace，再删向量索引与正排内容。 */
    @Override
    public void delete(String chunkId) {
        Optional<DocumentChunk> found = resolveChunk(chunkId);
        index.delete(chunkId);
        found.ifPresent(c -> store.delete(namespace(c.tenant(), c.collection()), chunkId));
    }

    /** 枚举指定租户下的全部分块（只列举本租户前缀，物理隔离）。 */
    @Override
    public List<DocumentChunk> findAll(String tenant) {
        List<DocumentChunk> out = new ArrayList<>();
        // 物理隔离：只列举本租户前缀，不再全量扫描后内存过滤。
        List<String> prefix = new ArrayList<>(NAMESPACE_PREFIX);
        prefix.add(tenant);
        for (StoreItem si : store.search(prefix, 0, Integer.MAX_VALUE)) {
            Object json = si.value().get("json");
            if (json instanceof String s) {
                DocumentChunk.fromJson(s).ifPresent(out::add);
            }
        }
        return out;
    }

    /** 按主键定位分块：BaseStore 无按主键反查命名空间能力，扫前缀全租户定位（主键含 tenant 不撞）。 */
    private Optional<DocumentChunk> resolveChunk(String chunkId) {
        // BaseStore 无按主键反查命名空间的能力，扫描 yunxi-rag 全租户定位（主键含 tenant，跨租户不撞）。
        for (StoreItem si : store.search(NAMESPACE_PREFIX, 0, Integer.MAX_VALUE)) {
            if (chunkId.equals(si.key())) {
                Object json = si.value().get("json");
                if (json instanceof String s) {
                    return DocumentChunk.fromJson(s);
                }
            }
        }
        return Optional.empty();
    }

    /** 构造租户隔离 namespace：["yunxi-rag", tenant, collection]。 */
    private List<String> namespace(String tenant, String collection) {
        List<String> ns = new ArrayList<>(NAMESPACE_PREFIX);
        ns.add(tenant);
        ns.add(collection);
        return ns;
    }
}
