package io.yunxi.app;

import java.util.Objects;

/**
 * 切流策略持有者：把 {@link DurableCutoverPolicy} 从装配期不可变对象变为运行期可换引用，
 * 使 {@link DurableExecutionRouter} 在每次决策时读到最新策略（热切流的作用层）。
 */
public final class DurableCutoverPolicyHolder {

    /** 当前生效策略（volatile：广播重载线程写、请求线程读）。 */
    private volatile DurableCutoverPolicy policy;

    /** 以启动期策略构造持有者。 */
    public DurableCutoverPolicyHolder(DurableCutoverPolicy policy) {
        this.policy = Objects.requireNonNull(policy, "policy");
    }

    /** 当前生效策略。 */
    public DurableCutoverPolicy get() {
        return policy;
    }

    /** 换入新策略（管理端切流热生效的唯一写入点）。 */
    public void set(DurableCutoverPolicy policy) {
        this.policy = Objects.requireNonNull(policy, "policy");
    }
}
