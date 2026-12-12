package io.yunxi.config;

import io.yunxi.definition.AdminCredential;
import io.yunxi.definition.AgentPermissionRuleset;
import io.yunxi.definition.AgentSpec;
import io.yunxi.definition.ApplicationCredential;
import io.yunxi.definition.CallerPolicy;
import io.yunxi.definition.CapabilityFragment;
import io.yunxi.definition.IdentityLink;
import io.yunxi.definition.RegisteredApplication;
import io.yunxi.definition.RuntimeAgentDefinition;
import io.yunxi.definition.RuntimeAgentVersion;
import io.yunxi.definition.Tenant;
import io.yunxi.definition.TenantQuotaConfig;
import io.yunxi.definition.UserQuotaConfig;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * 配置平面。每一个配置片段的唯一拥有者，也是 Agent 定义的统一真相源：所有 Agent 定义均存于此处，
 * 支持热加载与多实例共享。当前唯一生产写入方是发布包加载器；统一写入接口保留给管理端 / 运维写入路径。
 */
public interface ConfigCenter {

    /**
     * 写入是否跨实例可见（后端是否为共享存储）。
     *
     * <p>默认 {@code false}：进程内实现的写入只在本实例生效。共享后端只有在<b>真正连上</b>共享存储时才返回
     * {@code true}——「已配置但连接失败而退化为内存」按不可共享对待，否则调用方会误以为写入已持久化到共享存储，
     * 而实际上各实例的定义目录会静默分叉。
     */
    default boolean isSharedAcrossInstances() {
        return false;
    }

    /** 注册一个配置片段；片段结构与 id / kind / content 齐备性由 {@link FragmentValidator} 校验。 */
    void registerFragment(ConfigFragment fragment);

    /** 按 id 读取片段；不存在时抛 {@link IllegalArgumentException}。 */
    ConfigFragment getFragment(String id);

    /** 注册（或覆盖）一个 Agent 定义，是所有 Agent 定义的统一写入入口。 */
    void registerAgentSpec(AgentSpec spec);

    /** 按 agentId 读取 Agent 定义；不存在时抛 {@link IllegalArgumentException}。 */
    AgentSpec getAgentSpec(String agentId);

    /** 列出当前注册的全部 Agent 定义（不可变快照）。 */
    Collection<AgentSpec> listAgentSpecs();

    /** 按 agentId 移除一个 Agent 定义（若存在）。 */
    void removeAgentSpec(String agentId);

    /** 判断指定 agentId 是否已注册。 */
    boolean containsAgentSpec(String agentId);

    /**
     * 注册（或覆盖）租户 → Agent 分配，是分配的单一写入入口（共享真相源）。
     * Nacos 实现持久化到<b>独立 dataId</b>（与 AgentSpec 快照隔离），保证多实例一致；
     * Nacos 关闭时降级内存，不抛错。
     */
    void registerTenantAllocation(TenantAgentAllocation allocation);

    /**
     * 读取当前租户 → Agent 分配；未定义时返回空分配（{@code entries} 与 {@code defaultAgents} 均为空）。
     */
    TenantAgentAllocation getTenantAllocation();

    /**
     * 注册（或覆盖）一个租户定义，是租户生命周期的单一写入入口（共享真相源）。
     * Nacos 实现持久化到<b>独立 dataId</b>（与 AgentSpec / 分配快照隔离），保证多实例一致；
     * Nacos 关闭时降级内存，不抛错。
     */
    void registerTenant(Tenant tenant);

    /**
     * 按 tenantId 读取租户定义；不存在时返回 {@link Optional#empty()}（fail-open 依据）。
     */
    Optional<Tenant> getTenant(String tenantId);

    /**
     * 安全直读：绕过本实例内存镜像，从后端真相源读取租户定义。
     *
     * <p>供准入闸门在镜像可能落后于其它实例提交时使用。默认委托 {@link #getTenant(String)}——
     * 进程内实现自身即真相源，无需区分；共享后端实现须覆盖为后端直读。</p>
     */
    default Optional<Tenant> getTenantDirect(String tenantId) {
        return getTenant(tenantId);
    }

    /** 列出当前注册的全部租户定义（不可变快照）。 */
    List<Tenant> listTenants();

    /**
     * 注册（或覆盖）一个第三方应用定义，是应用生命周期的单一写入入口（共享真相源）。
     * 共享后端实现持久化到独立 kind（与租户 / AgentSpec 快照隔离），保证多实例一致；
     * 非共享实现只在本实例生效。
     */
    void registerApplication(RegisteredApplication application);

    /** 按 appId 读取应用定义；不存在时返回 {@link Optional#empty()}（fail-open 依据）。 */
    Optional<RegisteredApplication> getApplication(String appId);

    /** 安全直读：绕过镜像从后端真相源读取应用定义；默认委托 {@link #getApplication(String)}。 */
    default Optional<RegisteredApplication> getApplicationDirect(String appId) {
        return getApplication(appId);
    }

    /** 列出当前注册的全部应用定义（不可变快照）。 */
    List<RegisteredApplication> listApplications();

