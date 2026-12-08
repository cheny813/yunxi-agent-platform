package io.yunxi.runtime.tenant;

import io.micrometer.context.ThreadLocalAccessor;

/**
 * 把 {@link InvocationContext} 的完整身份 ThreadLocal 注册为 Reactor 可传播上下文。
 *
 * <p>key 与 {@link InvocationContext#REACTOR_CONTEXT_KEY} 共用同一常量，避免写入/读取键不一致；
 * reset 在终止线程清理，防止池化线程复用时串身份。
 */
public final class InvocationContextAccessor implements ThreadLocalAccessor<InvocationContext> {

    /** Reactor Context 与 ThreadLocalAccessor 共用的完整身份键。 */
    public static final String KEY = InvocationContext.REACTOR_CONTEXT_KEY;

    /** 返回 Reactor Context 中存放完整身份的键。 */
    @Override
    public Object key() {
        return KEY;
    }

    /** 返回当前线程绑定的完整身份。 */
    @Override
    public InvocationContext getValue() {
        return InvocationContext.current();
    }

    /** 把完整身份绑定到当前线程。 */
    @Override
    public void setValue(InvocationContext value) {
        InvocationContext.attach(value);
    }

    /** 清理当前线程的身份绑定。 */
    @Override
    public void reset() {
        InvocationContext.clear();
    }
}
