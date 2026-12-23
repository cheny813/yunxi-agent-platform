package io.yunxi.app;

import io.yunxi.fabric.CrossInstanceEvent;
import io.yunxi.fabric.CrossInstanceEventBus;
import io.yunxi.fabric.CrossInstanceEventType;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Agent 终态能力或权限变更的统一写入端：跨实例广播精确重建，总线不可用时降级为本实例重建。
 *
 * <p>重建时从终态工具箱重新派生能力真值，注入长期记忆治理提示词，并失效既有冲突结论。
 * 所有改变 Agent 能力/权限的管理入口共用本写入端，避免各入口各自维护重建通道。</p>
 */
@Component
public class AgentCapabilityChangeNotifier {

    private static final Logger log = LoggerFactory.getLogger(AgentCapabilityChangeNotifier.class);

    private final ObjectProvider<CrossInstanceEventBus> eventBus;
    private final ObjectProvider<AgentProvisioner> provisioner;

    public AgentCapabilityChangeNotifier(ObjectProvider<CrossInstanceEventBus> eventBus,
            ObjectProvider<AgentProvisioner> provisioner) {
        this.eventBus = eventBus;
        this.provisioner = provisioner;
    }

    /** 通知所有实例重建目标 Agent 并刷新能力真值。 */
    public void notifyChanged(String agentId) {
        if (agentId == null || agentId.isBlank()) {
            throw new IllegalArgumentException("agentId 必填");
        }
        CrossInstanceEventBus bus = eventBus.getIfAvailable();
        if (bus != null) {
            bus.publish(CrossInstanceEvent.of(
                    CrossInstanceEventType.AGENT_CAPABILITY_CHANGED,
                    Map.of("agentId", agentId), null));
            return;
        }
        AgentProvisioner local = provisioner.getIfAvailable();
        if (local != null) {
            local.reprovisionSingleAgent(agentId);
        } else {
            log.warn("能力变更无法刷新能力真值：总线与本地布建器均不可用 agent={}", agentId);
        }
    }
}
