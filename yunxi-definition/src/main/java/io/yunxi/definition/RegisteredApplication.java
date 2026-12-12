package io.yunxi.definition;

import java.time.Instant;

/**
 * 第三方应用注册定义（app 轴的单一真相源载体，经 {@code ConfigCenter} 持久化，与租户同通道）。
 *
 * <p>状态机语义见 {@link ApplicationStatus}。停用即时生效依赖：状态唯一写注册表，
 * 准入闸门（{@code TenantLifecycleService.admit(tenantId, appId)}）每次请求读内存镜像，
 * 写入方落库后广播失效，其它实例从共享存储重读。未注册的应用按 fail-open 处理
 * （与未定义租户语义一致），注册与停用是管理面的显式动作。
 *
 * <p>时间戳采用 ISO-8601 字符串（{@code Instant.toString()} 输出），与 {@link Tenant} 同策略。</p>
 */
public record RegisteredApplication(
        /** 应用唯一标识（对齐 JWT {@code azp} 声明），app 轴的寻址键。 */
        String appId,
        /** 绑定租户，app 归属 tenant 轴。 */
        String tenantId,
        /** 应用生命周期状态，决定准入行为（状态机见 {@link ApplicationStatus}）。 */
        ApplicationStatus status,
        /** 展示名称，面向用户与日志。 */
        String displayName,
        /** 创建时间，ISO-8601 字符串。 */
        String createdAt,
        /** 最近更新时间，ISO-8601 字符串；状态变更时自动刷新。 */
        String updatedAt,
        /** 是否允许该应用签发终端用户断言；缺省 false，未显式授权时 fail-closed。 */
        boolean endUserAssertionEnabled) {

    /** 便捷工厂：创建处于 {@code ACTIVE} 的新应用注册，时间戳取当前时刻（ISO-8601）。 */
    public static RegisteredApplication active(String appId, String tenantId) {
        return active(appId, tenantId, appId);
    }

    /** 便捷工厂：创建处于 {@code ACTIVE} 的新应用注册，带展示名称。 */
    public static RegisteredApplication active(String appId, String tenantId, String displayName) {
        return active(appId, tenantId, displayName, false);
    }

    /** 便捷工厂：创建处于 {@code ACTIVE} 的新应用注册，并显式设置终端用户断言能力。 */
    public static RegisteredApplication active(String appId, String tenantId, String displayName,
                                               boolean endUserAssertionEnabled) {
        String now = Instant.now().toString();
        return new RegisteredApplication(appId, tenantId, ApplicationStatus.ACTIVE, displayName, now, now,
                endUserAssertionEnabled);
    }

    /** 状态变更：返回新实例（不可变记录语义），并刷新 {@code updatedAt}。 */
    public RegisteredApplication withStatus(ApplicationStatus next) {
        return new RegisteredApplication(appId, tenantId, next, displayName, createdAt, Instant.now().toString(),
                endUserAssertionEnabled);
    }

    /** 终端用户断言能力变更：返回新实例并刷新 {@code updatedAt}。 */
    public RegisteredApplication withEndUserAssertion(boolean enabled) {
        return new RegisteredApplication(appId, tenantId, status, displayName, createdAt,
                Instant.now().toString(), enabled);
    }
}
