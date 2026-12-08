package io.yunxi.runtime.rag;

import io.agentscope.harness.agent.filesystem.remote.store.BaseStore;
import io.agentscope.harness.agent.filesystem.remote.store.StoreItem;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * RAG 文档分块存储：后端基于框架共享存储抽象 {@link BaseStore}（与长期记忆 MEMORY.md 同源）。
 *
 * <p>本实现以 {@code BaseStore} 为唯一后端，分布式部署走框架 Redis 实现，单机走内存实现，
 * 共用同一存储抽象，不引入第二份分块存储真相源。</p>
 *
 * <p><strong>多租户物理隔离</strong>：namespace = {@code ["yunxi-rag", tenant, collection]}，tenant 纳入存储层级，
 * 检索只扫本租户 namespace——不做"混存 + 内存按 tenant 字段过滤"（那会留下越权面）。
 *
 * <p>检索为轻量「关键词命中率 × 时间衰减」融合打分。</p>
 */
@Component
@ConditionalOnProperty(name = "yunxi.rag.enabled", havingValue = "true", matchIfMissing = true)
@ConditionalOnBean(BaseStore.class)
@ConditionalOnMissingBean(DocumentChunkStore.class)
public class SharedStoreBackedDocumentChunkStore implements DocumentChunkStore {

    /** 分词正则：匹配字母数字下划线与中文汉字。 */
    private static final Pattern TOKEN = Pattern.compile("[\\w\\u4e00-\\u9fff]+");
    /** 时间衰减半衰期（小时）：24 小时前的相关性权重减半。 */
    private static final double HALF_LIFE_HOURS = 24.0;

    /** 框架共享存储，分块的唯一后端真相源。 */
    private final BaseStore store;

    /** 基于框架共享存储构造分块仓库。 */
    public SharedStoreBackedDocumentChunkStore(BaseStore store) {
        this.store = store;
    }

    /** 保存分块到租户隔离 namespace（key 为分块 id，value 为分块元数据）。 */
    @Override
    public void save(DocumentChunk chunk) {
        Map<String, Object> value = new java.util.HashMap<>();
        value.put("collection", chunk.collection());
        value.put("userId", chunk.userId());
        value.put("chunkId", chunk.chunkId());
        value.put("tenant", chunk.tenant());
        value.put("content", chunk.content());
        value.put("ttlDays", chunk.ttlDays());
        value.put("createdAt", chunk.createdAt().toEpochMilli());
        store.put(namespace(chunk.tenant(), chunk.collection()), chunk.id(), value);
    }

    /** 按分块 id 删除：扫全部分块 namespace 找到后从 value 读 tenant/collection 精确删除。 */
    @Override
    public void delete(String chunkId) {
        // 按前缀扫全部分块 namespace（管理操作，非租户数据检索），从 value 读 tenant/collection 精确删除。
        for (StoreItem item : store.search(List.of("yunxi-rag"), 0, Integer.MAX_VALUE)) {
            if (chunkId.equals(item.key())) {
                String collection = (String) item.value().get("collection");
                String tenant = (String) item.value().get("tenant");
                store.delete(namespace(tenant, collection), chunkId);
                return;
            }
        }
    }

    /** 枚举指定租户下的全部分块（物理隔离：只扫本租户 namespace）。 */
    @Override
    public List<DocumentChunk> findAll(String tenant) {
        List<DocumentChunk> result = new ArrayList<>();
        // 物理隔离：只扫本租户 namespace，不再全量扫描后内存过滤。
        for (StoreItem item : store.search(List.of("yunxi-rag", safeTenant(tenant)), 0, Integer.MAX_VALUE)) {
            DocumentChunk c = toChunk(item);
            if (Objects.equals(c.tenant(), tenant)) {
                result.add(c);
            }
        }
        return result;
    }

    /** 构造租户隔离 namespace。 */
    private static List<String> namespace(String tenant, String collection) {
        return List.of("yunxi-rag", safeTenant(tenant), collection);
    }

    /** 把 null/空白租户归一为 "default"（单实例/单租户回落）。 */
    private static String safeTenant(String tenant) {
        return tenant == null || tenant.isBlank() ? "default" : tenant;
    }

    /** 检索感知召回：按集合与用户过滤后做「关键词命中率 × 时间衰减」打分，取前 topK。 */
    @Override
    public List<DocumentChunk> findRelevant(String tenant, String collection, String userId, String query, int topK) {
        List<DocumentChunk> candidates = findAll(tenant).stream()
                .filter(c -> c.collection().equals(collection))
                .filter(c -> c.userId().equals(userId))
                .toList();
        Set<String> queryTokens = tokenize(query);
        List<Scored> scored = new ArrayList<>();
        for (DocumentChunk c : candidates) {
            double score = relevance(c, queryTokens);
            if (!queryTokens.isEmpty() && score <= 0.0) {
                continue;
            }
            scored.add(new Scored(c, score));
        }
        scored.sort(Comparator.comparingDouble((Scored s) -> s.score).reversed());
        int k = topK <= 0 ? scored.size() : Math.min(topK, scored.size());
        List<DocumentChunk> result = new ArrayList<>();
        for (int i = 0; i < k; i++) {
            result.add(scored.get(i).chunk);
        }
        return result;
    }

    /** 相关性打分：query 为空时纯时间衰减；否则按查询词命中率 × 时间衰减。 */
    private double relevance(DocumentChunk chunk, Set<String> queryTokens) {
        if (queryTokens.isEmpty()) {
            return timeDecay(chunk.createdAt());
        }
        Set<String> contentTokens = tokenize(chunk.content());
        int hit = 0;
        for (String t : queryTokens) {
            if (contentTokens.contains(t)) {
                hit++;
            }
        }
        if (hit == 0) {
            return 0.0;
        }
        double precision = (double) hit / queryTokens.size();
        return precision * timeDecay(chunk.createdAt());
    }

    /** 时间衰减：以 HALF_LIFE_HOURS 为半衰期的指数衰减，越旧权重越低。 */
    private double timeDecay(Instant createdAt) {
        double ageHours = Duration.between(createdAt, Instant.now()).toHours();
        return Math.pow(0.5, ageHours / HALF_LIFE_HOURS);
    }

    /** 按 TOKEN 正则分词并小写归一，返回词集合；空白文本返回空集合。 */
    private static Set<String> tokenize(String text) {
        Set<String> tokens = new HashSet<>();
        if (text == null || text.isBlank()) {
            return tokens;
        }
        java.util.regex.Matcher m = TOKEN.matcher(text.toLowerCase());
        while (m.find()) {
            tokens.add(m.group());
        }
        return tokens;
    }

    /** 把 StoreItem 的 value Map 还原为 DocumentChunk（embedding 为 null，向量另存）。 */
    private static DocumentChunk toChunk(StoreItem item) {
        Map<String, Object> v = item.value();
        return new DocumentChunk(
                (String) v.get("tenant"),
                item.key(),
                (String) v.get("collection"),
                (String) v.get("userId"),
                (String) v.get("chunkId"),
                (String) v.get("content"),
                null,
                Instant.ofEpochMilli(((Number) v.get("createdAt")).longValue()),
                ((Number) v.get("ttlDays")).intValue());
    }

    /** 打分中间结果：分块及其相关性得分。 */
    private static final class Scored {
        /** 被打分的分块。 */
        final DocumentChunk chunk;
        /** 该分块的相关性得分。 */
        final double score;

        /** 基于分块与得分构造打分结果。 */
        Scored(DocumentChunk chunk, double score) {
            this.chunk = chunk;
            this.score = score;
        }
    }
}
