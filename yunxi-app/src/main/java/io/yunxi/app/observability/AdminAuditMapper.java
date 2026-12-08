package io.yunxi.app.observability;

import io.yunxi.observability.AdminAuditQuery;
import java.util.List;
import org.apache.ibatis.annotations.Param;

/**
 * 管理审计落库 Mapper：SQL 全部在同名 XML
 * （{@code io/yunxi/app/observability/AdminAuditMapper.xml}）。
 * 表名由调用方传入并已白名单校验，禁止在此使用注解式 SQL。
 */
public interface AdminAuditMapper {

    /** 向指定审计表写入一条审计行；表名须经调用方白名单校验。 */
    int insert(@Param("table") String table, @Param("event") AdminAuditRow row);

    /** 按租户 + 可选条件分页查询；表名须经调用方白名单校验，tenantId 由查询对象强制非空。 */
    List<AdminAuditRow> query(@Param("table") String table, @Param("q") AdminAuditQuery query);
}
