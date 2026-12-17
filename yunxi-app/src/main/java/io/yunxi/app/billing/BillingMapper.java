package io.yunxi.app.billing;

import io.yunxi.definition.Bill;
import io.yunxi.definition.BillLine;
import io.yunxi.definition.TokenPrice;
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

    /** 按账期 + scope + 模型查询用量行：orgId/modelId 空串表示不过滤；定宽 ISO 字典序即时间序。 */
    List<UsageRecord> queryUsage(@Param("table") String table, @Param("tenantId") String tenantId,
            @Param("orgId") String orgId, @Param("modelId") String modelId,
            @Param("from") String from, @Param("to") String to);

    /** 追加一条价目版本行（不动旧版本）。 */
    int insertPrice(@Param("table") String table, @Param("row") TokenPrice row);

    /** 改价：把同租户同模型同类别的当前生效版本（valid_to 为空）在 validFrom 处关闭。 */
    int closeOpenPrice(@Param("table") String table, @Param("tenantId") String tenantId,
            @Param("modelId") String modelId, @Param("tokenClass") String tokenClass,
            @Param("validFrom") String validFrom, @Param("createdAt") String createdAt);

    /** 列出某租户的全部价目版本；modelId/tokenClass 传 null 不过滤，按模型 + 类别 + validFrom 排序。 */
    List<TokenPrice> listPrices(@Param("table") String table, @Param("tenantId") String tenantId,
            @Param("modelId") String modelId, @Param("tokenClass") String tokenClass);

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
