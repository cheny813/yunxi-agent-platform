package io.yunxi.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.yunxi.config.ConfigCenter;
import io.yunxi.config.ConfigFragment;
import io.yunxi.config.InMemoryConfigCenter;
import io.yunxi.config.TenantAgentAllocation;
import io.yunxi.definition.AgentSpec;
import io.yunxi.definition.AgentSpecValidator;
import io.yunxi.definition.DefaultAgentSpecValidator;
import io.yunxi.definition.RegisteredApplication;
import io.yunxi.definition.Tenant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;

/**
 * {@link AgentDefinitionLoader}：classpath 发布时定义与配置中心内容的同步语义。
 *
 * <p>核心约束有两条，方向相反但必须同时成立：
 * <ul>
 *   <li>发布包中的定义变更<b>必须</b>覆盖配置中心里的旧内容——否则升级后提示词 / 权限模板 / 工具白名单
 *       的修改静默不生效（部署成功但行为没变）；</li>
 *   <li>内容一致时<b>不得</b>写入——多实例滚动重启会让每个实例都发布一次快照，触发无意义的热加载风暴。</li>
 * </ul>
 */
class AgentDefinitionLoaderTest {

    @Test
    void parseFailureModeSkipDoesNotBlockStartup() {
        InMemoryConfigCenter center = new InMemoryConfigCenter();
        AgentSpecValidator alwaysFail = spec -> new AgentSpec.ValidationResult(false, List.of("stub failure"));
        new AgentDefinitionLoader(center, alwaysFail, "skip").load();
        assertTrue(center.listAgentSpecs().isEmpty(), "skip 模式解析失败的定义不得进入配置中心");
    }

