package io.yunxi.app.billing;

import io.yunxi.definition.Bill;
import io.yunxi.definition.BillLine;
import io.yunxi.definition.PriceVersion;
import io.yunxi.definition.UsageRecord;
import java.util.List;
import org.apache.ibatis.annotations.Param;

/**
 * 计费 SQL 映射接口：SQL 全部在同名 XML（{@code io/yunxi/app/billing/BillingMapper.xml}）。
 *
 * <p>用量账本与价目表 append-only；账期查询强制带 tenantId。表名由调用方构造时白名单校验，
 * 其余参数一律 {@code #{}} 预编译绑定，禁止注解式 SQL。
 */
public interface BillingMapper {

    /** 追加一条用量账本行。 */
    int appendUsage(@Param("table") String table, @Param("row") UsageRecord row);

    /** 按账期 + 强制租户 + 可选维度过滤查询用量行：定宽 ISO 字典序即时间序。 */
    List<UsageRecord> queryUsage(@Param("table") String table, @Param("q") UsageQueryFilter q);

    /** 成本汇总查询：tenantId 为空时不加 tenant_id 条件（跨业务租户平台成本聚合由调用方校验权限）。 */
    List<UsageRecord> queryUsageForSummary(@Param("table") String table, @Param("q") UsageQueryFilter q);

    /** 按强制 tenant_id 与 trace_id 查询只读模型 token 投影（不含 request_preview）。 */
    List<LedgerTraceUsageProjection> findLedgerByTraceId(@Param("table") String table,
            @Param("tenantId") String tenantId, @Param("traceId") String traceId, @Param("limit") int limit);

    /** 追加一条价目版本行（不动旧版本）。 */
    int insertPrice(@Param("table") String table, @Param("row") PriceVersion row);

    /** 改价：把同租户同模型同指标的当前生效版本（valid_to 为空）在 validFrom 处关闭。 */
    int closeOpenPrice(@Param("table") String table, @Param("tenantId") String tenantId,
            @Param("modelId") String modelId, @Param("priceMetric") String priceMetric,
            @Param("validFrom") String validFrom, @Param("createdAt") String createdAt);

    /** 列出某租户的全部价目版本；modelId/priceMetric 传 null 不过滤，按模型 + 指标 + validFrom 排序。 */
    List<PriceVersion> listPrices(@Param("table") String table, @Param("tenantId") String tenantId,
            @Param("modelId") String modelId, @Param("priceMetric") String priceMetric);

    /** 原子插入一张账单（账期 + scope 唯一冲突时返回 0，供幂等判定）。 */
    int insertBill(@Param("table") String table, @Param("bill") Bill bill);

    /** 追加一条账单行。 */
    int insertBillLine(@Param("table") String table, @Param("billId") long billId,
            @Param("line") BillLine line);
    /** 按账期 + scope 读取既有账单（幂等命中）。 */
    Bill findBill(@Param("table") String table, @Param("tenantId") String tenantId,
            @Param("orgId") String orgId, @Param("from") String from, @Param("to") String to);

    /** 按 id 读取账单头（详情查询用）。 */
    Bill findBillById(@Param("table") String table, @Param("billId") long billId);

    /** 列出某租户的全部账单（可按机构过滤），账期倒序，供管理端列表。 */
    List<Bill> listBills(@Param("table") String table, @Param("tenantId") String tenantId,
            @Param("orgId") String orgId);

    /** 读取某账单的全部明细行，供逐行对账。 */
    List<BillLine> listBillLines(@Param("table") String table, @Param("billId") long billId);
}
