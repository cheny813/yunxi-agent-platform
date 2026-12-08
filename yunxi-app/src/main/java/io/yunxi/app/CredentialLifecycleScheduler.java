package io.yunxi.app;

import io.yunxi.observability.AdminAuditEvent;
import io.yunxi.observability.AdminAuditSink;
import java.time.Instant;
import java.util.Map;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 凭证过期扫描调度：定时委托 {@link CredentialLifecycleScanner}，扫描结果写入管理审计面。
 *
 * <p>周期固定 5 分钟（配置化收益低——扫描只做内存遍历 + 偶发状态写入）。
 * 扫描本身幂等、失败可观测，不阻断调度线程。</p>
 *
 * <p>落点选择：凭证吊销是控制面运维事件，平台只有管理审计面带读端点
 * （{@code GET /v1/admin/audit}，管理控制台的「凭证生命周期事件」面板按 {@code tenantId=system}
 * 查询它），故事件写入 {@link AdminAuditSink}；不写运行时审计汇——它没有平台内读端点，
 * 写进去的事件无法被任何界面查询。</p>
 */
@Component
public class CredentialLifecycleScheduler {

    /** 平台级事件的归属租户：凭证生命周期不属于任何业务租户，管理面查询按此值过滤。 */
    static final String SYSTEM_TENANT = "system";

    /** 过期扫描器：由 ConfigCenter 持有者装配，避免 bean 循环依赖。 */
    private final CredentialLifecycleScanner scanner;
    /** 管理审计出口：控制面唯一带读端点的审计面。 */
    private final AdminAuditSink adminAuditSink;

    /** 注入配置中心持有者与管理审计出口构造调度器；版本栅栏由 ConfigCenter 自身持有。 */
    public CredentialLifecycleScheduler(ConfigCenterHolder holder, AdminAuditSink adminAuditSink) {
        this.scanner = new CredentialLifecycleScanner(holder.configCenter(), this::emit);
        this.adminAuditSink = adminAuditSink;
    }

    /** 每 5 分钟扫描一次过期凭证（首次延迟 1 分钟），结果写入管理审计面。 */
    @Scheduled(initialDelay = 60_000, fixedDelay = 300_000)
    public void scan() {
        try {
            int revoked = scanner.scanExpired(Instant.now());
            if (revoked > 0) {
                emit(new CredentialLifecycleScanner.Event("credential.lifecycle.summary", "system",
                        "SUCCESS", "本次扫描自动吊销过期凭证 " + revoked + " 个"));
            }
        } catch (RuntimeException e) {
            emit(new CredentialLifecycleScanner.Event("credential.lifecycle.error", "system",
                    "FAILURE", String.valueOf(e.getMessage())));
        }
    }

    /** 平台级控制面事件：归属 system 租户、操作者为 system，payload 只带原因不带密钥。 */
    private void emit(CredentialLifecycleScanner.Event event) {
        adminAuditSink.emit(new AdminAuditEvent(
                Instant.now(), "system", SYSTEM_TENANT,
                event.action(), event.target(), event.outcome(),
                Map.of("reason", event.reason())));
    }

    /** ConfigCenter 持有者：避免调度器构造器与 RuntimeConfiguration 的 bean 工厂循环依赖。 */
    public record ConfigCenterHolder(io.yunxi.config.ConfigCenter configCenter) {
    }
}
