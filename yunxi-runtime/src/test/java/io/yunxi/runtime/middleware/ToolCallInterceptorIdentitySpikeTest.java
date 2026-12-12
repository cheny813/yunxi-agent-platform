package io.yunxi.runtime.middleware;

import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.tool.AgentTool;
import io.agentscope.core.tool.ToolCallParam;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.core.tool.ToolkitConfig;
import io.yunxi.definition.TenantStatus;
import io.yunxi.runtime.tenant.InvocationContext;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * 框架能力契约：验证 {@code ToolCallInterceptor} 在工具调用链中能读到 yunxi 的
 * {@link InvocationContext}（经 Reactor Context + ThreadLocalAccessor 传播）。
 *
 * <p>使用与生产装配一致的 Toolkit 配置，确保身份读取在真实调度方式下成立。</p>
 */
class ToolCallInterceptorIdentitySpikeTest {

    @AfterEach
    void clear() {
        InvocationContext.clear();
    }

    @Test
    void interceptorReadsInvocationContextThroughFrameworkToolCall() {
        AtomicReference<String> seenTenant = new AtomicReference<>();
        Toolkit toolkit = new Toolkit(ToolkitConfig.builder()
                .interceptor((invocation, next) -> {
                    InvocationContext identity = InvocationContext.current();
                    seenTenant.set(identity == null ? null : identity.tenantId());
                    return next.apply(invocation);
                })
                .build());
        toolkit.registerTool(new NoopTool("echo"));

        InvocationContext identity = new InvocationContext("t-spike", TenantStatus.ACTIVE,
                "u1", null, null, Map.of());
        Mono<ToolResultBlock> call = toolkit.callTool(ToolCallParam.builder()
                .toolUseBlock(new ToolUseBlock("c1", "echo", Map.of()))
                .build());

        InvocationContext.withContext(call, identity).block(Duration.ofSeconds(5));

        assertNotNull(seenTenant.get(), "拦截器必须能读到经 Reactor Context 传播的 yunxi 身份");
        assertEquals("t-spike", seenTenant.get());
    }

    /** 最小工具：直接返回成功结果，不执行任何副作用。 */
    static final class NoopTool implements AgentTool {
        private final String name;

        NoopTool(String name) {
            this.name = name;
        }

        @Override public String getName() { return name; }
        @Override public String getDescription() { return "noop"; }
        @Override public Map<String, Object> getParameters() { return Map.of("type", "object", "properties", Map.of()); }
        @Override public Mono<ToolResultBlock> callAsync(ToolCallParam param) {
            return Mono.just(ToolResultBlock.text("ok").withIdAndName(param.getToolUseBlock().getId(), name));
        }
    }
}