    /**
     * 注册（或覆盖）一条应用调用凭证（同 appId:keyId 重复写入最新胜出），
     * 是凭证的单一写入入口。共享后端持久化到独立 kind，保证多实例一致。
     */
    void registerCredential(ApplicationCredential credential);

    /**
     * 原子插入凭证：同 appId:keyId 已存在时返回 false 且不覆盖（并发 create 的 409 判定依据）。
     */
    boolean registerCredentialIfAbsent(ApplicationCredential credential);

    /** 按 appId + keyId 读取凭证；不存在返回 empty。 */
    Optional<ApplicationCredential> getCredential(String appId, String keyId);

    /** 安全直读：绕过镜像从后端真相源读取凭证；默认委托 {@link #getCredential(String, String)}。 */
    default Optional<ApplicationCredential> getCredentialDirect(String appId, String keyId) {
        return getCredential(appId, keyId);
    }

    /** 列出某应用名下全部凭证（不可变快照）。 */
    List<ApplicationCredential> listCredentials(String appId);

    /** 移除一条凭证（若存在）。 */
    void removeCredential(String appId, String keyId);

    /**
     * 注册（或覆盖）平台管理员口令凭证（BCrypt 哈希，明文不落库），是管理员账号的单一写入入口。
     * 共享后端持久化到独立 kind，保证多实例一致；非共享实现只在本实例生效。
     */
    void registerAdminCredential(AdminCredential credential);

    /** 按用户名读取管理员口令凭证；不存在返回 {@link Optional#empty()}。 */
    Optional<AdminCredential> getAdminCredential(String username);

    /**
     * 安全直读：绕过本实例内存镜像，从后端真相源读取管理员凭证。
     *
     * <p>管理员口令变更须跨实例即时生效，认证路径必须直读后端（不做镜像缓存）；
     * 默认委托 {@link #getAdminCredential(String)}——进程内实现自身即真相源，无需区分。</p>
     */
    default Optional<AdminCredential> getAdminCredentialDirect(String username) {
        return getAdminCredential(username);
    }

    /**
     * 注册（或覆盖）一条渠道身份绑定（同键重复写入最新胜出），是身份绑定的单一写入入口（共享真相源）。
     * 共享后端实现持久化到独立 kind（与租户 / 应用 / AgentSpec 快照隔离），保证多实例一致；
     * 非共享实现只在本实例生效。
     */
    void registerIdentityLink(IdentityLink link);

    /**
     * 按租户 + 渠道 + 渠道原始用户键读取身份绑定；不存在时返回 {@link Optional#empty()}（fail-closed 依据）。
     */
    Optional<IdentityLink> getIdentityLink(String tenantId, String channel, String externalUserKey);

    /** 列出当前注册的全部身份绑定（不可变快照）。 */
    List<IdentityLink> listIdentityLinks();

    /** 按租户 + 渠道 + 渠道原始用户键移除一条身份绑定（若存在）。 */
    void removeIdentityLink(String tenantId, String channel, String externalUserKey);

    /**
     * 注册（或覆盖）一条调用者策略（同键 tenantId:scope 重复写入最新胜出），是调用者策略的
     * 单一写入入口（共享真相源）。共享后端实现持久化到独立 kind（与租户 / 应用 / 身份绑定
     * 快照隔离），保证多实例一致；非共享实现只在本实例生效。
     */
    void registerCallerPolicy(CallerPolicy policy);

    /** 按租户 + 调用者范围读取调用者策略；不存在时返回 {@link Optional#empty()}（无调用者门，透传）。 */
    Optional<CallerPolicy> getCallerPolicy(String tenantId, String scope);

    /** 列出当前注册的全部调用者策略（不可变快照）。 */
    List<CallerPolicy> listCallerPolicies();

    /** 按租户 + 调用者范围移除一条调用者策略（若存在）。 */
    void removeCallerPolicy(String tenantId, String scope);

    /**
     * 注册（或覆盖）一条租户配额覆盖（同 tenantId 重复写入最新胜出），是租户配额的单一写入入口
     * （共享真相源）。共享后端实现持久化到独立 kind，保证多实例一致；非共享实现只在本实例生效。
     */
    void registerTenantQuotaConfig(TenantQuotaConfig config);

    /** 按租户读取配额覆盖；未设置时返回 {@link Optional#empty()}（该租户不限额，fail-open）。 */
    Optional<TenantQuotaConfig> getTenantQuotaConfig(String tenantId);

    /** 列出当前注册的全部租户配额覆盖（不可变快照）。 */
    List<TenantQuotaConfig> listTenantQuotaConfigs();

    /** 按租户移除配额覆盖（若存在），该租户回到不限额。 */
    void removeTenantQuotaConfig(String tenantId);

    /**
     * 注册（或覆盖）一条用户级配额覆盖（同 tenantId:userId 重复写入最新胜出），是用户配额的
     * 单一写入入口（共享真相源）。共享后端实现持久化到独立 kind，保证多实例一致；非共享实现只在本实例生效。
     */
    void registerUserQuotaConfig(UserQuotaConfig config);

