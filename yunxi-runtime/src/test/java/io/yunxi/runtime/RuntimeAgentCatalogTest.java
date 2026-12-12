package io.yunxi.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.yunxi.config.ConfigCenter;
import io.yunxi.config.InMemoryConfigCenter;
import io.yunxi.definition.AgentSpec;
import io.yunxi.definition.DefaultAgentSpecValidator;
import io.yunxi.definition.RuntimeAgentDefinition;
import io.yunxi.observability.AuditEvent;
import io.yunxi.observability.AuditSink;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/**
 * 在线创建 Agent 管线（模板派生 → 发布门禁 → 版本化 → 回滚）的行为验证。
 *
 * <p>覆盖管线安全不变量：能力继承不可扩权（overrides 白名单 + 技能子集仅可裁剪）、
 * MCP 订阅只引用已注册服务（派生期与发布门禁各查一次）、execute 放行须绑定真实沙箱、
 * 管线启动须共享存储 + 审计齐备（缺一 fail-fast）。发布后读侧合入（装配可见）另见
 * {@code AgentDefinitionLoaderTest}。</p>
 */
class RuntimeAgentCatalogTest {

    private final RecordingAuditSink auditSink = new RecordingAuditSink();
    private final AtomicReference<Set<String>> mcpServers =
            new AtomicReference<>(Set.of("mcp-a", "mcp-b"));

    /** 测试用共享存储：InMemory 后端 + 共享标记（生产为 Jdbc 后端，恒 true）。 */
    private static ConfigCenter sharedCenter() {
        return new InMemoryConfigCenter() {
            @Override
            public boolean isSharedAcrossInstances() {
                return true;
            }
        };
    }

    private RuntimeAgentCatalog catalog(ConfigCenter center) {
        return new RuntimeAgentCatalog(
                center,
                new DefaultAgentSpecValidator(),
                mcpServers::get,
                auditSink);
    }

    private static AgentSpec templateSpec() {
        return new AgentSpec(
                new AgentSpec.Identity("template-1", "Template One", "模板职责描述"),
                new AgentSpec.SkillConfig(List.of("s1", "s2"), AgentSpec.SkillMode.WHITELIST),
                new AgentSpec.McpConfig(List.of("mcp-a")),
                null,
                new AgentSpec.PermissionConfig(null, null, List.of("tool1", "tool2"), null),
                null,
                null,
                null,
                null,
                null);
    }

    private static RuntimeAgentCatalog.DeriveRequest deriveRequest(String localName, List<String> skills) {
        return new RuntimeAgentCatalog.DeriveRequest(
                "template-1", "t1", localName, "派生助手", "派生职责描述", skills, List.of(), "admin-1");
    }

    @Test
    void deriveCreatesDraftInheritingTemplateCapabilities() {
        ConfigCenter center = sharedCenter();
        center.registerAgentSpec(templateSpec());
        RuntimeAgentCatalog catalog = catalog(center);

        RuntimeAgentDefinition draft = catalog.derive(deriveRequest("helper", List.of("s1")));

        assertEquals(RuntimeAgentDefinition.runtimeAgentId("t1", "helper"), draft.agentId());
        assertEquals(RuntimeAgentDefinition.Status.DRAFT, draft.status());
        assertEquals(RuntimeAgentDefinition.Source.ONLINE_CREATED, draft.source());
        assertEquals("t1", draft.tenantId());
        assertEquals("admin-1", draft.createdBy());
        // 身份段为白名单 override：展示名与职责描述取请求值，agentId 取在线命名空间。
        assertEquals("派生助手", draft.spec().identity().name());
        assertEquals("派生职责描述", draft.spec().identity().description());
        // 能力段全部原样继承（派生不接受能力段的任何 override，结构上不可扩权）。
        assertEquals(List.of("tool1", "tool2"), draft.spec().permission().allowedTools());
        assertEquals(List.of("mcp-a"), draft.spec().mcp().servers());
        assertEquals(List.of("s1"), draft.spec().skill().skills());
        assertEquals("helper", draft.localName());
    }

    @Test
    void deriveBuildsFrameworkCompatibleRuntimeAgentId() {
        // 在线 agentId 须是框架合法身份段（[A-Za-z0-9._-]+）：该 id 会写入框架 agentId 槽位，
        // 进文件系统命名空间与状态目录路径，冒号等字符在框架侧非法且 Windows 路径不安全。
        ConfigCenter center = sharedCenter();
        center.registerAgentSpec(templateSpec());
        RuntimeAgentCatalog catalog = catalog(center);

        RuntimeAgentDefinition draft = catalog.derive(deriveRequest("helper", List.of("s1")));

        assertEquals("runtime.t1.helper", draft.agentId());
        assertEquals("t1", draft.tenantId());
        assertEquals("helper", draft.localName());
    }

