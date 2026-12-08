package io.yunxi.runtime.jev;

/** 内容安全判定拒绝本次调用：携带判定结果供入口映射为可操作的错误响应。 */
public final class JevBlockedException extends RuntimeException {

    /** 触发拒绝的判定结果标签，供入口映射为可操作的错误响应。 */
    private final String outcome;

    /** 构造拒绝异常。 */
    public JevBlockedException(String outcome, String detail) {
        super("content screened by policy: " + outcome + (detail == null ? "" : " - " + detail));
        this.outcome = outcome;
    }

    /** 触发拒绝的判定结果标签。 */
    public String outcome() {
        return outcome;
    }
}
