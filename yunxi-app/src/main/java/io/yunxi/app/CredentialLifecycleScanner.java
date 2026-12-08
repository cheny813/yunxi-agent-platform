package io.yunxi.app;

import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.ApplicationCredential;
import io.yunxi.definition.ApplicationCredentialStatus;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.function.Consumer;

/**
 * 凭证过期扫描：定时检查 ConfigCenter 中的凭证，已过期且仍可服务（ACTIVE / GRACE）的转 REVOKED。
 *
 * <p>状态唯一写入 ConfigCenter（和其它状态迁移同通道，跨实例广播失效）；扫描幂等——已 REVOKED 的
 * 不再处理。结构化审计事件经 {@code auditSink} 回调发出，调用方决定事件格式与落点。
 * 写失败保留原状态 + 审计告警，下次扫描重试（fail-observable，不静默吞）。</p>
 */
public class CredentialLifecycleScanner {

    /** 生命周期事件：动作、目标、结果与原因。写入方据此组装审计事件，不需要解析字符串还原结构。 */
    public record Event(String action, String target, String outcome, String reason) {
    }

    /** 共享配置中心：凭证列表读取与状态回写入口。 */
    private final ConfigCenter configCenter;
    /** 审计回调：由调用方决定事件格式与落点。 */
    private final Consumer<Event> auditSink;

    /** 注入配置中心与审计回调；状态写经 ConfigCenter 自动递增版本，广播丢失也能被下次读追平。 */
    public CredentialLifecycleScanner(ConfigCenter configCenter, Consumer<Event> auditSink) {
        this.configCenter = configCenter;
        this.auditSink = auditSink;
    }

    /**
     * 扫描并撤销所有已过期凭证，返回本次新撤销的数量。
     *
     * @param now 判定时刻（注入便于测试确定性）
     */
    public int scanExpired(Instant now) {
        int revoked = 0;
        for (var app : configCenter.listApplications()) {
            List<ApplicationCredential> credentials = configCenter.listCredentials(app.appId());
            for (ApplicationCredential credential : credentials) {
                if (credential.status() == ApplicationCredentialStatus.REVOKED
                        || !isExpired(credential.expiresAt(), now)) {
                    continue;
                }
                String target = credential.appId() + ":" + credential.keyId();
                try {
                    ApplicationCredential revokedCredential =
                            credential.withStatus(ApplicationCredentialStatus.REVOKED, null);
                    configCenter.registerCredential(revokedCredential);
                    auditSink.accept(new Event("credential.lifecycle", target, "SUCCESS",
                            "凭证已过期，自动转 REVOKED"));
                    revoked++;
                } catch (RuntimeException e) {
                    auditSink.accept(new Event("credential.lifecycle.error", target, "FAILURE",
                            String.valueOf(e.getMessage())));
                }
            }
        }
        return revoked;
    }

    /** 过期判定：expiresAt 为空或无法解析视为不过期（fail-open，与验签时语义一致）。 */
    private static boolean isExpired(String expiresAt, Instant now) {
        if (expiresAt == null || expiresAt.isBlank()) {
            return false;
        }
        try {
            return !now.isBefore(Instant.parse(expiresAt));
        } catch (DateTimeParseException e) {
            return false;
        }
    }
}
