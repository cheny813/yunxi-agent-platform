package io.yunxi.runtime.tenant;

import io.yunxi.config.ConfigCenter;
import io.yunxi.definition.ApplicationStatus;
import io.yunxi.definition.RegisteredApplication;
import io.yunxi.definition.Tenant;
import io.yunxi.definition.TenantStatus;
import java.util.List;
import java.util.Optional;

/**
 * 租户生命周期编排（tenant 轴的治理门面）。
 *
 * <p>薄编排层：租户定义的持久化与多实例一致由 {@link ConfigCenter}（Nacos 权威 + 监听器下发）承载，
 * 本服务只负责状态机流转与 fail-open 语义。解析与运行时拒绝由 {@link TenantResolver}/{@link TenantContext}
 * 在四协议入口消费 {@link #getStatus(String)} 完成。</p>
 *
 * <p>fail-open：未定义租户视为 {@code ACTIVE}（与 {@code TenantConfig#defaultTenant()} 透传一致），
 * 不阻断请求。</p>
 */
public class TenantLifecycleService {

    /** 配置中心，承载租户定义持久化与多实例一致性。 */
    private final ConfigCenter configCenter;

    /** 基于配置中心构造租户生命周期服务。 */
    public TenantLifecycleService(ConfigCenter configCenter) {
        this.configCenter = configCenter;
    }

    /** 注册（或覆盖）一个租户定义。 */
    public void register(Tenant tenant) {
        configCenter.registerTenant(tenant);
    }

    /** 按 tenantId 读取租户定义。 */
    public Optional<Tenant> getTenant(String tenantId) {
        return configCenter.getTenant(tenantId);
    }

    /** 列出全部租户定义（不可变快照）。 */
    public List<Tenant> listTenants() {
        return configCenter.listTenants();
    }

    /** 读取租户状态；未定义或 {@code tenantId == null}（多租户关闭）返回 {@link TenantStatus#ACTIVE}（fail-open）。 */
    public TenantStatus getStatus(String tenantId) {
        if (tenantId == null) {
            return TenantStatus.ACTIVE; // 多租户关闭 / 未解析：fail-open 视为 ACTIVE
        }
        // 安全判定走真相源直读：镜像可能在 follower 落后期间仍显示 ACTIVE，
        // 而其它实例已提交 SUSPENDED。Direct 为空（未定义租户）时回落镜像，保持 fail-open。
        java.util.Optional<Tenant> tenant = configCenter.getTenantDirect(tenantId);
        if (tenant.isEmpty()) {
            tenant = configCenter.getTenant(tenantId);
        }
        return tenant.map(Tenant::status).orElse(TenantStatus.ACTIVE);
    }

    /** 是否可正常服务：{@code ACTIVE} 或未定义（fail-open）为 true，{@code SUSPENDED}/{@code ARCHIVED} 为 false。 */
    public boolean isActive(String tenantId) {
        return getStatus(tenantId) == TenantStatus.ACTIVE;
    }

    /**
     * 准入闸门（四协议入口 fail-closed 单一实现）：解析租户状态并绑定到 {@link TenantContext}，
     * 非 {@link TenantStatus#ACTIVE} 抛 {@link TenantNotServiceableException}。
     *
     * <p>复用 {@link #getStatus(String)}（缺省 fail-open 为 ACTIVE），因此未定义 / 多租户关闭
     * 时的 {@code defaultTenant} 均为 ACTIVE，不阻断请求。</p>
     */
    public TenantStatus admit(String tenantId) {
        TenantStatus status = getStatus(tenantId);
        TenantContext.set(tenantId, status);
        if (status != TenantStatus.ACTIVE) {
            throw new TenantNotServiceableException(tenantId, status);
        }
        return status;
    }

    /**
     * 准入闸门（tenant + app 双查）：在 {@link #admit(String)} 基础上追加应用状态检查。
     *
     * <p>这是两层身份模型中的应用状态门，不是身份白名单。认证层（应用凭证 Filter）对走凭证的
     * 请求已做验签 + 注册 + ACTIVE 检查（未注册直接 401，fail-closed）；能带着 appId 到达本方法的
     * 凭证请求必然已注册且 ACTIVE，本方法的 fail-open 分支对它们不可达。本方法回答的是
     * 「已识别的应用是否被显式停用」，服务的是没有应用身份的请求（appId 为空：内部调度、人工 Basic
     * 用户、不带凭证三头的调用）——把这类请求按应用白名单拦截会打断内部调度与管理面。</p>
     *
     * <p>顺序：先租户门，后应用门。应用检查 fail-open——未注册（含 appId 为空）
     * 视为 {@code ACTIVE}，注册与停用是管理面显式动作；已注册但非 {@code ACTIVE} 抛
     * {@link ApplicationNotServiceableException}，实现「停用即时生效」：状态唯一写注册表，
     * 各实例镜像经失效广播最终一致，已签发凭证在下一请求即被拒绝。</p>
     *
     * <p>安全边界：身份来源的可信化在认证层而非本门。生产/集群形态下裸头身份不可达——
     * {@code cluster + dev} 组合在装配期被拒启，jwt 模式验签失败一律 401 不回退裸头，
     * 验签成功后 tenant/user/app 三头由认证过滤器覆写，伪造裸头对下游不可见；
     * 裸头身份仅存在于单机 dev 开发态。本门无需也不能补身份来源这一层。</p>
     */
    public TenantStatus admit(String tenantId, String appId) {
        TenantStatus status = admit(tenantId);
        if (appId == null || appId.isBlank()) {
            return status;
        }
        java.util.Optional<RegisteredApplication> app = configCenter.getApplicationDirect(appId);
        if (app.isEmpty()) {
            app = configCenter.getApplication(appId);
        }
        ApplicationStatus appStatus = app.map(RegisteredApplication::status)
                .orElse(ApplicationStatus.ACTIVE);
        if (appStatus != ApplicationStatus.ACTIVE) {
            throw new ApplicationNotServiceableException(appId, appStatus);
        }
        return status;
    }

    /** 停用：ACTIVE → SUSPENDED（拒绝新建会话）。未知租户抛 {@link IllegalStateException}。 */
    public void markSuspended(String tenantId) {
        Tenant t = configCenter.getTenant(tenantId)
                .orElseThrow(() -> new IllegalStateException("unknown tenant: " + tenantId));
        configCenter.registerTenant(t.withStatus(TenantStatus.SUSPENDED));
    }

    /** 退役：ACTIVE → ARCHIVED（拒绝服务，触发清理）。未知租户抛 {@link IllegalStateException}。 */
    public void markArchived(String tenantId) {
        Tenant t = configCenter.getTenant(tenantId)
                .orElseThrow(() -> new IllegalStateException("unknown tenant: " + tenantId));
        configCenter.registerTenant(t.withStatus(TenantStatus.ARCHIVED));
    }

    /** 恢复：SUSPENDED / ARCHIVED → ACTIVE。未知租户抛 {@link IllegalStateException}。 */
    public void restore(String tenantId) {
        Tenant t = configCenter.getTenant(tenantId)
                .orElseThrow(() -> new IllegalStateException("unknown tenant: " + tenantId));
        configCenter.registerTenant(t.withStatus(TenantStatus.ACTIVE));
    }
}
