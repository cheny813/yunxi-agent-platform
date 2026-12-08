package io.yunxi.app.admin;

import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.IdentityLink;
import io.yunxi.observability.AuditEvent;
import io.yunxi.observability.AuditSink;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * 渠道身份绑定写入服务：单条绑定与批量导入共用的唯一写入语义——换绑告警 + 审计事件 +
 * 同键最新胜出覆盖。绑定真相源为 {@link ConfigCenter}（生产 MySQL 后端持久化 + 跨实例失效广播）。
 */
@Service
public class IdentityLinkBindingService {

    /** 换绑告警日志入口。 */
    private static final Logger log = LoggerFactory.getLogger(IdentityLinkBindingService.class);

    /** 共享配置中心：绑定关系的唯一真相源。 */
    private final ConfigCenter configCenter;
    /** 审计出口提供者：可选，缺失时换绑不记审计。 */
    private final ObjectProvider<AuditSink> auditSinkProvider;

    /** 构造绑定服务；配置中心与审计出口提供者必须非空。 */
    public IdentityLinkBindingService(ConfigCenter configCenter, ObjectProvider<AuditSink> auditSinkProvider) {
        this.configCenter = configCenter;
        this.auditSinkProvider = auditSinkProvider;
    }

    /** 单条绑定结果：新绑定 / 换绑（指向的统一身份变更）/ 不变（同键同身份覆盖刷新）。 */
    public enum Outcome {
        /** 新绑定。 */
        CREATED,
        /** 同键换绑：统一身份发生变更（渠道用户换人 / 键复用的显式信号）。 */
        REBOUND,
        /** 同键同身份：覆盖写入刷新时间戳，语义不变。 */
        UNCHANGED
    }

    /**
     * 写入一条绑定：与既有绑定比对统一身份，变更即告警 + 审计；随后以当前时间戳覆盖写入
     * （最新胜出）。写入的副本保留来源侧的状态与版本号。
     */
    public Outcome bind(IdentityLink link) {
        Optional<IdentityLink> existing =
                configCenter.getIdentityLink(link.tenantId(), link.channel(), link.externalUserKey());
        Outcome outcome;
        if (existing.isEmpty()) {
            outcome = Outcome.CREATED;
        } else if (existing.get().canonicalUserId().equals(link.canonicalUserId())) {
            outcome = Outcome.UNCHANGED;
        } else {
            outcome = Outcome.REBOUND;
            log.warn("身份绑定换绑：tenant={} channel={} externalUserKey={} 统一身份 {} → {}"
                            + "（最新胜出，旧绑定被覆盖）。",
                    link.tenantId(), link.channel(), link.externalUserKey(),
                    existing.get().canonicalUserId(), link.canonicalUserId());
            AuditSink auditSink = auditSinkProvider.getIfAvailable();
            if (auditSink != null) {
                auditSink.emit(new AuditEvent(
                        IdentityLinkAdminController.AUDIT_REBIND,
                        link.canonicalUserId(),
                        Instant.now(),
                        Map.of(
                                "tenantId", link.tenantId(),
                                "channel", link.channel(),
                                "externalUserKey", link.externalUserKey(),
                                "previousCanonicalUserId", existing.get().canonicalUserId(),
                                "newCanonicalUserId", link.canonicalUserId())));
            }
        }
        configCenter.registerIdentityLink(new IdentityLink(
                link.tenantId(), link.channel(), link.externalUserKey(), link.canonicalUserId(),
                link.status(), Instant.now().toString(), link.version()));
        return outcome;
    }
}
