package io.yunxi.definition;

/** 一次模型调用成本的承担主体类型。 */
public enum CostBearerType {
    /** 由客户租户承担。 */
    TENANT,
    /** 由指定机构承担（须结合归属租户区分）。 */
    ORG,
    /** 由公司平台统一承担。 */
    PLATFORM
}
