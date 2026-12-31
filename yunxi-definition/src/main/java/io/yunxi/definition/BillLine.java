package io.yunxi.definition;

import java.math.BigDecimal;

/**
 * 账单行（不可变快照的一条，按 org/site/user/model 分组，可逐行对账）。
 *
 * <p>写入 {@code yunxi_bill_line} 后不再修改；金额由命中价目按用量精确计算，
 * 输入 token、输出 token 与调用次数分开记数、合计金额，便于审计时按指标复算。
 * model 维度与价目键对齐：同一 scope 下不同模型的用量分行记账，可按模型复算单价。
 */
public record BillLine(
        /** 所属账单的持久化 id（生成前为 0）。 */
        long billId,
        /** 机构 scope（无归属为空串）。 */
        String orgId,
        /** 站点 scope（无归属为空串）。 */
        String siteId,
        /** 终端用户（无归属为空串）。 */
        String userId,
        /** 模型目录逻辑名（无路由决策为空串，金额按租户默认价计）。 */
        String modelId,
        /** 输入 token 合计。 */
        long inputTokens,
        /** 输出 token 合计。 */
        long outputTokens,
        /** 模型调用次数合计（一次模型调用结束事件记 1 次）。 */
        long callCount,
        /** 该行金额（BigDecimal 精确金额）。 */
        BigDecimal amount,
        /** 命中的价目版本标识（多个版本用逗号分隔；无命中为空串）。 */
        String priceVersion) {

    /** 构造校验：金额必填；其余字段 null 归一为空串。 */
    public BillLine {
        orgId = orgId == null ? "" : orgId;
        siteId = siteId == null ? "" : siteId;
        userId = userId == null ? "" : userId;
        modelId = modelId == null ? "" : modelId;
        priceVersion = priceVersion == null ? "" : priceVersion;
        if (amount == null) {
            throw new IllegalArgumentException("amount must not be null");
        }
    }
}
