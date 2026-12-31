package io.yunxi.config;

import io.yunxi.definition.ApplicationClaimToken;
import io.yunxi.definition.ApplicationRegistrationRequest;
import io.yunxi.definition.ApplicationRegistrationStatus;
import io.yunxi.definition.AgentPermissionRuleset;
import io.yunxi.definition.AgentRule;
import io.yunxi.definition.AgentSpec;
import io.yunxi.definition.CallerPolicy;
import io.yunxi.definition.CustomAgentDefinition;
import io.yunxi.definition.CustomAgentVersion;
import io.yunxi.definition.IdentityLink;
import io.yunxi.definition.ApplicationCredential;
import io.yunxi.definition.RegisteredApplication;
import io.yunxi.definition.Tenant;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 配置平面。内存版 {@link ConfigCenter}，作为默认实现与测试使用。
 * 解析 {@link AgentSpec} 时复用接口默认 {@link ConfigCenter#resolve}（模型由 ModelRoutingPolicy 按 agentId
 * 路由解析，不在此填充），本类不再重复实现。
 */
public class InMemoryConfigCenter implements ConfigCenter, ApplicationOnboardingStore {

    /** 自助接入申请单表：key=requestId。 */
    private final Map<String, ApplicationRegistrationRequest> registrationRequests = new ConcurrentHashMap<>();
    /** 一次性领取令牌表：key=requestId。 */
    private final Map<String, ApplicationClaimToken> claimTokens = new ConcurrentHashMap<>();
    /** 配置片段表：key=片段 id，value=配置片段。 */
    private final Map<String, ConfigFragment> fragments = new ConcurrentHashMap<>();
    /** 发布包 Agent 定义表：key=agentId，value=Agent 定义。 */
    private final Map<String, AgentSpec> agentSpecs = new ConcurrentHashMap<>();
    /** 租户定义表：key=tenantId，value=租户定义。 */
    private final Map<String, Tenant> tenants = new ConcurrentHashMap<>();
    /** 第三方应用定义表：key=appId，value=应用定义。 */
    private final Map<String, RegisteredApplication> applications = new ConcurrentHashMap<>();
    /** 应用凭证表：key=appId:keyId（即 credential.itemId()），value=凭证。 */
    private final Map<String, ApplicationCredential> credentials = new ConcurrentHashMap<>();
    /** 管理员凭证表：key=用户名，value=口令凭证（BCrypt 哈希）。 */
    private final Map<String, io.yunxi.definition.AdminCredential> adminCredentials = new ConcurrentHashMap<>();
    /** 渠道身份绑定表：key=tenantId:channel:externalUserKey（即 link.itemId()），value=身份绑定。 */
    private final Map<String, IdentityLink> identityLinks = new ConcurrentHashMap<>();
    /** 调用者策略表：key=tenantId:scope（即 policy.itemId()），value=调用者策略。 */
    private final Map<String, CallerPolicy> callerPolicies = new ConcurrentHashMap<>();
    /** 租户配额覆盖表：key=tenantId（即 config.itemId()），value=配额覆盖。 */
    private final Map<String, io.yunxi.definition.TenantQuotaConfig> tenantQuotaConfigs = new ConcurrentHashMap<>();
    /** 用户级配额覆盖表：key=tenantId:userId（即 config.itemId()），value=配额覆盖。 */
    private final Map<String, io.yunxi.definition.UserQuotaConfig> userQuotaConfigs = new ConcurrentHashMap<>();
    /** 机构聚合配额覆盖：key=tenantId:orgId。 */
    private final Map<String, io.yunxi.definition.OrgQuotaConfig> orgQuotaConfigs = new ConcurrentHashMap<>();
    /** AI 场景归因策略覆盖：key=sceneCode。 */
    private final Map<String, io.yunxi.definition.AiScenePolicy> aiScenePolicies = new ConcurrentHashMap<>();
    /** AI 场景预算配置：key=budgetKey。 */
    private final Map<String, io.yunxi.definition.AiBudgetConfig> aiBudgetConfigs = new ConcurrentHashMap<>();
    /** Agent 长期权限规则集表：key=agentId（即 ruleset.itemId()），value=权限规则集。 */
    private final Map<String, AgentPermissionRuleset> permissionRulesets = new ConcurrentHashMap<>();
    /** 模型目录条目表：key=逻辑名（即 entry.itemId()），value=目录条目。 */
    private final Map<String, io.yunxi.definition.ModelCatalogEntry> modelCatalog =
            new ConcurrentHashMap<>();
    /** 租户模型绑定表：key=tenantId（即 binding.itemId()），value=绑定。 */
    private final Map<String, io.yunxi.definition.ModelBinding> modelBindings =
            new ConcurrentHashMap<>();
    /** 工作区规则表：key=tenantId:name（即 rule.itemId()），value=规则记录。 */
    private final Map<String, AgentRule> agentRules = new ConcurrentHashMap<>();
    /** 自定义 Agent head 表：key=agentId，value=定义 head 行。 */
    private final Map<String, CustomAgentDefinition> customAgents = new ConcurrentHashMap<>();
    /** 自定义 Agent 版本历史表：key=agentId:vN，value=不可变版本行。 */
    private final Map<String, CustomAgentVersion> customAgentVersions = new ConcurrentHashMap<>();
    /** 配置片段结构校验器，写入片段表前调用。 */
    private final FragmentValidator validator;
    /** 全局唯一的租户 → Agent 分配快照；volatile 保证写入对读线程即时可见，初始为空分配。 */
    private volatile TenantAgentAllocation allocation = new TenantAgentAllocation(Map.of(), Set.of());
    /** 分配写入互斥锁：保护 allocation 整体替换，避免并发写丢失。 */
    private final Object allocationLock = new Object();

    /** 以自定义片段校验器构造。 */
    public InMemoryConfigCenter(FragmentValidator validator) {
        this.validator = validator;
    }

    /** 使用默认校验器 {@link DefaultFragmentValidator} 构造。 */
    public InMemoryConfigCenter() {
        this(new DefaultFragmentValidator());
    }

    /** 校验后写入片段表（按 id 覆盖）。 */
    @Override
    public void registerFragment(ConfigFragment fragment) {
        validator.validate(fragment);
        fragments.put(fragment.id(), fragment);
    }

    /** 按 id 读取片段；未知 id 抛 {@link IllegalArgumentException}。 */
    @Override
    public ConfigFragment getFragment(String id) {
        ConfigFragment fragment = fragments.get(id);
        if (fragment == null) {
            throw new IllegalArgumentException("unknown fragment: " + id);
        }
        return fragment;
    }

    /** 按 agentId 写入（或覆盖）Agent 定义。 */
    @Override
    public void registerAgentSpec(AgentSpec spec) {
        agentSpecs.put(spec.identity().agentId(), spec);
    }

    /** 按 agentId 读取 Agent 定义；未知 id 抛 {@link IllegalArgumentException}。 */
    @Override
    public AgentSpec getAgentSpec(String agentId) {
        AgentSpec spec = agentSpecs.get(agentId);
        if (spec == null) {
            throw new IllegalArgumentException("unknown agent spec: " + agentId);
        }
        return spec;
    }

    /** 返回全部已注册 Agent 定义（不可变快照）。 */
    @Override
    public Collection<AgentSpec> listAgentSpecs() {
        return List.copyOf(agentSpecs.values());
    }

    /** 按 agentId 移除 Agent 定义（若存在）。 */
    @Override
    public void removeAgentSpec(String agentId) {
        agentSpecs.remove(agentId);
    }

    /** 判断 agentId 是否已注册。 */
    @Override
    public boolean containsAgentSpec(String agentId) {
        return agentSpecs.containsKey(agentId);
    }

    /** 注册（覆盖）租户 → Agent 分配。 */
    @Override
    public void registerTenantAllocation(TenantAgentAllocation allocation) {
        synchronized (allocationLock) {
            this.allocation = allocation;
        }
    }

    /** 读取当前租户 → Agent 分配（未定义时为空分配）。 */
    @Override
    public TenantAgentAllocation getTenantAllocation() {
        return allocation;
    }

    /** 注册（覆盖）租户定义（按 tenantId 覆盖）。 */
    @Override
    public void registerTenant(Tenant tenant) {
        tenants.put(tenant.tenantId(), tenant);
    }

    /** 按 tenantId 读取租户定义；未知返回 empty。 */
    @Override
    public Optional<Tenant> getTenant(String tenantId) {
        return Optional.ofNullable(tenants.get(tenantId));
    }

    /** 返回全部已注册租户定义（不可变快照）。 */
    @Override
    public List<Tenant> listTenants() {
        return List.copyOf(tenants.values());
    }

    /** 注册（覆盖）第三方应用定义（按 appId 覆盖）。 */
    @Override
    public void registerApplication(RegisteredApplication application) {
        applications.put(application.appId(), application);
    }

    /** 按 appId 读取应用定义；未知返回 empty。 */
    @Override
    public Optional<RegisteredApplication> getApplication(String appId) {
        return Optional.ofNullable(applications.get(appId));
    }

    /** 返回全部已注册应用定义（不可变快照）。 */
    @Override
    public List<RegisteredApplication> listApplications() {
        return List.copyOf(applications.values());
    }

    /** 注册（覆盖）应用凭证（按 appId:keyId 覆盖）。 */
    @Override
    public void registerCredential(ApplicationCredential credential) {
        credentials.put(credential.itemId(), credential);
    }

    /** 原子插入凭证（ConcurrentHashMap.putIfAbsent，已存在返回 false）。 */
    @Override
    public boolean registerCredentialIfAbsent(ApplicationCredential credential) {
        return credentials.putIfAbsent(credential.itemId(), credential) == null;
    }

    /** 按 appId + keyId 读取凭证；未知返回 empty。 */
    @Override
    public Optional<ApplicationCredential> getCredential(String appId, String keyId) {
        return Optional.ofNullable(credentials.get(appId + ":" + keyId));
    }

    /** 返回某应用名下全部凭证（不可变快照）。 */
    @Override
    public List<ApplicationCredential> listCredentials(String appId) {
        String prefix = appId + ":";
        return credentials.entrySet().stream()
                .filter(e -> e.getKey().startsWith(prefix))
                .map(java.util.Map.Entry::getValue)
                .collect(java.util.stream.Collectors.toUnmodifiableList());
    }

    /** 移除一条凭证（若存在）。 */
    @Override
    public void removeCredential(String appId, String keyId) {
        credentials.remove(appId + ":" + keyId);
    }

    /** 注册（或覆盖）平台管理员口令凭证（按用户名覆盖，最新胜出）。 */
    @Override
    public void registerAdminCredential(io.yunxi.definition.AdminCredential credential) {
        adminCredentials.put(credential.username(), credential);
    }

    /** 按用户名读取管理员口令凭证；不存在返回 {@link Optional#empty()}。 */
    @Override
    public Optional<io.yunxi.definition.AdminCredential> getAdminCredential(String username) {
        return Optional.ofNullable(adminCredentials.get(username));
    }

    /** 原子条件插入管理员凭证：已存在返回 false 不覆盖。 */
    @Override
    public boolean registerAdminCredentialIfAbsent(io.yunxi.definition.AdminCredential credential) {
        return adminCredentials.putIfAbsent(credential.username(), credential) == null;
    }

    /** 返回全部平台管理员账号（不可变快照）。 */
    @Override
    public List<io.yunxi.definition.AdminCredential> listAdminCredentials() {
        return List.copyOf(adminCredentials.values());
    }

    /** 移除管理员凭证（若存在）。 */
    @Override
    public void removeAdminCredential(String username) {
        adminCredentials.remove(username);
    }

    /** 注册（覆盖）渠道身份绑定（按 tenantId:channel:externalUserKey 复合键覆盖，最新胜出）。 */
    @Override
    public void registerIdentityLink(IdentityLink link) {
        identityLinks.put(link.itemId(), link);
    }

    /** 按租户 + 渠道 + 渠道原始用户键读取身份绑定；未知返回 empty。 */
    @Override
    public Optional<IdentityLink> getIdentityLink(String tenantId, String channel,
            String externalUserKey) {
        return Optional.ofNullable(identityLinks.get(tenantId + ":" + channel + ":" + externalUserKey));
    }

    /** 返回全部已注册身份绑定（不可变快照）。 */
    @Override
    public List<IdentityLink> listIdentityLinks() {
        return List.copyOf(identityLinks.values());
    }

    /** 按租户 + 渠道 + 渠道原始用户键移除身份绑定（若存在）。 */
    @Override
    public void removeIdentityLink(String tenantId, String channel, String externalUserKey) {
        identityLinks.remove(tenantId + ":" + channel + ":" + externalUserKey);
    }

    /** 注册（覆盖）调用者策略（按 tenantId:scope 复合键覆盖，最新胜出）。 */
    @Override
    public void registerCallerPolicy(io.yunxi.definition.CallerPolicy policy) {
        callerPolicies.put(policy.itemId(), policy);
    }

    /** 按租户 + 调用者范围读取调用者策略；未知返回 empty（无调用者门，透传）。 */
    @Override
    public Optional<io.yunxi.definition.CallerPolicy> getCallerPolicy(String tenantId, String scope) {
        return Optional.ofNullable(callerPolicies.get(tenantId + ":" + scope));
    }

    /** 返回全部已注册调用者策略（不可变快照）。 */
    @Override
    public List<io.yunxi.definition.CallerPolicy> listCallerPolicies() {
        return List.copyOf(callerPolicies.values());
    }

    /** 按租户 + 调用者范围移除调用者策略（若存在）。 */
    @Override
    public void removeCallerPolicy(String tenantId, String scope) {
        callerPolicies.remove(tenantId + ":" + scope);
    }

    /** 注册（覆盖）租户配额覆盖（按 tenantId 覆盖，最新胜出）。 */
    @Override
    public void registerTenantQuotaConfig(io.yunxi.definition.TenantQuotaConfig config) {
        tenantQuotaConfigs.put(config.itemId(), config);
    }

    /** 按租户读取配额覆盖；未设置返回 empty（不限额，fail-open）。 */
    @Override
    public Optional<io.yunxi.definition.TenantQuotaConfig> getTenantQuotaConfig(String tenantId) {
        return Optional.ofNullable(tenantQuotaConfigs.get(tenantId));
    }

    /** 返回全部租户配额覆盖（不可变快照）。 */
    @Override
    public List<io.yunxi.definition.TenantQuotaConfig> listTenantQuotaConfigs() {
        return List.copyOf(tenantQuotaConfigs.values());
    }

    /** 按租户移除配额覆盖（若存在），该租户回到不限额。 */
    @Override
    public void removeTenantQuotaConfig(String tenantId) {
        tenantQuotaConfigs.remove(tenantId);
    }

    /** 注册（覆盖）用户级配额覆盖（按 tenantId:userId 覆盖，最新胜出）。 */
    @Override
    public void registerUserQuotaConfig(io.yunxi.definition.UserQuotaConfig config) {
        userQuotaConfigs.put(config.itemId(), config);
    }

    /** 按租户 + 用户读取配额覆盖；未设置返回 empty（不限额，fail-open）。 */
    @Override
    public Optional<io.yunxi.definition.UserQuotaConfig> getUserQuotaConfig(String tenantId, String userId) {
        return Optional.ofNullable(userQuotaConfigs.get(tenantId + ":" + userId));
    }

    /** 列出指定租户下的全部用户级配额覆盖（不可变快照）。 */
    @Override
    public List<io.yunxi.definition.UserQuotaConfig> listUserQuotaConfigs(String tenantId) {
        return userQuotaConfigs.values().stream()
                .filter(config -> config.tenantId().equals(tenantId))
                .toList();
    }

    /** 按租户 + 用户移除用户级配额覆盖（若存在），该用户回到不限额。 */
    @Override
    public void removeUserQuotaConfig(String tenantId, String userId) {
        userQuotaConfigs.remove(tenantId + ":" + userId);
    }

    /** 注册（覆盖）机构聚合配额（按 tenantId:orgId 覆盖，最新胜出）。 */
    @Override
    public void registerOrgQuotaConfig(io.yunxi.definition.OrgQuotaConfig config) {
        orgQuotaConfigs.put(config.itemId(), config);
    }

    /** 按租户 + 机构读取聚合配额；未设置返回 empty（不限额，fail-open）。 */
    @Override
    public Optional<io.yunxi.definition.OrgQuotaConfig> getOrgQuotaConfig(String tenantId, String orgId) {
        return Optional.ofNullable(orgQuotaConfigs.get(tenantId + ":" + orgId));
    }

    /** 列出指定租户下的全部机构配额覆盖（不可变快照）。 */
    @Override
    public List<io.yunxi.definition.OrgQuotaConfig> listOrgQuotaConfigs(String tenantId) {
        return orgQuotaConfigs.values().stream()
                .filter(config -> config.tenantId().equals(tenantId))
                .toList();
    }

    /** 按租户 + 机构移除配额覆盖（若存在），该机构回到不限额。 */
    @Override
    public void removeOrgQuotaConfig(String tenantId, String orgId) {
        orgQuotaConfigs.remove(tenantId + ":" + orgId);
    }

    /** 注册（覆盖）AI 场景归因策略（按 sceneCode 覆盖）。 */
    @Override
    public void registerAiScenePolicy(io.yunxi.definition.AiScenePolicy policy) {
        aiScenePolicies.put(policy.itemId(), policy);
    }

    @Override
    public java.util.Optional<io.yunxi.definition.AiScenePolicy> getAiScenePolicy(String sceneCode) {
        return Optional.ofNullable(aiScenePolicies.get(sceneCode));
    }

    @Override
    public java.util.List<io.yunxi.definition.AiScenePolicy> listAiScenePolicies() {
        return aiScenePolicies.values().stream().toList();
    }

    @Override
    public void removeAiScenePolicy(String sceneCode) {
        aiScenePolicies.remove(sceneCode);
    }

    /** 注册（覆盖）AI 场景预算配置（按 budgetKey 覆盖）。 */
    @Override
    public void registerAiBudgetConfig(io.yunxi.definition.AiBudgetConfig config) {
        aiBudgetConfigs.put(config.itemId(), config);
    }

    @Override
    public java.util.Optional<io.yunxi.definition.AiBudgetConfig> getAiBudgetConfig(String budgetKey) {
        return Optional.ofNullable(aiBudgetConfigs.get(budgetKey));
    }

    @Override
    public java.util.List<io.yunxi.definition.AiBudgetConfig> listAiBudgetConfigs() {
        return aiBudgetConfigs.values().stream().toList();
    }

    @Override
    public void removeAiBudgetConfig(String budgetKey) {
        aiBudgetConfigs.remove(budgetKey);
    }

    /** 注册（覆盖）模型目录条目（按逻辑名覆盖，最新胜出）。 */
    @Override
    public void registerModelCatalogEntry(io.yunxi.definition.ModelCatalogEntry entry) {
        modelCatalog.put(entry.itemId(), entry);
    }

    /** 按逻辑名读取模型目录条目；未注册返回 empty。 */
    @Override
    public Optional<io.yunxi.definition.ModelCatalogEntry> getModelCatalogEntry(String logicalName) {
        return Optional.ofNullable(modelCatalog.get(logicalName));
    }

    /** 返回全部模型目录条目（不可变快照）。 */
    @Override
    public List<io.yunxi.definition.ModelCatalogEntry> listModelCatalogEntries() {
        return List.copyOf(modelCatalog.values());
    }

    /** 按逻辑名移除模型目录条目（若存在）。 */
    @Override
    public void removeModelCatalogEntry(String logicalName) {
        modelCatalog.remove(logicalName);
    }

    /** 注册（覆盖）租户级模型绑定（按租户覆盖，最新胜出）。 */
    @Override
    public void registerModelBinding(io.yunxi.definition.ModelBinding binding) {
        modelBindings.put(binding.itemId(), binding);
    }

    /** 按租户读取模型绑定；未绑定返回 empty（回落平台静态路由）。 */
    @Override
    public Optional<io.yunxi.definition.ModelBinding> getModelBinding(String tenantId) {
        return Optional.ofNullable(modelBindings.get(tenantId));
    }

    /** 返回全部租户模型绑定（不可变快照）。 */
    @Override
    public List<io.yunxi.definition.ModelBinding> listModelBindings() {
        return List.copyOf(modelBindings.values());
    }

    /** 按租户移除模型绑定（若存在），该租户回落平台静态路由。 */
    @Override
    public void removeModelBinding(String tenantId) {
        modelBindings.remove(tenantId);
    }

    /** 注册（覆盖）Agent 长期权限规则集（按 agentId 整份原子替换，最新胜出）。 */
    @Override
    public void registerPermissionRuleset(AgentPermissionRuleset ruleset) {
        permissionRulesets.put(ruleset.itemId(), ruleset);
    }

    /** 按 agentId 读取长期权限规则集；未设置返回 empty（该 Agent 无账本规则）。 */
    @Override
    public Optional<AgentPermissionRuleset> getPermissionRuleset(String agentId) {
        return Optional.ofNullable(permissionRulesets.get(agentId));
    }

    /** 按 agentId 移除长期权限规则集（若存在），该 Agent 回到无账本规则。 */
    @Override
    public void removePermissionRuleset(String agentId) {
        permissionRulesets.remove(agentId);
    }

    /** 注册（覆盖）工作区规则（按复合键覆盖，最新胜出）。 */
    @Override
    public void registerAgentRule(AgentRule rule) {
        agentRules.put(rule.itemId(), rule);
    }

    /** 按租户 + 名称读取规则；未知返回 empty。 */
    @Override
    public Optional<AgentRule> findAgentRule(String tenantId, String name) {
        return Optional.ofNullable(agentRules.get(tenantId + ":" + name));
    }

    /** 返回指定租户下的全部规则（按名称排序）。 */
    @Override
    public List<AgentRule> listAgentRules(String tenantId) {
        return agentRules.values().stream()
                .filter(rule -> rule.tenantId().equals(tenantId))
                .sorted(java.util.Comparator.comparing(AgentRule::name))
                .toList();
    }

    /** 按租户 + 名称移除规则（若存在）。 */
    @Override
    public void removeAgentRule(String tenantId, String name) {
        agentRules.remove(tenantId + ":" + name);
    }

    /** 注册（覆盖）自定义 Agent head 行（按 agentId 覆盖，最新胜出）。 */
    @Override
    public void registerCustomAgent(CustomAgentDefinition definition) {
        customAgents.put(definition.agentId(), definition);
    }

    /** 按 agentId 读取自定义 Agent head 行；未知返回 empty。 */
    @Override
    public Optional<CustomAgentDefinition> findCustomAgent(String agentId) {
        return Optional.ofNullable(customAgents.get(agentId));
    }

    /** 返回指定租户下的全部自定义 Agent head 行（按 agentId 排序）。 */
    @Override
    public List<CustomAgentDefinition> listCustomAgents(String tenantId) {
        return customAgents.values().stream()
                .filter(definition -> definition.tenantId().equals(tenantId))
                .sorted(java.util.Comparator.comparing(CustomAgentDefinition::agentId))
                .toList();
    }

    /** 移除自定义 Agent head 行与全部版本历史。 */
    @Override
    public void removeCustomAgent(String agentId) {
        customAgents.remove(agentId);
        customAgentVersions.keySet().removeIf(id -> id.startsWith(agentId + ":v"));
    }

    /** 追加自定义 Agent 版本历史行；同键不同内容拒绝。 */
    @Override
    public void registerCustomAgentVersion(CustomAgentVersion version) {
        CustomAgentVersion prior = customAgentVersions.putIfAbsent(version.itemId(), version);
        if (prior != null && !prior.equals(version)) {
            throw new IllegalArgumentException("自定义 Agent 版本内容不可变（同版本内容不同）: " + version.itemId());
        }
    }

    /** 返回指定自定义 Agent 的全部版本行（按版本号升序）。 */
    @Override
    public List<CustomAgentVersion> listCustomAgentVersions(String agentId) {
        return customAgentVersions.values().stream()
                .filter(version -> version.agentId().equals(agentId))
                .sorted(java.util.Comparator.comparingInt(CustomAgentVersion::version))
                .toList();
    }

    /** 原子插入申请单；同 requestId 已存在时不覆盖。 */
    @Override
    public boolean insertRequestIfAbsent(ApplicationRegistrationRequest request) {
        return registrationRequests.putIfAbsent(request.requestId(), request) == null;
    }

    /** 按申请单号读取申请单。 */
    @Override
    public Optional<ApplicationRegistrationRequest> getRequest(String requestId) {
        return Optional.ofNullable(registrationRequests.get(requestId));
    }

    /** 列示全部申请单（按创建时间倒序）。 */
    @Override
    public List<ApplicationRegistrationRequest> listRequests() {
        return registrationRequests.values().stream()
                .sorted(java.util.Comparator.comparing(ApplicationRegistrationRequest::createdAt).reversed())
                .toList();
    }

    /** 仅当当前状态等于期望状态时原子流转。 */
    @Override
    public boolean compareAndSetRequestStatus(String requestId, ApplicationRegistrationStatus expected,
            ApplicationRegistrationRequest updated) {
        java.util.concurrent.atomic.AtomicBoolean changed = new java.util.concurrent.atomic.AtomicBoolean(false);
        registrationRequests.computeIfPresent(requestId, (id, current) -> {
            if (current.status() == expected) {
                changed.set(true);
                return updated;
            }
            return current;
        });
        return changed.get();
    }

    /** 保存或重签领取令牌（仅存 hash）。 */
    @Override
    public void saveClaimToken(ApplicationClaimToken token) {
        claimTokens.put(token.requestId(), token);
    }

    /** 按申请单号读取领取令牌。 */
    @Override
    public Optional<ApplicationClaimToken> getClaimToken(String requestId) {
        return Optional.ofNullable(claimTokens.get(requestId));
    }

    /** 仅当令牌未消费且 hash 匹配时原子标记消费。 */
    @Override
    public boolean consumeClaimToken(String requestId, String tokenHash) {
        java.util.concurrent.atomic.AtomicBoolean consumed = new java.util.concurrent.atomic.AtomicBoolean(false);
        claimTokens.computeIfPresent(requestId, (id, current) -> {
            if (!current.consumed() && MessageDigest.isEqual(
                    tokenHash.getBytes(StandardCharsets.UTF_8),
                    current.tokenHash().getBytes(StandardCharsets.UTF_8))) {
                consumed.set(true);
                return current.consume();
            }
            return current;
        });
        return consumed.get();
    }
}
