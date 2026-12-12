package io.yunxi.app.schedule;

import io.yunxi.observability.ScheduledRunQuery;
import java.util.List;
import org.apache.ibatis.annotations.Param;

/**
 * 调度执行记录落库 Mapper：SQL 全部在同名 XML
 * （{@code io/yunxi/app/schedule/ScheduledRunMapper.xml}）。
 * 表名由调用方传入并已白名单校验，禁止在此使用注解式 SQL。
 */
public interface ScheduledRunMapper {

    /** 向指定调度执行记录表写入一行；表名须经调用方白名单校验。 */
    int insert(@Param("table") String table, @Param("run") ScheduledRunRow run);

    /** 按租户 + 可选条件分页查询；表名须经调用方白名单校验，tenantId 由查询对象强制非空。 */
    List<ScheduledRunRow> query(@Param("table") String table, @Param("q") ScheduledRunQuery query);

    /** 删除终态时间早于截止时刻的记录，分批执行（单批行数由 batchSize 指定）；表名须经调用方白名单校验。 */
    int purgeBefore(@Param("table") String table, @Param("cutoff") String cutoff,
            @Param("batchSize") int batchSize);
}
