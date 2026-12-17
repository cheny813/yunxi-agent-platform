package io.yunxi.app.identity;

import io.yunxi.definition.CallIdentityObservation;
import io.yunxi.definition.OrgDirectory;
import java.util.List;
import org.apache.ibatis.annotations.Param;

/**
 * 身份观测与机构目录 Mapper：SQL 全部在同名 XML，Java 侧只留方法签名 + {@link Param}。
 */
public interface IdentityCatalogMapper {

    /** upsert 观测行：唯一键冲突时只更新 last_seen_at 与自报展示名。 */
    void upsertObservation(@Param("table") String table,
            @Param("row") CallIdentityObservation row);

    /** 列出租户下全部观测行（去重结果由唯一键保证）。 */
    List<CallIdentityObservation> listObservations(@Param("table") String table,
            @Param("tenantId") String tenantId);

    /** 机构候选：按租户 + 可选 app + 模糊 q 去重。 */
    List<String> listOrgCandidates(@Param("table") String table, @Param("tenantId") String tenantId,
            @Param("appId") String appId, @Param("q") String q);

    /** 用户候选：按租户 + 可选 app/org + 模糊 q 去重。 */
    List<String> listUserCandidates(@Param("table") String table, @Param("tenantId") String tenantId,
            @Param("appId") String appId, @Param("orgId") String orgId, @Param("q") String q);

    /** 写入或覆盖目录条目。 */
    void upsertOrg(@Param("table") String table, @Param("row") OrgDirectory row);

    /** 列出租户下全部目录条目（按层级深度 + orgId 排序由 SQL 保证）。 */
    List<OrgDirectory> listOrgs(@Param("table") String table, @Param("tenantId") String tenantId);

    /** 读取单条目录条目。 */
    OrgDirectory getOrg(@Param("table") String table, @Param("tenantId") String tenantId,
            @Param("orgId") String orgId);

    /** 删除单条目录条目。 */
    int deleteOrg(@Param("table") String table, @Param("tenantId") String tenantId,
            @Param("orgId") String orgId);
}