    @Test
    void parseFailureModeFailFastThrowsAtStartup() {
        InMemoryConfigCenter center = new InMemoryConfigCenter();
        AgentSpecValidator alwaysFail = spec -> new AgentSpec.ValidationResult(false, List.of("stub failure"));
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> new AgentDefinitionLoader(center, alwaysFail, "fail-fast").load());
        assertTrue(ex.getMessage().contains("stub failure"), "fail-fast 错误必须含原始校验明细");
    }

    @Test
    void publishedDefinitionOverridesStaleConfigCenterCopy() {
        InMemoryConfigCenter center = new InMemoryConfigCenter();
        new AgentDefinitionLoader(center, new DefaultAgentSpecValidator()).load();

        AgentSpec published = firstPublishedSpec(center);
        String agentId = published.identity().agentId();
        center.registerAgentSpec(withDescription(published, "配置中心里的旧版本（升级前）"));

        new AgentDefinitionLoader(center, new DefaultAgentSpecValidator()).load();

        assertEquals(published, center.getAgentSpec(agentId),
                "发布包中的定义应覆盖配置中心里的旧版本，保证升级后行为跟随版本");
    }

    @Test
    void identicalDefinitionIsNotWrittenAgain() {
        InMemoryConfigCenter source = new InMemoryConfigCenter();
        new AgentDefinitionLoader(source, new DefaultAgentSpecValidator()).load();
        Collection<AgentSpec> published = source.listAgentSpecs();

        CountingConfigCenter target = new CountingConfigCenter();
        published.forEach(target::registerAgentSpec);
        int writesBefore = target.writes();

        new AgentDefinitionLoader(target, new DefaultAgentSpecValidator()).load();

        assertEquals(writesBefore, target.writes(),
                "内容一致时应零写入，避免多实例滚动重启反复发布快照触发热加载风暴");
    }

    @Test
    void runtimeDefinedAgentIsLeftUntouched() {
        InMemoryConfigCenter center = new InMemoryConfigCenter();
        AgentSpec runtimeDefined = withId(firstPublishedSpecAfterSeed(center), "runtime-only-agent");
        center.registerAgentSpec(runtimeDefined);

        new AgentDefinitionLoader(center, new DefaultAgentSpecValidator()).load();

        assertEquals(runtimeDefined, center.getAgentSpec("runtime-only-agent"),
                "非发布时定义的 Agent 不属于加载器管辖，不得被改动");
    }

    @Test
    void duplicateAgentIdIsRejected() {
        AgentSpec a = withId(firstPublishedSpecSeed(), "same-id");
        AgentSpec b = withId(withName(a, "另一个名字"), "same-id");

        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> AgentDefinitionLoader.assertGloballyUnique(List.of(a, b)));
        assertTrue(ex.getMessage().contains("agentId"), "错误须指明是 agentId 冲突");
    }

    @Test
    void duplicateAgentNameIsRejected() {
        AgentSpec a = withName(firstPublishedSpecSeed(), "重复名称");
        AgentSpec b = withId(withName(a, "重复名称"), "different-id");

        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> AgentDefinitionLoader.assertGloballyUnique(List.of(a, b)));
        assertTrue(ex.getMessage().contains("agentName"), "错误须指明是 agentName 冲突");
    }

    @Test
    void uniqueDefinitionsPass() {
        AgentSpec a = withId(withName(firstPublishedSpecSeed(), "名称A"), "id-a");
        AgentSpec b = withId(withName(a, "名称B"), "id-b");
        AgentDefinitionLoader.assertGloballyUnique(List.of(a, b));
    }

    @Test
    void loadSpecAndLoadAllSpecsMergePublishedRuntimeDefinitions() {
        InMemoryConfigCenter center = new InMemoryConfigCenter();
        new AgentDefinitionLoader(center, new DefaultAgentSpecValidator()).load();
        int publishedCount = center.listAgentSpecs().size();
        String runtimeId = io.yunxi.definition.RuntimeAgentDefinition.runtimeAgentId("t1", "online");
        AgentSpec onlineSpec = withId(firstPublishedSpecSeed(), runtimeId);
        center.registerRuntimeAgent(new io.yunxi.definition.RuntimeAgentDefinition(
                runtimeId, onlineSpec, io.yunxi.definition.RuntimeAgentDefinition.Status.DRAFT,
                io.yunxi.definition.RuntimeAgentDefinition.Source.ONLINE_CREATED,
                "admin-1", "t1", 0, "2026-01-01T00:00:00Z", "2026-01-01T00:00:00Z", null));
        AgentDefinitionLoader loader = new AgentDefinitionLoader(center, new DefaultAgentSpecValidator());

        // DRAFT 不进读侧：装配不可见。
        assertEquals(Optional.empty(), loader.loadSpec(runtimeId), "草稿不得进入装配");
        assertEquals(publishedCount, loader.loadAllSpecs().size(), "草稿不得混入全量装配");

        // 发布（PUBLISHED）后读侧可见：单读与全量装配都合入在线定义。
        center.registerRuntimeAgent(new io.yunxi.definition.RuntimeAgentDefinition(
                runtimeId, onlineSpec, io.yunxi.definition.RuntimeAgentDefinition.Status.PUBLISHED,
                io.yunxi.definition.RuntimeAgentDefinition.Source.ONLINE_CREATED,
                "admin-1", "t1", 1, "2026-01-01T00:00:00Z", "2026-01-01T00:00:00Z", null));
        assertEquals(Optional.of(onlineSpec), loader.loadSpec(runtimeId),
                "已发布的在线定义须可被单 Agent 精确重建读取");
        assertEquals(publishedCount + 1, loader.loadAllSpecs().size(),
                "已发布的在线定义须合入全量装配");
    }

    @Test
    void archivedDefinitionDoesNotEnterAssembly() {
        InMemoryConfigCenter center = new InMemoryConfigCenter();
        new AgentDefinitionLoader(center, new DefaultAgentSpecValidator()).load();
        int publishedCount = center.listAgentSpecs().size();
        String runtimeId = io.yunxi.definition.RuntimeAgentDefinition.runtimeAgentId("t1", "archived");
        AgentSpec onlineSpec = withId(firstPublishedSpecSeed(), runtimeId);
        center.registerRuntimeAgent(new io.yunxi.definition.RuntimeAgentDefinition(
                runtimeId, onlineSpec, io.yunxi.definition.RuntimeAgentDefinition.Status.ARCHIVED,
                io.yunxi.definition.RuntimeAgentDefinition.Source.ONLINE_CREATED,
                "admin-1", "t1", 2, "2026-01-01T00:00:00Z", "2026-01-02T00:00:00Z", null));
        AgentDefinitionLoader loader = new AgentDefinitionLoader(center, new DefaultAgentSpecValidator());

        assertEquals(Optional.empty(), loader.loadSpec(runtimeId), "归档定义不得进入精确重建");
        assertEquals(publishedCount, loader.loadAllSpecs().size(), "归档定义不得混入全量装配");
    }

    @Test
    void runtimeDefinitionReadFailureFailsOpenToPublishedSpecs() {
        InMemoryConfigCenter seed = new InMemoryConfigCenter();
        new AgentDefinitionLoader(seed, new DefaultAgentSpecValidator()).load();
        List<AgentSpec> published = List.copyOf(seed.listAgentSpecs());
        InMemoryConfigCenter failing = new InMemoryConfigCenter() {
            @Override
            public List<io.yunxi.definition.RuntimeAgentDefinition> listRuntimeAgents() {
                throw new IllegalStateException("config center unavailable");
            }
        };
        published.forEach(failing::registerAgentSpec);

        Logger logger = Logger.getLogger(AgentDefinitionLoader.class.getName());
        List<LogRecord> records = new ArrayList<>();
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                records.add(record);
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        logger.addHandler(handler);
        try {
            Collection<AgentSpec> loaded =
                    new AgentDefinitionLoader(failing, new DefaultAgentSpecValidator()).loadAllSpecs();
            assertEquals(published.size(), loaded.size(), "读取在线定义失败时只保留发布包定义");
        } finally {
            logger.removeHandler(handler);
        }
        assertTrue(records.stream().anyMatch(record -> record.getLevel().intValue() >= Level.WARNING.intValue()
                        && record.getMessage().contains("读取在线创建定义失败")),
                "fail-open 必须记 WARN");
    }

    /** 先跑一次加载以取到真实的 classpath 定义，再据此构造测试用变体。 */
    private AgentSpec firstPublishedSpecSeed() {
        InMemoryConfigCenter center = new InMemoryConfigCenter();
        new AgentDefinitionLoader(center, new DefaultAgentSpecValidator()).load();
        return firstPublishedSpec(center);
    }

    private AgentSpec withName(AgentSpec spec, String name) {
        return new AgentSpec(
                new AgentSpec.Identity(spec.identity().agentId(), name, spec.identity().description()),
                spec.skill(), spec.mcp(), spec.state(), spec.permission(), spec.toolkit(),
                spec.subagents(), spec.sandbox(), spec.schedule(), spec.plan(), spec.intent());
    }

    private AgentSpec firstPublishedSpecAfterSeed(InMemoryConfigCenter center) {
        new AgentDefinitionLoader(center, new DefaultAgentSpecValidator()).load();
        return firstPublishedSpec(center);
    }

    private AgentSpec firstPublishedSpec(InMemoryConfigCenter center) {
        return center.listAgentSpecs().stream()
                .sorted(Comparator.comparing(spec -> spec.identity().agentId()))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("测试依赖 classpath 中至少一份 agent-definitions/*.yml"));
    }

    private AgentSpec withDescription(AgentSpec spec, String description) {
        return new AgentSpec(
                new AgentSpec.Identity(spec.identity().agentId(), spec.identity().name(), description),
                spec.skill(), spec.mcp(), spec.state(), spec.permission(), spec.toolkit(),
                spec.subagents(), spec.sandbox(), spec.schedule(), spec.plan(), spec.intent());
    }

    private AgentSpec withId(AgentSpec spec, String agentId) {
        return new AgentSpec(
                new AgentSpec.Identity(agentId, spec.identity().name(), spec.identity().description()),
                spec.skill(), spec.mcp(), spec.state(), spec.permission(), spec.toolkit(),
                spec.subagents(), spec.sandbox(), spec.schedule(), spec.plan(), spec.intent());
    }

    /** 记录写入次数的配置中心替身，用于断言"零写入"。 */
    private static final class CountingConfigCenter implements ConfigCenter {

        private final InMemoryConfigCenter delegate = new InMemoryConfigCenter();
        private int writes;

        int writes() {
            return writes;
        }

        @Override
        public void registerAgentSpec(AgentSpec spec) {
            writes++;
            delegate.registerAgentSpec(spec);
        }

        @Override
        public void registerFragment(ConfigFragment fragment) {
            delegate.registerFragment(fragment);
        }

        @Override
        public void registerAdminCredential(io.yunxi.definition.AdminCredential credential) {
            delegate.registerAdminCredential(credential);
        }

        @Override
        public java.util.Optional<io.yunxi.definition.AdminCredential> getAdminCredential(String username) {
            return delegate.getAdminCredential(username);
        }

        @Override
        public ConfigFragment getFragment(String id) {
            return delegate.getFragment(id);
        }

        @Override
        public AgentSpec getAgentSpec(String agentId) {
            return delegate.getAgentSpec(agentId);
        }

        @Override
        public Collection<AgentSpec> listAgentSpecs() {
            return delegate.listAgentSpecs();
        }

        @Override
        public void removeAgentSpec(String agentId) {
            delegate.removeAgentSpec(agentId);
        }

        @Override
        public boolean containsAgentSpec(String agentId) {
            return delegate.containsAgentSpec(agentId);
        }

        @Override
        public void registerTenantAllocation(TenantAgentAllocation allocation) {
            delegate.registerTenantAllocation(allocation);
        }

        @Override
        public TenantAgentAllocation getTenantAllocation() {
            return delegate.getTenantAllocation();
        }

        @Override
        public void registerTenant(Tenant tenant) {
            delegate.registerTenant(tenant);
        }

        @Override
        public Optional<Tenant> getTenant(String tenantId) {
            return delegate.getTenant(tenantId);
        }

        @Override
        public List<Tenant> listTenants() {
            return delegate.listTenants();
        }

        @Override
        public void registerApplication(RegisteredApplication application) {
            delegate.registerApplication(application);
        }

        @Override
        public Optional<RegisteredApplication> getApplication(String appId) {
            return delegate.getApplication(appId);
        }

        @Override
        public List<RegisteredApplication> listApplications() {
            return delegate.listApplications();
        }

        @Override
        public void registerCredential(io.yunxi.definition.ApplicationCredential credential) {
            delegate.registerCredential(credential);
        }

        @Override
        public boolean registerCredentialIfAbsent(io.yunxi.definition.ApplicationCredential credential) {
            if (delegate.getCredential(credential.appId(), credential.keyId()).isPresent()) {
                return false;
            }
            delegate.registerCredential(credential);
            return true;
        }

        @Override
        public Optional<io.yunxi.definition.ApplicationCredential> getCredential(String appId, String keyId) {
            return delegate.getCredential(appId, keyId);
        }

        @Override
        public List<io.yunxi.definition.ApplicationCredential> listCredentials(String appId) {
            return delegate.listCredentials(appId);
        }

        @Override
        public void removeCredential(String appId, String keyId) {
            delegate.removeCredential(appId, keyId);
        }

        @Override
        public void registerIdentityLink(io.yunxi.definition.IdentityLink link) {
            delegate.registerIdentityLink(link);
        }

        @Override
        public java.util.Optional<io.yunxi.definition.IdentityLink> getIdentityLink(
                String tenantId, String channel, String externalUserKey) {
            return delegate.getIdentityLink(tenantId, channel, externalUserKey);
        }

        @Override
        public List<io.yunxi.definition.IdentityLink> listIdentityLinks() {
            return delegate.listIdentityLinks();
        }

        @Override
        public void removeIdentityLink(String tenantId, String channel, String externalUserKey) {
            delegate.removeIdentityLink(tenantId, channel, externalUserKey);
        }

        @Override
        public void registerCallerPolicy(io.yunxi.definition.CallerPolicy policy) {
            delegate.registerCallerPolicy(policy);
        }

        @Override
        public java.util.Optional<io.yunxi.definition.CallerPolicy> getCallerPolicy(
                String tenantId, String scope) {
            return delegate.getCallerPolicy(tenantId, scope);
        }

        @Override
        public List<io.yunxi.definition.CallerPolicy> listCallerPolicies() {
            return delegate.listCallerPolicies();
        }

        @Override
        public void removeCallerPolicy(String tenantId, String scope) {
            delegate.removeCallerPolicy(tenantId, scope);
        }

        @Override
        public void registerRuntimeAgent(io.yunxi.definition.RuntimeAgentDefinition definition) {
            delegate.registerRuntimeAgent(definition);
        }

        @Override
        public java.util.Optional<io.yunxi.definition.RuntimeAgentDefinition> findRuntimeAgent(
                String agentId) {
            return delegate.findRuntimeAgent(agentId);
        }

        @Override
        public List<io.yunxi.definition.RuntimeAgentDefinition> listRuntimeAgents() {
            return delegate.listRuntimeAgents();
        }

        @Override
        public void removeRuntimeAgent(String agentId) {
            delegate.removeRuntimeAgent(agentId);
        }

        @Override
        public void registerRuntimeAgentVersion(io.yunxi.definition.RuntimeAgentVersion version) {
            delegate.registerRuntimeAgentVersion(version);
        }

        @Override
        public List<io.yunxi.definition.RuntimeAgentVersion> listRuntimeAgentVersions(String agentId) {
            return delegate.listRuntimeAgentVersions(agentId);
        }

        @Override
        public void registerTenantQuotaConfig(io.yunxi.definition.TenantQuotaConfig config) {
            delegate.registerTenantQuotaConfig(config);
        }

        @Override
        public java.util.Optional<io.yunxi.definition.TenantQuotaConfig> getTenantQuotaConfig(String tenantId) {
            return delegate.getTenantQuotaConfig(tenantId);
        }

        @Override
        public List<io.yunxi.definition.TenantQuotaConfig> listTenantQuotaConfigs() {
            return delegate.listTenantQuotaConfigs();
        }

        @Override
        public void removeTenantQuotaConfig(String tenantId) {
            delegate.removeTenantQuotaConfig(tenantId);
        }

        @Override
        public void registerUserQuotaConfig(io.yunxi.definition.UserQuotaConfig config) {
            delegate.registerUserQuotaConfig(config);
        }

        @Override
        public java.util.Optional<io.yunxi.definition.UserQuotaConfig> getUserQuotaConfig(
                String tenantId, String userId) {
            return delegate.getUserQuotaConfig(tenantId, userId);
        }

        @Override
        public List<io.yunxi.definition.UserQuotaConfig> listUserQuotaConfigs(String tenantId) {
            return delegate.listUserQuotaConfigs(tenantId);
        }

        @Override
        public void removeUserQuotaConfig(String tenantId, String userId) {
            delegate.removeUserQuotaConfig(tenantId, userId);
        }

        @Override
        public void registerPermissionRuleset(io.yunxi.definition.AgentPermissionRuleset ruleset) {
            delegate.registerPermissionRuleset(ruleset);
        }

        @Override
        public java.util.Optional<io.yunxi.definition.AgentPermissionRuleset> getPermissionRuleset(
                String agentId) {
            return delegate.getPermissionRuleset(agentId);
        }

        @Override
        public void removePermissionRuleset(String agentId) {
            delegate.removePermissionRuleset(agentId);
        }

        @Override
        public void registerCapabilityFragment(io.yunxi.definition.CapabilityFragment fragment) {
            delegate.registerCapabilityFragment(fragment);
        }

        @Override
        public java.util.Optional<io.yunxi.definition.CapabilityFragment> findCapabilityFragment(
                String tenantId, String fragmentId, int version) {
            return delegate.findCapabilityFragment(tenantId, fragmentId, version);
        }

        @Override
        public List<io.yunxi.definition.CapabilityFragment> listCapabilityFragments(String tenantId) {
            return delegate.listCapabilityFragments(tenantId);
        }

        @Override
        public void registerModelCatalogEntry(io.yunxi.definition.ModelCatalogEntry entry) {
            delegate.registerModelCatalogEntry(entry);
        }

        @Override
        public java.util.Optional<io.yunxi.definition.ModelCatalogEntry> getModelCatalogEntry(
                String logicalName) {
            return delegate.getModelCatalogEntry(logicalName);
        }

        @Override
        public List<io.yunxi.definition.ModelCatalogEntry> listModelCatalogEntries() {
            return delegate.listModelCatalogEntries();
        }

        @Override
        public void removeModelCatalogEntry(String logicalName) {
            delegate.removeModelCatalogEntry(logicalName);
        }

        @Override
        public void registerModelBinding(io.yunxi.definition.ModelBinding binding) {
            delegate.registerModelBinding(binding);
        }

        @Override
        public java.util.Optional<io.yunxi.definition.ModelBinding> getModelBinding(String tenantId) {
            return delegate.getModelBinding(tenantId);
        }

        @Override
        public List<io.yunxi.definition.ModelBinding> listModelBindings() {
            return delegate.listModelBindings();
        }

        @Override
        public void removeModelBinding(String tenantId) {
            delegate.removeModelBinding(tenantId);
        }
    }
}
