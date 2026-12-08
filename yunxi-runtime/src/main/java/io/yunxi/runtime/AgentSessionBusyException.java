package io.yunxi.runtime;

/**
 * 会话轮次被拒绝：同一 (userId, sessionId) 的并发入站在 Admit 段被 {@code SessionTurnGate} 拦截。
 *
 * <p>两种成因：
 * <ul>
 *   <li>{@code interrupted=true}：取锁线程被中断；</li>
 *   <li>{@code interrupted=false}：锁已被其他实例/线程持有（多副本部署下表示另一副本正在处理该会话）。</li>
 * </ul>
 * 该异常用于让上游（入口层 / Settle）区分「会话忙、稍后重试」与「执行失败」，而非盲目双跑。
 */
public class AgentSessionBusyException extends RuntimeException {

    /** 被拒绝的会话轮次键，由 (userId, sessionId) 组合派生。 */
    private final String turnKey;
    /** 拒绝成因：true 表示取锁线程被中断，false 表示锁被其他实例或线程持有。 */
    private final boolean interrupted;

    /** 按轮次键与拒绝成因构造异常。 */
    public AgentSessionBusyException(String turnKey, boolean interrupted) {
        super(interrupted
                ? "session turn interrupted while acquiring gate: " + turnKey
                : "session turn busy; another replica holds the gate for: " + turnKey);
        this.turnKey = turnKey;
        this.interrupted = interrupted;
    }

    /** 返回被拒绝的会话轮次键。 */
    public String turnKey() {
        return turnKey;
    }

    /** 返回拒绝成因：true 为取锁被中断，false 为锁被其他实例或线程持有。 */
    public boolean isInterrupted() {
        return interrupted;
    }
}
