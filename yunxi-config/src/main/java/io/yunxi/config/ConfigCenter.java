package io.yunxi.config;

import io.yunxi.definition.AdminCredential;
import io.yunxi.definition.AgentPermissionRuleset;
import io.yunxi.definition.AgentRule;
import io.yunxi.definition.AgentSpec;
import io.yunxi.definition.ApplicationCredential;
import io.yunxi.definition.CallerPolicy;
import io.yunxi.definition.CustomAgentDefinition;
import io.yunxi.definition.CustomAgentVersion;
import io.yunxi.definition.IdentityLink;
import io.yunxi.definition.OrgQuotaConfig;
import io.yunxi.definition.RegisteredApplication;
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
     * 原子条件插入管理员凭证：已存在返回 false 不覆盖（并发创建的 409 判定依据）。
     * 管理员账号按用户名唯一，创建路径必须走本方法而非 {@link #registerAdminCredential(AdminCredential)}
     * 的覆盖语义，防止重名创建把既有口令静默改掉。
     */
    boolean registerAdminCredentialIfAbsent(AdminCredential credential);

    /** 返回全部平台管理员账号（含口令哈希；调用方不得将哈希暴露给服务层之外）。 */
    List<AdminCredential> listAdminCredentials();

    /** 移除管理员凭证（账号删除）：对本实例与共享后端永久生效。 */
    void removeAdminCredential(String username);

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
     * 注册（或覆盖）一条机构聚合配额（同 tenantId:orgId 重复写入最新胜出），是机构配额的
     * 单一写入入口。语义是「该机构下所有用户之和的上限」。共享后端持久化到独立 kind，保证多实例一致。
     */
    void registerOrgQuotaConfig(OrgQuotaConfig config);

    /** 按租户 + 机构读取聚合配额覆盖；未设置时返回 empty（该机构不限额，fail-open）。 */
    Optional<OrgQuotaConfig> getOrgQuotaConfig(String tenantId, String orgId);

    /** 列出指定租户下的全部机构配额覆盖（不可变快照）。 */
    List<OrgQuotaConfig> listOrgQuotaConfigs(String tenantId);

    /** 按租户 + 机构移除机构配额覆盖（若存在），该机构回到不限额。 */
    void removeOrgQuotaConfig(String tenantId, String orgId);

    /** 注册（或覆盖）一条 AI 场景归因策略（key=sceneCode），跨实例持久化与广播。 */
    void registerAiScenePolicy(io.yunxi.definition.AiScenePolicy policy);

    /** 按场景码读取归因策略覆盖；未设置返回 empty。 */
    java.util.Optional<io.yunxi.definition.AiScenePolicy> getAiScenePolicy(String sceneCode);

    /** 列出全部 AI 场景归因策略覆盖（不可变快照）。 */
    List<io.yunxi.definition.AiScenePolicy> listAiScenePolicies();

    /** 移除 AI 场景归因策略覆盖，恢复内置默认归因规则。 */
    void removeAiScenePolicy(String sceneCode);

    /** 注册（或覆盖）一条场景预算配置（key=budgetKey），跨实例持久化与广播。 */
    void registerAiBudgetConfig(io.yunxi.definition.AiBudgetConfig config);

    /** 按 budgetKey 读取场景预算配置；未设置返回 empty。 */
    java.util.Optional<io.yunxi.definition.AiBudgetConfig> getAiBudgetConfig(String budgetKey);

    /** 列出全部场景预算配置（不可变快照）。 */
    List<io.yunxi.definition.AiBudgetConfig> listAiBudgetConfigs();

    /** 移除场景预算配置。 */
    void removeAiBudgetConfig(String budgetKey);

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


    /** 注册（或覆盖）一条租户级工作区规则，是规则配置的单一写入入口（共享真相源）。 */
    void registerAgentRule(AgentRule rule);

    /** 按租户 + 名称读取规则；不存在返回 {@link Optional#empty()}。 */
    Optional<AgentRule> findAgentRule(String tenantId, String name);

    /** 列出指定租户下的全部规则（按名称排序，不可变快照）。 */
    List<AgentRule> listAgentRules(String tenantId);

    /** 按租户 + 名称移除规则（若存在）。 */
    void removeAgentRule(String tenantId, String name);

    /** 注册（或覆盖）一条自定义 Agent head 行，是自由编辑定义的单一写入入口。 */
    void registerCustomAgent(CustomAgentDefinition definition);

    /** 按 agentId 读取自定义 Agent head 行；不存在返回 {@link Optional#empty()}。 */
    Optional<CustomAgentDefinition> findCustomAgent(String agentId);

    /** 列出指定租户下的全部自定义 Agent head 行（不可变快照）。 */
    List<CustomAgentDefinition> listCustomAgents(String tenantId);

    /** 按 agentId 移除自定义 Agent head 行与全部版本历史（若存在）。 */
    void removeCustomAgent(String agentId);

    /** 追加一条自定义 Agent 版本历史行（只追加，同版本不同内容抛 IllegalArgumentException）。 */
    void registerCustomAgentVersion(CustomAgentVersion version);

    /** 列出指定自定义 Agent 的全部版本历史行（按版本号升序，不可变快照）。 */
    List<CustomAgentVersion> listCustomAgentVersions(String agentId);
}
