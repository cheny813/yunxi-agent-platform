package io.yunxi.definition;

/**
 * 配额超限类型，供异常与错误响应区分维度。
 */
public enum QuotaType {
    /** 每日请求数配额（滚动 24h 窗口）。 */
    DAILY_REQUEST,
    /** 并发会话数闸门（在途 Agent 调用数上限）。 */
    CONCURRENT_SESSION,
    /** 每日 token 配额（模型调用 input+output 累计，provider 报告口径）。 */
    DAILY_TOKEN,
    /** 机构每日请求数配额（机构下所有用户之和）。 */
    ORG_DAILY_REQUEST,
    /** 机构每日 token 配额（机构下所有用户之和）。 */
    ORG_DAILY_TOKEN,
    /** 每日金额配额（强限额：入口预留单次调用预估金额、调用结束按实际金额结算修正，微元口径）。 */
    DAILY_COST,
    /** 机构每日金额配额（强限额，机构下所有用户之和）。 */
    ORG_DAILY_COST
}
