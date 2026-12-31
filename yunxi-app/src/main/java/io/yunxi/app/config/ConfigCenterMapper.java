package io.yunxi.app.config;

import java.util.List;
import org.apache.ibatis.annotations.Param;

/** 配置中心 SQL 映射接口；SQL 全部在同名 mapper XML。表名来自部署配置（非用户输入）。 */
public interface ConfigCenterMapper {

    /** 全量读取某一 kind 的 payload。 */
    List<String> loadAll(@Param("table") String table, @Param("kind") String kind);

    /** 读取单条 payload；不存在返回 null。 */
    String readOne(@Param("table") String table,
                   @Param("kind") String kind,
                   @Param("itemId") String itemId);

    /** 原子 upsert（PostgreSQL ON CONFLICT DO UPDATE）。 */
    int upsert(@Param("table") String table,
               @Param("kind") String kind,
               @Param("itemId") String itemId,
               @Param("payload") String payload,
               @Param("updatedAt") String updatedAt);

    /** 原子条件插入：已存在时返回 0 且不覆盖（并发 create 的 409 判定依据）。 */
    int insertIfAbsent(@Param("table") String table,
                       @Param("kind") String kind,
                       @Param("itemId") String itemId,
                       @Param("payload") String payload,
                       @Param("updatedAt") String updatedAt);

    /** 仅当既有申请单状态等于期望状态时原子替换（防并发重复审批）。 */
    int upsertRequestIfStatus(@Param("table") String table,
                              @Param("kind") String kind,
                              @Param("itemId") String itemId,
                              @Param("payload") String payload,
                              @Param("updatedAt") String updatedAt,
                              @Param("expectedStatus") String expectedStatus);

    /** 仅当领取令牌未消费且 hash 匹配时原子标记消费（防并发重复领取）。 */
    int consumeClaimTokenIfUnused(@Param("table") String table,
                                  @Param("kind") String kind,
                                  @Param("itemId") String itemId,
                                  @Param("payload") String payload,
                                  @Param("updatedAt") String updatedAt,
                                  @Param("tokenHash") String tokenHash);

    /** 删除单条。 */
    int delete(@Param("table") String table,
               @Param("kind") String kind,
               @Param("itemId") String itemId);

    /** 在配置写事务内追加一条变更信号；与数据写入同生共死。 */
    int appendChange(@Param("table") String table,
                     @Param("kind") String kind,
                     @Param("itemId") String itemId,
                     @Param("op") String op,
                     @Param("ts") String ts);

    /** 读取指定序号之后的变更信号（按 seq 升序），供 follower 回放。 */
    java.util.List<java.util.Map<String, Object>> readChanges(@Param("table") String table,
                                                               @Param("sinceSeq") long sinceSeq,
                                                               @Param("limit") int limit);

    /** 当前变更日志最大 seq；无记录返回 0。 */
    long currentSeq(@Param("table") String table);
}
