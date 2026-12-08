package io.yunxi.runtime.jev;

import io.yunxi.observability.AuditEvent;
import java.util.Map;
import java.util.function.Consumer;

/**
 * JEV 决策分流器：装饰主审计出口，把 {@code jev_*} 事件额外写入结构化存储，
 * 其余事件原样转发。业务侧主出口不变，仅 JEV 组件注入本分流器。
 *
 * <p>刻意实现 {@link Consumer} 而非 {@code AuditSink}——避免与审计 bean 形成按类型注入歧义。
 * 落库失败只 WARN 不影响主审计出口（Redis / 内存），保持审计旁路的 fail-open 语义；
 * payload 做防御性拷贝，避免后续被上游 Map 变动污染历史决策记录。
 */
public final class JevDecisionSink implements Consumer<AuditEvent> {

    /** JEV 事件类型前缀（全部小写，严格匹配）。 */
    public static final String JEV_PREFIX = "jev_";

    /** 主审计出口，所有事件（含 JEV）原样转发。 */
    private final Consumer<AuditEvent> delegate;
    /** JEV 事件落库器，仅对 jev_* 事件调用。 */
    private final Consumer<AuditEvent> persister;

    /** 构造分流器：delegate 是主审计出口，persister 负责 JEV 事件落库。 */
    public JevDecisionSink(Consumer<AuditEvent> delegate, Consumer<AuditEvent> persister) {
        if (delegate == null || persister == null) {
            throw new IllegalArgumentException("delegate and persister are required");
        }
        this.delegate = delegate;
        this.persister = persister;
    }

    /** jev_* 事件额外落库（payload 防御性拷贝，落库失败静默），其余事件仅转发。 */
    @Override
    public void accept(AuditEvent event) {
        if (event == null) {
            delegate.accept(null);
            return;
        }
        if (event.type() != null && event.type().startsWith(JEV_PREFIX)) {
            AuditEvent copy = new AuditEvent(
                    event.type(),
                    event.actor(),
                    event.at(),
                    event.payload() == null ? Map.of() : Map.copyOf(event.payload()));
            try {
                persister.accept(copy);
            } catch (RuntimeException e) {
                // 落库是旁路，失败不丢原审计事件；由 persister 自身记录 WARN。
            }
        }
        delegate.accept(event);
    }
}
