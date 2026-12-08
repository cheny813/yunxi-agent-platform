package io.yunxi.app.startup;

/** 关闭启动闸门（yunxi.startup-gate.enabled=false）时的恒放行实现。 */
public class NoOpStartupGate implements StartupGate {

    /** 恒返回 true：闸门关闭时不阻塞任何启动流程。 */
    @Override
    public boolean tryAcquire() {
        return true;
    }

    /** 空实现：闸门关闭时无需释放任何资源。 */
    @Override
    public void release() {
        // no-op
    }
}
