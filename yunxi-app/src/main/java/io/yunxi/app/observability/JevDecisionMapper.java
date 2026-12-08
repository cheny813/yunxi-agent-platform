package io.yunxi.app.observability;

import io.yunxi.runtime.jev.JevDecisionRow;
import org.apache.ibatis.annotations.Param;

/** JEV 决策记录 SQL 映射接口；SQL 全部在同名 mapper XML。 */
public interface JevDecisionMapper {

    /** 写入一条判定记录。 */
    int insert(@Param("row") JevDecisionRow row);
}
