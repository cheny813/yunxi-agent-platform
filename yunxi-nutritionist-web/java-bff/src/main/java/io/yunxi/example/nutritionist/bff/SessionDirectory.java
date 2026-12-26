package io.yunxi.example.nutritionist.bff;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 按应用与终端用户隔离的会话目录，仅保存编号、标题和时间，不保存会话正文。
 */
@Component
public class SessionDirectory {

    private static final Logger log = LoggerFactory.getLogger(SessionDirectory.class);
    private static final TypeReference<Map<String, Map<String, SessionEntry>>> STORE_TYPE =
            new TypeReference<>() {
            };

    private final ObjectMapper objectMapper;
    private final String storePath;
    private final Map<String, Map<String, SessionEntry>> scopes = new ConcurrentHashMap<>();

    public SessionDirectory(ObjectMapper objectMapper, BffProperties properties) {
        this.objectMapper = objectMapper;
        this.storePath = properties.getSessionStorePath();
        load();
    }

    /**
     * 新建或更新一条会话目录记录，原子返回写入后的条目与「是否新建」标记；
     * 调用方据此回写 201/200，无需在写入后再 list 一次判定存在性。
     *
     * @param appId     应用标识
     * @param userId    终端用户标识
     * @param sessionId 平台会话编号
     * @param title     会话标题
     * @return 写入结果；sessionId 空白时返回 created=false 且 entry 为 null
     */
    public synchronized UpsertResult upsert(String appId, String userId, String sessionId, String title) {
        if (sessionId == null || sessionId.isBlank()) {
            return new UpsertResult(null, false);
        }
        Map<String, SessionEntry> sessions = scopes.computeIfAbsent(scope(appId, userId), key -> new LinkedHashMap<>());
        SessionEntry existing = sessions.get(sessionId);
        String now = Instant.now().toString();
        SessionEntry entry = new SessionEntry(
                sessionId,
                title == null ? "" : title,
                existing == null ? now : existing.createdAt(),
                now);
        sessions.put(sessionId, entry);
        persist();
        return new UpsertResult(entry, existing == null);
    }

    /** upsert 的原子返回值：写入后的条目与是否新建标记。 */
    public record UpsertResult(SessionEntry entry, boolean created) {
    }

    /**
     * 列出指定应用与终端用户的会话，按更新时间倒序。
     *
     * <p>与 {@link #upsert} / {@link #delete} 共用实例监视器互斥：内层表是普通
     * LinkedHashMap，迭代必须在写入互斥下进行，否则并发写入期间迭代会抛
     * ConcurrentModificationException 或读到脏结构。</p>
     *
     * @param appId  应用标识
     * @param userId 终端用户标识
     * @return 会话目录列表
     */
    public synchronized List<SessionEntry> list(String appId, String userId) {
        Map<String, SessionEntry> sessions = scopes.getOrDefault(scope(appId, userId), Map.of());
        return sessions.values().stream()
                .sorted(Comparator.comparing(SessionEntry::updatedAt).reversed())
                .toList();
    }

    /**
     * 删除指定应用与终端用户下的一条会话目录记录。
     *
     * @param appId     应用标识
     * @param userId    终端用户标识
     * @param sessionId 平台会话编号
     * @return 是否确实删除了一条记录
     */
    public synchronized boolean delete(String appId, String userId, String sessionId) {
        Map<String, SessionEntry> sessions = scopes.get(scope(appId, userId));
        if (sessions == null || sessions.remove(sessionId) == null) {
            return false;
        }
        if (sessions.isEmpty()) {
            scopes.remove(scope(appId, userId));
        }
        persist();
        return true;
    }

    private String scope(String appId, String userId) {
        return appId + "\u0000" + userId;
    }

    private void load() {
        if (storePath == null || storePath.isBlank()) {
            return;
        }
        Path path = Path.of(storePath);
        if (!Files.isRegularFile(path)) {
            return;
        }
        try {
            Map<String, Map<String, SessionEntry>> loaded = objectMapper.readValue(path.toFile(), STORE_TYPE);
            scopes.putAll(loaded);
        } catch (JacksonException e) {
            log.warn("Unable to load session directory from configured path: {}", e.getMessage());
        }
    }

    /** 把内存会话目录写入配置路径，未配置路径时只保留在进程内。 */
    private void persist() {
        if (storePath == null || storePath.isBlank()) {
            return;
        }
        Path path = Path.of(storePath);
        try {
            if (path.getParent() != null) {
                Files.createDirectories(path.getParent());
            }
            objectMapper.writerWithDefaultPrettyPrinter().writeValue(path.toFile(), scopes);
        } catch (IOException | JacksonException e) {
            log.warn("Unable to persist session directory: {}", e.getMessage());
        }
    }

    /**
     * 会话目录条目。
     *
     * @param id        平台会话编号
     * @param title     会话标题
     * @param createdAt 创建时间
     * @param updatedAt 更新时间
     */
    public record SessionEntry(String id, String title, String createdAt, String updatedAt) {

        /**
         * 供 JSON 反序列化使用的构造器。
         */
        public SessionEntry {
            if (title == null) {
                title = "";
            }
        }
    }
}