    @Test
    void deriveRejectsTenantIdContainingIdSeparator() {
        ConfigCenter center = sharedCenter();
        center.registerAgentSpec(templateSpec());
        RuntimeAgentCatalog catalog = catalog(center);

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> catalog.derive(new RuntimeAgentCatalog.DeriveRequest(
                        "template-1", "t.1", "helper", "名", "职责", List.of(), List.of(), "admin-1")));
        assertTrue(e.getMessage().contains("tenantId"),
                "tenantId 含身份分隔符会使 agentId 段解析歧义，须派生期拒绝: " + e.getMessage());
    }

    @Test
    void deriveRejectsLocalNameOutsideFrameworkIdCharset() {
        ConfigCenter center = sharedCenter();
        center.registerAgentSpec(templateSpec());
        RuntimeAgentCatalog catalog = catalog(center);

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> catalog.derive(new RuntimeAgentCatalog.DeriveRequest(
                        "template-1", "t1", "help:er", "名", "职责", List.of(), List.of(), "admin-1")));
        assertTrue(e.getMessage().contains("localName"),
                "localName 含框架身份段非法字符（如冒号）须派生期拒绝: " + e.getMessage());
    }

    @Test
    void deriveRejectsSkillTrimOutsideTemplateWhitelist() {
        ConfigCenter center = sharedCenter();
        center.registerAgentSpec(templateSpec());
        RuntimeAgentCatalog catalog = catalog(center);

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> catalog.derive(deriveRequest("helper", List.of("s1", "other-skill"))));
        assertTrue(e.getMessage().contains("other-skill"),
                "越出模板白名单的技能裁剪必须被点名拒绝，防止派生定义扩权");
    }

    @Test
    void deriveRejectsSkillTrimOnNonWhitelistTemplate() {
        ConfigCenter center = sharedCenter();
        center.registerAgentSpec(new AgentSpec(
                new AgentSpec.Identity("template-1", "Template One", "模板职责描述"),
                new AgentSpec.SkillConfig(List.of("s1"), AgentSpec.SkillMode.BLACKLIST),
                null, null,
                new AgentSpec.PermissionConfig(null, null, List.of("tool1"), null),
                null, null, null, null, null));
        RuntimeAgentCatalog catalog = catalog(center);

        assertThrows(IllegalArgumentException.class,
                () -> catalog.derive(deriveRequest("helper", List.of("s1"))),
                "黑名单 / 全开模式的模板无法表达子集语义，裁剪请求一律 fail-closed 拒绝");
    }

    @Test
    void deriveRejectsUnknownMcpServer() {
        ConfigCenter center = sharedCenter();
        center.registerAgentSpec(templateSpec());
        mcpServers.set(Set.of("mcp-b"));
        RuntimeAgentCatalog catalog = catalog(center);

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> catalog.derive(deriveRequest("helper", null)));
        assertTrue(e.getMessage().contains("mcp-a"),
                "MCP 订阅引用未注册服务必须在派生期被点名拒绝");
    }

    @Test
    void deriveRejectsExecuteWithoutSandbox() {
        ConfigCenter center = sharedCenter();
        center.registerAgentSpec(new AgentSpec(
                new AgentSpec.Identity("template-1", "Template One", "模板职责描述"),
                null, null, null,
                new AgentSpec.PermissionConfig(null, null, List.of("execute"), null),
                null, null, null, null, null));
        RuntimeAgentCatalog catalog = catalog(center);

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> catalog.derive(deriveRequest("helper", null)));
        assertTrue(e.getMessage().contains("sandbox"),
                "execute 放行而无真实沙箱绑定的派生必须被拒绝");
    }

    @Test
    void deriveRejectsDuplicateLocalName() {
        ConfigCenter center = sharedCenter();
        center.registerAgentSpec(templateSpec());
        RuntimeAgentCatalog catalog = catalog(center);
        catalog.derive(deriveRequest("helper", null));

        assertThrows(IllegalArgumentException.class,
                () -> catalog.derive(deriveRequest("helper", null)),
                "同租户下重复 localName 必须拒绝，在线 agentId 是寻址键");
    }

    @Test
    void publishRequiresDraftAndWritesVersionHistory() {
        ConfigCenter center = sharedCenter();
        center.registerAgentSpec(templateSpec());
        RuntimeAgentCatalog catalog = catalog(center);
        RuntimeAgentDefinition draft = catalog.derive(deriveRequest("helper", null));

        RuntimeAgentDefinition published = catalog.publish(draft.agentId(), "admin-1", "首次发布");

        assertEquals(RuntimeAgentDefinition.Status.PUBLISHED, published.status());
        assertEquals(1, published.version());
        List<io.yunxi.definition.RuntimeAgentVersion> history =
                center.listRuntimeAgentVersions(draft.agentId());
        assertEquals(1, history.size(), "发布固化一条不可变版本历史行");
        assertEquals(1, history.get(0).version());
        assertEquals("首次发布", history.get(0).note());
        // 发布成功应有派生与发布两条审计事件。
        assertTrue(auditSink.types.contains("runtime_agent.created"));
        assertTrue(auditSink.types.contains("runtime_agent.published"));
    }

    @Test
    void publishRejectsWhenMcpServerUnregisteredAtGate() {
        ConfigCenter center = sharedCenter();
        center.registerAgentSpec(templateSpec());
        RuntimeAgentCatalog catalog = catalog(center);
        RuntimeAgentDefinition draft = catalog.derive(deriveRequest("helper", null));

        // 派生之后、发布之前模板引用的 MCP server 被注销：发布门禁须重跑校验并拒绝。
        mcpServers.set(Set.of());

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> catalog.publish(draft.agentId(), "admin-1", null));
        assertTrue(e.getMessage().contains("mcp-a"), "发布门禁须重新点名缺失的 MCP 服务");
        assertEquals(RuntimeAgentDefinition.Status.DRAFT,
                center.findRuntimeAgent(draft.agentId()).orElseThrow().status(),
                "被拒绝的发布不得改变 head 状态");
    }

    @Test
    void rollbackRestoresHistoricalSpec() {
        ConfigCenter center = sharedCenter();
        center.registerAgentSpec(templateSpec());
        RuntimeAgentCatalog catalog = catalog(center);
        RuntimeAgentDefinition published = catalog.publish(
                catalog.derive(deriveRequest("helper", null)).agentId(), "admin-1", "首次发布");

        // 模拟 head 被改写为异常内容（多实例并发缺陷 / 人为误操作），回滚须恢复到历史版本。
        AgentSpec tampered = new AgentSpec(
                new AgentSpec.Identity(published.agentId(), "被篡改", "被篡改描述"),
                published.spec().skill(), published.spec().mcp(), published.spec().state(),
                published.spec().permission(), published.spec().toolkit(), published.spec().subagents(),
                published.spec().sandbox(), published.spec().schedule(), published.spec().plan(),
                published.spec().intent(), published.spec().a2ui(), published.spec().generate());
        center.registerRuntimeAgent(new RuntimeAgentDefinition(
                published.agentId(), tampered, RuntimeAgentDefinition.Status.PUBLISHED,
                RuntimeAgentDefinition.Source.ONLINE_CREATED, "admin-1", "t1", 1,
                published.createdAt(), Instant.now().toString(), published.compilation()));

        RuntimeAgentDefinition restored = catalog.rollback(published.agentId(), 1, "admin-1", "恢复误改");

        assertEquals(published.spec(), restored.spec(), "回滚须把 head 恢复为历史版本固化内容");
        assertEquals(1, restored.version());
        assertTrue(auditSink.types.contains("runtime_agent.rolled_back"));
    }

    @Test
    void rollbackRerunsInvariantsAfterEnvironmentChange() {
        ConfigCenter center = sharedCenter();
        center.registerAgentSpec(templateSpec());
        RuntimeAgentCatalog catalog = catalog(center);
        RuntimeAgentDefinition published = catalog.publish(
                catalog.derive(deriveRequest("helper", null)).agentId(), "admin-1", "首次发布");

        // 发布后其订阅的 MCP 服务被注销：回滚历史版本同样不得绕过安全门禁。
        mcpServers.set(Set.of());

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> catalog.rollback(published.agentId(), 1, "admin-1", "环境已变"));
        assertTrue(e.getMessage().contains("mcp-a"), "回滚门禁须重新点名缺失的 MCP 服务");
        assertEquals(RuntimeAgentDefinition.Status.PUBLISHED,
                center.findRuntimeAgent(published.agentId()).orElseThrow().status());
    }

    @Test
    void deriveCompilesApprovedCapabilityFragmentsAndPublishKeepsMetadata() {
        ConfigCenter center = sharedCenter();
        center.registerAgentSpec(templateSpec());
        center.registerCapabilityFragment(io.yunxi.definition.CapabilityFragment.permission("t1",
                "expanded-tools", 1,
                new AgentSpec.PermissionConfig(null, null, List.of("tool1", "tool3"), null)));
        RuntimeAgentCatalog catalog = catalog(center);
        io.yunxi.definition.CapabilityFragmentRef ref =
                new io.yunxi.definition.CapabilityFragmentRef("expanded-tools", 1);

        RuntimeAgentDefinition draft = catalog.derive(new RuntimeAgentCatalog.DeriveRequest(
                "template-1", "t1", "fragmented", "派生助手", "派生职责描述",
                List.of(), List.of(ref), "admin-1"));
        RuntimeAgentDefinition published = catalog.publish(draft.agentId(), "admin-1", "首次发布");

        assertEquals(List.of("tool1", "tool3"), draft.spec().permission().allowedTools());
        assertNotNull(draft.compilation().capabilityHash());
        assertTrue(draft.compilation().capabilityDiff().stream().anyMatch(line -> line.contains("PERMISSION")),
                "编译差异须点名被替换的能力段: " + draft.compilation().capabilityDiff());
        assertEquals(List.of(ref), draft.compilation().fragmentRefs());
        assertEquals(draft.compilation(), published.compilation());
        assertEquals(draft.compilation(), center.listRuntimeAgentVersions(draft.agentId()).get(0).compilation());
    }

    @Test
    void publishRejectsTamperedSpecByRecompilingCapabilityHash() {
        ConfigCenter center = sharedCenter();
        center.registerAgentSpec(templateSpec());
        RuntimeAgentCatalog catalog = catalog(center);
        RuntimeAgentDefinition draft = catalog.derive(deriveRequest("helper", null));
        AgentSpec tampered = new AgentSpec(
                draft.spec().identity(), draft.spec().skill(), draft.spec().mcp(), draft.spec().state(),
                new AgentSpec.PermissionConfig(null, null, List.of("tool1", "tampered"), List.of()),
                draft.spec().toolkit(), draft.spec().subagents(), draft.spec().sandbox(),
                draft.spec().schedule(), draft.spec().plan(), draft.spec().intent(),
                draft.spec().a2ui(), draft.spec().generate());
        center.registerRuntimeAgent(new RuntimeAgentDefinition(
                draft.agentId(), tampered, RuntimeAgentDefinition.Status.DRAFT,
                RuntimeAgentDefinition.Source.ONLINE_CREATED, "admin-1", "t1", 0,
                draft.createdAt(), draft.updatedAt(), draft.compilation()));

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> catalog.publish(draft.agentId(), "admin-1", null));

        assertTrue(error.getMessage().contains("哈希"), error.getMessage());
        assertEquals(RuntimeAgentDefinition.Status.DRAFT,
                center.findRuntimeAgent(draft.agentId()).orElseThrow().status());
    }

    @Test
    void removeDeletesHeadAndHistory() {
        ConfigCenter center = sharedCenter();
        center.registerAgentSpec(templateSpec());
        RuntimeAgentCatalog catalog = catalog(center);
        String agentId = catalog.derive(deriveRequest("helper", null)).agentId();
        catalog.publish(agentId, "admin-1", null);

        catalog.remove(agentId, "admin-1");

        assertTrue(center.findRuntimeAgent(agentId).isEmpty());
        assertTrue(center.listRuntimeAgentVersions(agentId).isEmpty(), "删除须连同版本历史一并清除");
    }

    @Test
    void constructorRejectsNonSharedStorageOrMissingAudit() {
        ConfigCenter plainCenter = new InMemoryConfigCenter();
        assertThrows(IllegalStateException.class,
                () -> new RuntimeAgentCatalog(plainCenter, new DefaultAgentSpecValidator(),
                        mcpServers::get, auditSink),
                "共享存储缺失时管线不得启动：本地写入会跨实例分叉");
        assertThrows(IllegalStateException.class,
                () -> new RuntimeAgentCatalog(sharedCenter(), new DefaultAgentSpecValidator(),
                        mcpServers::get, null),
                "审计缺失时管线不得启动：在线创建是不可免审计的操作");
    }

    /** 录制型审计桩：记录事件类型供断言。 */
    private static final class RecordingAuditSink implements AuditSink {
        private final List<String> types = new ArrayList<>();

        @Override
        public void emit(AuditEvent event) {
            types.add(event.type());
        }
    }
}
