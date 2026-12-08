package io.yunxi.config;

import io.yunxi.definition.AgentSpec;
import io.yunxi.definition.CallerPolicy;
import io.yunxi.definition.IdentityLink;
import io.yunxi.definition.ApplicationCredential;
import io.yunxi.definition.RegisteredApplication;
import io.yunxi.definition.Tenant;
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
public class InMemoryConfigCenter implements ConfigCenter {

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
    /** 渠道身份绑定表：key=tenantId:channel:externalUserKey（即 link.itemId()），value=身份绑定。 */
    private final Map<String, IdentityLink> identityLinks = new ConcurrentHashMap<>();
    /** 调用者策略表：key=tenantId:scope（即 policy.itemId()），value=调用者策略。 */
    private final Map<String, CallerPolicy> callerPolicies = new ConcurrentHashMap<>();
    /** 在线定义 head 行表：key=在线 agentId，value=定义 head 行（与发布包 agentSpecs 物理隔离）。 */
    private final Map<String, io.yunxi.definition.RuntimeAgentDefinition> runtimeAgents =
            new ConcurrentHashMap<>();
    /** 在线定义版本历史表：key=agentId:vN（即 version.itemId()），value=版本行（只追加、不覆盖）。 */
    private final Map<String, io.yunxi.definition.RuntimeAgentVersion> runtimeAgentVersions =
            new ConcurrentHashMap<>();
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

    /** 注册（覆盖）在线创建 Agent 定义 head 行（按 agentId 覆盖，最新胜出）。 */
    @Override
    public void registerRuntimeAgent(io.yunxi.definition.RuntimeAgentDefinition definition) {
        runtimeAgents.put(definition.agentId(), definition);
    }

    /** 按在线 agentId 读取定义 head 行；未知返回 empty。 */
    @Override
    public Optional<io.yunxi.definition.RuntimeAgentDefinition> findRuntimeAgent(String agentId) {
        return Optional.ofNullable(runtimeAgents.get(agentId));
    }

    /** 返回全部在线定义 head 行（不可变快照）。 */
    @Override
    public List<io.yunxi.definition.RuntimeAgentDefinition> listRuntimeAgents() {
        return List.copyOf(runtimeAgents.values());
    }

    /** 按在线 agentId 移除 head 行与全部版本历史（若存在）。 */
    @Override
    public void removeRuntimeAgent(String agentId) {
        runtimeAgents.remove(agentId);
        runtimeAgentVersions.keySet().removeIf(id -> id.startsWith(agentId + ":v"));
    }

    /** 追加在线定义版本历史行（同版本号重复写入抛 IllegalArgumentException，历史只追加）。 */
    @Override
    public void registerRuntimeAgentVersion(io.yunxi.definition.RuntimeAgentVersion version) {
        if (runtimeAgentVersions.putIfAbsent(version.itemId(), version) != null) {
            throw new IllegalArgumentException("版本历史行已存在（只追加，不覆盖）: " + version.itemId());
        }
    }

    /** 返回指定在线 agentId 的全部版本历史行（按版本号升序，不可变快照）。 */
    @Override
    public List<io.yunxi.definition.RuntimeAgentVersion> listRuntimeAgentVersions(String agentId) {
        return runtimeAgentVersions.values().stream()
                .filter(v -> v.agentId().equals(agentId))
                .sorted(java.util.Comparator.comparingInt(io.yunxi.definition.RuntimeAgentVersion::version))
                .collect(java.util.stream.Collectors.toUnmodifiableList());
    }
}
