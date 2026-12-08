package io.yunxi.intelligence.muse.storage;

import io.agentscope.harness.agent.filesystem.model.FileData;
import io.agentscope.harness.agent.filesystem.remote.store.BaseStore;
import io.agentscope.harness.agent.filesystem.remote.store.StoreItem;
import io.yunxi.runtime.tenant.TenantContext;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * 基于框架 {@link BaseStore} 的技能正文存储：与 {@code RemoteFilesystem} 共用同一份共享存储与协议。
 *
 * <p><strong>统一存储后端</strong>：本类基于框架 {@link BaseStore} 接口实现，不直连具体对象存储 SDK。
 * 底层可以是 {@code S3BaseStore}（华为 OBS/RustFS/MinIO）、框架 {@code CosBaseStore}（腾讯 COS）、
 * {@code OssBaseStore}（阿里 OSS）中的任意一个——由统一装配提供同一个 BaseStore bean。
 * 所有文件相关功能（Agent 运行时文件系统 + MUSE 技能正文）因此共用一处配置、一套存储协议。
 *
 * <p>存储布局刻意与 {@code RemoteFilesystem.write} 一致：namespace = [tenantId]，
 * key = {@code <skillName>/SKILL.md}，value = {@link FileData} 序列化后的 Map。
 * 这样技能正文与 Agent 工作区文件可在同一对象存储桶中共存、互不干扰。
 */
public class BaseStoreSkillContentStore implements SkillContentStore {

    /** 无租户时的 namespace 兜底段。 */
    private static final String DEFAULT_TENANT = "default";
    /** 技能正文固定文件名。 */
    private static final String SKILL_FILE = "SKILL.md";
    /** FileData map 的字段名（直读 RemoteFilesystem.fileDataToStoreValue 确认，下划线命名）。 */
    /** FileData map 中技能正文的字段名。 */
    private static final String FIELD_CONTENT = "content";
    /** FileData map 中正文编码的字段名。 */
    private static final String FIELD_ENCODING = "encoding";
    /** FileData map 中创建时间的字段名。 */
    private static final String FIELD_CREATED = "created_at";
    /** FileData map 中最后修改时间的字段名。 */
    private static final String FIELD_MODIFIED = "modified_at";

    /** 共享存储后端（由统一装配注入）。 */
    private final BaseStore store;

    /** 构造存储实现，注入共享 BaseStore。 */
    public BaseStoreSkillContentStore(BaseStore store) {
        this.store = store;
    }

    /** 从共享存储读取技能正文；不存在返回 null，编码非 utf-8 时抛错（不静默降级）。 */
    @Override
    public String fetch(String skillName, String skillDir) {
        StoreItem item = store.get(namespace(), objectKey(skillName));
        if (item == null) {
            return null;
        }
        Object content = item.value().get(FIELD_CONTENT);
        Object encoding = item.value().get(FIELD_ENCODING);
        if (content == null) {
            return null;
        }
        if (encoding != null && !"utf-8".equalsIgnoreCase(encoding.toString())) {
            throw new IllegalStateException("技能正文编码非 utf-8: " + encoding);
        }
        return content.toString();
    }

    /** 覆盖式写技能正文到共享存储（与 RemoteFilesystem.uploadFiles 同语义，last-write-wins）。 */
    @Override
    public void publish(String skillName, String skillDir, String content) {
        String now = Instant.now().toString();
        Map<String, Object> value = Map.of(
                FIELD_CONTENT, content,
                FIELD_ENCODING, "utf-8",
                FIELD_CREATED, now,
                FIELD_MODIFIED, now);
        store.put(namespace(), objectKey(skillName), value);
    }

    /** namespace：租户维度隔离，key 段做路径清洗。 */
    private static List<String> namespace() {
        String tenant = TenantContext.current();
        return List.of(tenant == null || tenant.isBlank() ? DEFAULT_TENANT : sanitize(tenant));
    }

    /** 对象键：skills/&lt;清洗后的技能名&gt;/SKILL.md。 */
    private static String objectKey(String skillName) {
        return "skills/" + sanitize(skillName) + "/" + SKILL_FILE;
    }

    /** 路径清洗：非字母数字/点/下划线/连字符的字符替换为下划线，防止路径穿越。 */
    private static String sanitize(String segment) {
        return segment.replaceAll("[^A-Za-z0-9._-]", "_");
    }
}
