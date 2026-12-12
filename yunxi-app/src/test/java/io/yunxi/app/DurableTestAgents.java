package io.yunxi.app;

import io.agentscope.core.ReActAgent;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import io.agentscope.core.permission.PermissionContextState;
import io.agentscope.core.permission.PermissionMode;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.durable.DurableRuntime;
import io.agentscope.durable.DurableTypes.ThreadBinding;
import io.agentscope.durable.agentscope.AgentScopeAdapter;
import io.agentscope.durable.codec.agentscope.AgentScopeCheckpoints;
import io.agentscope.extensions.durable.jdbc.LocalBackend;
import io.agentscope.harness.agent.HarnessAgent;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import reactor.core.publisher.Flux;

/**
 * Durable 测试基座：框架原生 {@link AgentScopeAdapter} 执行边界 + 桩模型驱动，与生产
 * {@code DurableRuntimeConfiguration} 同一装配口径，链路零外部依赖。
 */
final class DurableTestAgents {

    private DurableTestAgents() {}

    /** 桩模型：首轮发出工具调用（可选），拿到工具结果后回复 done。 */
    static final class ScriptedModel implements Model {
        final List<List<Msg>> inputs = new CopyOnWriteArrayList<>();
        private final boolean tool;

        ScriptedModel(boolean tool) {
            this.tool = tool;
        }

        @Override
        public String getModelName() {
            return "scripted-fixture";
        }

        @Override
        public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools,
                GenerateOptions options) {
            inputs.add(List.copyOf(messages));
            boolean applied = messages.stream()
                    .anyMatch(m -> m.getContentBlocks(ToolResultBlock.class).stream()
                            .anyMatch(r -> "call-1".equals(r.getId()) && !r.isSuspended()));
            return Flux.just(ChatResponse.builder()
                    .content(tool && !applied
                            ? List.of(ToolUseBlock.builder()
                                    .id("call-1").name("job").input(Map.of("value", 7)).build())
                            : List.of(TextBlock.builder().text("done").build()))
                    .build());
        }
    }

    /** 恒定回复文本的桩模型。 */
    static Model fixed(String text) {
        return new Model() {
            @Override
            public String getModelName() {
                return "fixed-fixture";
            }

            @Override
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools,
                    GenerateOptions options) {
                return Flux.just(ChatResponse.builder()
                        .content(List.of(TextBlock.builder().text(text).build()))
                        .build());
            }
        };
    }

    /** 首次订阅时放行 entered、release 后完成的阻塞桩模型（驱动 cancel 映射测试）。 */
    static Model blocking(java.util.concurrent.CountDownLatch entered,
            java.util.concurrent.CountDownLatch release) {
        return new Model() {
            @Override
            public String getModelName() {
                return "blocking-fixture";
            }

            @Override
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools,
                    GenerateOptions options) {
                return Flux.<ChatResponse>create(sink -> {
                    entered.countDown();
                    try {
                        release.await(20, java.util.concurrent.TimeUnit.SECONDS);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    }
                    sink.complete();
                });
            }
        };
    }

    /** 框架原生 Harness 执行边界工厂：每次调用重建 HarnessAgent 实例（与生产同形状）。 */
    static AgentScopeAdapter adapter(
            Function<AgentScopeAdapter.Binding, HarnessAgent.Builder> factory) {
        return AgentScopeAdapter.forHarness(factory, List.of());
    }

    /** 生产同形状的 scripted HarnessAgent 工厂：BYPASS 权限、指定工具箱与模型。 */
    static Function<AgentScopeAdapter.Binding, HarnessAgent.Builder> scripted(
            Model model, Toolkit toolkit) {
        return scripted(model, toolkit, PermissionMode.BYPASS);
    }

    /**
     * 生产同形状的 scripted HarnessAgent 工厂，权限模式显式指定：
     * {@link PermissionMode#DEFAULT} 下对 "job" 工具加显式 ASK 规则（与生产 HITL 装配同形状，
     * 框架权限引擎对无规则工具默认放行，ask 必须显式声明），用于 HITL 测试基座。
     */
    static Function<AgentScopeAdapter.Binding, HarnessAgent.Builder> scripted(
            Model model, Toolkit toolkit, PermissionMode mode) {
        PermissionContextState.Builder permission = PermissionContextState.builder().mode(mode);
        if (mode != PermissionMode.BYPASS) {
            permission.addAskRule("job",
                    new io.agentscope.core.permission.PermissionRule(
                            "job", null,
                            io.agentscope.core.permission.PermissionBehavior.ASK, "test"));
        }
        return binding -> HarnessAgent.builder().fromAgent(ReActAgent.builder()
                .name("scripted")
                .model(model)
                .toolkit(toolkit)
                .permissionContext(permission.build())
                .build());
    }

    /**
     * 与生产 DurableRuntimeConfiguration 相同口径的 runtime 装配。
     * 对象存储用框架 {@link io.agentscope.durable.store.RecordObjectStore}（记录内联）：
     * 框架 LocalBackend 的 FileObjectStore 依赖硬链接与目录 fsync，Windows 开发机对大载荷
     * （agent 状态 >16KB）会产生 AccessDeniedException；记录内联语义等价，LocalBackend 真实
     * 文件路径由部署形态（Linux/Postgres）验证。
     */
    static DurableRuntime runtime(Path directory, AgentScopeAdapter adapter) {
        var records = io.agentscope.extensions.durable.jdbc.JdbcRecordStore.sqlite(
                directory.resolve("durable.db"));
        io.agentscope.durable.SessionBackend backend =
                new io.agentscope.durable.TransactionalSessionBackend(
                        records, new io.agentscope.durable.store.RecordObjectStore(records))
                        .withWakeups(io.agentscope.durable.Wakeups.local());
        return DurableRuntime.builder()
                .backend(backend)
                .resolver(DurableRuntimeConfiguration.HARNESS_NAME, spec -> adapter)
                .definitionResolver((key, name) -> new ThreadBinding(
                        DurableRuntimeConfiguration.HARNESS_NAME, name,
                        adapter.capabilities().stateVersion()))
                .checkpoints(DurableRuntimeConfiguration.HARNESS_NAME,
                        AgentScopeCheckpoints::restore)
                .build();
    }
}
