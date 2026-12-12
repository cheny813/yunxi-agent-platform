package io.yunxi.app.observability;

import io.yunxi.observability.TraceQuery;
import java.util.List;
import org.apache.ibatis.annotations.Param;

/**
 * 轨迹落库 Mapper：SQL 全部在同名 XML
 * （{@code io/yunxi/app/observability/TraceStoreMapper.xml}）。
 * 表名由调用方传入并已白名单校验，禁止在此使用注解式 SQL。
 */
public interface TraceStoreMapper {

    /** 按 traceId 幂等覆盖写入一条轨迹；表名须经调用方白名单校验。 */
    int upsert(@Param("table") String table, @Param("trace") TraceStoreRow trace);

    /** 按 traceId 读取轨迹行；不存在返回 null。 */
    TraceStoreRow findById(@Param("table") String table, @Param("traceId") String traceId);

    /** 按租户 + 可选条件分页查询概要投影（不含 spans 正文）；tenantId 由查询对象强制非空。 */
    List<TraceSummaryRow> query(@Param("table") String table, @Param("q") TraceQuery query);

    /** 保留期清理：分批删除早于截止时刻的轨迹行，单批行数由 batchSize 指定。 */
    int purgeBefore(@Param("table") String table, @Param("cutoff") String cutoff,
            @Param("batchSize") int batchSize);
}
