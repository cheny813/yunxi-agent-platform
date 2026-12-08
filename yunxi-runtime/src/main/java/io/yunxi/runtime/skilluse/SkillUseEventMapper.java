package io.yunxi.runtime.skilluse;

import java.sql.Timestamp;
import java.util.Collection;
import java.util.List;
import org.apache.ibatis.annotations.Param;

/** 技能使用事件的 SQL 映射接口；SQL 全部在同名 mapper XML。 */
public interface SkillUseEventMapper {

    /** 记录一次技能使用事件。 */
    int insert(@Param("skill") String skill,
               @Param("tenantId") String tenantId,
               @Param("userId") String userId,
               @Param("eventType") String eventType,
               @Param("occurredAt") Timestamp occurredAt);

    /** 按技能名批量聚合统计（只返回有事件的技能）。 */
    List<SkillUsageRow> statsFor(@Param("skills") Collection<String> skills);
}
