package io.yunxi.app.diagnosis;

import java.util.List;
import org.apache.ibatis.annotations.Param;

/** 诊断快照表 MyBatis Mapper：SQL 全部在同名 XML，禁止注解 SQL。 */
public interface DiagnosisStoreMapper {

    int insert(@Param("table") String table, @Param("row") DiagnosisStoreRow row);

    int deleteById(@Param("table") String table, @Param("traceId") String traceId,
            @Param("tenantId") String tenantId);

    DiagnosisStoreRow findById(@Param("table") String table, @Param("traceId") String traceId,
            @Param("tenantId") String tenantId);

    List<DiagnosisStoreRow> findByTraceIds(@Param("table") String table, @Param("tenantId") String tenantId,
            @Param("traceIds") List<String> traceIds);
}
