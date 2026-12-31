package io.yunxi.definition;

/** 用量计费模式：向客户计费或平台内部承担。 */
public enum ChargeMode {
    /** 可计入客户账单与相应客户配额。 */
    CUSTOMER_BILLABLE,
    /** 仅记平台内部成本，不进客户账单、不扣客户配额。 */
    PLATFORM_ABSORBED
}
