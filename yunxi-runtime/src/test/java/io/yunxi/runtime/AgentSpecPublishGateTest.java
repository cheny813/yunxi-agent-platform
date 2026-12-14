package io.yunxi.runtime;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.yunxi.definition.AgentSpec;
import io.yunxi.definition.DefaultAgentSpecValidator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** 共享发布安全门禁的行为验证：任何进入运行时的定义（派生或自定义）都必须通过同一套不变量。 */
class AgentSpecPublishGateTest {

    private final AtomicReference<Set<String>> mcpServers =
            new AtomicReference<>(Set.of("mcp-a", "mcp-b"));

    private AgentSpecPublishGate gate() {
        return new AgentSpecPublishGate(new DefaultAgentSpecValidator(), mcpServers::get);
    }

    private static AgentSpec specWithPermission(AgentSpec.PermissionConfig permission) {
        return new AgentSpec(
                new AgentSpec.Identity("custom.t1.a", "助手", "描述"),
                null, null, null, permission, null, null, null, null);
    }

    @Test
    void acceptsStructurallyValidSpec() {
        AgentSpec spec = specWithPermission(
                new AgentSpec.PermissionConfig(null, null, List.of("read"), null));
        assertDoesNotThrow(() -> gate().validatePublishableSpec(spec, "发布门禁"));
    }

    @Test
    void rejectsToolPresentInBothAllowAndDenyLists() {
        AgentSpec spec = specWithPermission(
                new AgentSpec.PermissionConfig(null, null, List.of("read", "execute"), List.of("execute")));

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> gate().validatePublishableSpec(spec, "发布门禁"));
        assertTrue(e.getMessage().contains("execute"),
                "白黑名单交叉的工具必须被点名拒绝: " + e.getMessage());
    }

    @Test
    void rejectsMcpSubscriptionToUnregisteredServer() {
        AgentSpec spec = new AgentSpec(
                new AgentSpec.Identity("custom.t1.a", "助手", "描述"),
                null, new AgentSpec.McpConfig(List.of("mcp-a")), null,
                new AgentSpec.PermissionConfig(null, null, List.of("read"), List.of()),
                null, null, null, null);
        mcpServers.set(Set.of("mcp-b"));

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> gate().validatePublishableSpec(spec, "发布门禁"));
        assertTrue(e.getMessage().contains("mcp-a"),
                "MCP 订阅引用未注册服务必须被点名拒绝: " + e.getMessage());
    }

    @Test
    void rejectsExecuteAllowedWithoutSandbox() {
        AgentSpec spec = specWithPermission(
                new AgentSpec.PermissionConfig(null, null, List.of("execute"), List.of()));

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> gate().validatePublishableSpec(spec, "发布门禁"));
        assertTrue(e.getMessage().contains("sandbox"),
                "execute 放行而未绑定真实沙箱的定义必须被拒绝: " + e.getMessage());
    }

    @Test
    void executeWithoutExplicitWhitelistStillRequiresSandboxUnlessDenied() {
        // 未用白名单时，permission 与 toolkit 均未拒绝 execute 视为放行，须绑定沙箱；
        // 显式拒绝 execute 则无需沙箱。
        AgentSpec denied = specWithPermission(
                new AgentSpec.PermissionConfig(null, null, null, List.of("execute")));
        assertDoesNotThrow(() -> gate().validatePublishableSpec(denied, "发布门禁"));

        AgentSpec allowed = specWithPermission(
                new AgentSpec.PermissionConfig(null, null, null, null));
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> gate().validatePublishableSpec(allowed, "发布门禁"));
        assertTrue(e.getMessage().contains("sandbox"), e.getMessage());
    }

    @Test
    void rejectsSpecFailingStructuralValidation() {
        // 缺身份段的结构非法定义由 AgentSpecValidator 拒绝。
        AgentSpec invalid = new AgentSpec(
                new AgentSpec.Identity("", "", ""),
                null, null, null,
                new AgentSpec.PermissionConfig(null, null, List.of("read"), List.of()),
                null, null, null, null);

        assertThrows(IllegalArgumentException.class,
                () -> gate().validatePublishableSpec(invalid, "发布门禁"));
    }

    @Test
    void rejectsMissingPermissionTemplate() {
        AgentSpec spec = specWithPermission(null);

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> gate().validatePublishableSpec(spec, "发布门禁"));
        assertTrue(e.getMessage().contains("permission"),
                "权限模板必须显式声明: " + e.getMessage());
    }

    @Test
    void rejectsNullConstructorDependencies() {
        assertThrows(IllegalArgumentException.class,
                () -> new AgentSpecPublishGate(null, mcpServers::get));
        assertThrows(IllegalArgumentException.class,
                () -> new AgentSpecPublishGate(new DefaultAgentSpecValidator(), null));
    }
}
