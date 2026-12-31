package io.yunxi.app.billing;

/** 场景预算或客户共享成本/token 预算超限时抛出的前置拒绝异常（在模型调用订阅前抛出）。 */
public class AiBudgetExceededException extends RuntimeException {

    private final String budgetKey;
    private final String limitType;
    private final long limit;

    public AiBudgetExceededException(String budgetKey, String limitType, long limit, String message) {
        super(message);
        this.budgetKey = budgetKey;
        this.limitType = limitType;
        this.limit = limit;
    }

    public String budgetKey() {
        return budgetKey;
    }

    public String limitType() {
        return limitType;
    }

    public long limit() {
        return limit;
    }
}