    /** 按租户 + 用户读取配额覆盖；未设置时返回 {@link Optional#empty()}（该用户不限额，fail-open）。 */
    Optional<UserQuotaConfig> getUserQuotaConfig(String tenantId, String userId);

    /** 列出指定租户下的全部用户级配额覆盖（不可变快照）。 */
    List<UserQuotaConfig> listUserQuotaConfigs(String tenantId);

    /** 按租户 + 用户移除用户级配额覆盖（若存在），该用户回到不限额。 */
    void removeUserQuotaConfig(String tenantId, String userId);

    /**
     * 注册（或覆盖）一条模型目录条目（同逻辑名重复写入最新胜出），是模型目录的单一写入入口
     * （共享真相源）。共享后端实现持久化到独立 kind，保证多实例一致；非共享实现只在本实例生效。
     */
    void registerModelCatalogEntry(io.yunxi.definition.ModelCatalogEntry entry);

    /** 按逻辑名读取模型目录条目；不存在时返回 {@link Optional#empty()}。 */
    Optional<io.yunxi.definition.ModelCatalogEntry> getModelCatalogEntry(String logicalName);

    /** 列出当前注册的全部模型目录条目（不可变快照）。 */
    List<io.yunxi.definition.ModelCatalogEntry> listModelCatalogEntries();

    /** 按逻辑名移除模型目录条目（若存在）；是否被绑定引用由调用方（管理端）先行校验。 */
    void removeModelCatalogEntry(String logicalName);

    /**
     * 注册（或覆盖）一条租户级模型绑定（同租户重复写入最新胜出），是租户模型绑定的单一写入入口
     * （共享真相源）。共享后端实现持久化到独立 kind，保证多实例一致；非共享实现只在本实例生效。
     */
    void registerModelBinding(io.yunxi.definition.ModelBinding binding);

    /** 按租户读取模型绑定；未绑定时返回 {@link Optional#empty()}（回落平台静态路由）。 */
    Optional<io.yunxi.definition.ModelBinding> getModelBinding(String tenantId);

    /** 列出当前注册的全部租户模型绑定（不可变快照）。 */
    List<io.yunxi.definition.ModelBinding> listModelBindings();

    /** 按租户移除模型绑定（若存在），该租户回落平台静态路由。 */
    void removeModelBinding(String tenantId);

    /**
     * 注册（或覆盖）一个 Agent 的长期权限规则集（同 agentId 整份原子替换最新胜出），是 HITL
     * 长期规则账本的单一写入入口（共享真相源）。共享后端实现持久化到独立 kind，保证多实例
     * 一致；非共享实现只在本实例生效。
     */
    void registerPermissionRuleset(AgentPermissionRuleset ruleset);

    /** 按 agentId 读取长期权限规则集；不存在时返回 {@link Optional#empty()}（该 Agent 无账本规则）。 */
    Optional<AgentPermissionRuleset> getPermissionRuleset(String agentId);

    /** 按 agentId 移除长期权限规则集（若存在），该 Agent 回到无账本规则。 */
    void removePermissionRuleset(String agentId);

    /**
     * 注册（或覆盖）一条在线创建的 Agent 定义 head 行（同 agentId 重复写入最新胜出），
     * 是在线定义的单一写入入口（共享真相源）。共享后端实现持久化到独立 kind（与发布包
     * {@code agent_spec} 快照物理隔离，保证多实例一致）；非共享实现只在本实例生效。
     */
    void registerRuntimeAgent(RuntimeAgentDefinition definition);

    /** 按在线 agentId 读取定义 head 行；不存在时返回 {@link Optional#empty()}。 */
    Optional<RuntimeAgentDefinition> findRuntimeAgent(String agentId);

    /** 列出当前注册的全部在线定义 head 行（不可变快照）。 */
    List<RuntimeAgentDefinition> listRuntimeAgents();

    /** 按在线 agentId 移除定义 head 行与全部版本历史（若存在）。 */
    void removeRuntimeAgent(String agentId);

    /** 追加一条在线定义版本历史行（只追加，不覆盖：同版本号重复写入抛 {@link IllegalArgumentException}）。 */
    void registerRuntimeAgentVersion(RuntimeAgentVersion version);

    /** 列出指定在线 agentId 的全部版本历史行（按版本号升序，不可变快照）。 */
    List<RuntimeAgentVersion> listRuntimeAgentVersions(String agentId);

    /**
     * 写入一条能力片段（同租户 + 片段标识 + 版本内容不可变，重复写入不同内容抛异常）。
     * 共享后端持久化到独立 kind，并通过 Agent 族广播与版本栅栏同步其它实例。
     */
    void registerCapabilityFragment(CapabilityFragment fragment);

    /** 按租户 + 片段标识 + 版本读取能力片段；不存在返回 {@link Optional#empty()}。 */
    Optional<CapabilityFragment> findCapabilityFragment(String tenantId, String fragmentId, int version);

    /** 列出指定租户下的全部能力片段版本（按片段标识与版本号排序，不可变快照）。 */
    List<CapabilityFragment> listCapabilityFragments(String tenantId);
}
