package io.yunxi.app;

import io.agentscope.core.event.AgentEvent;
import io.yunxi.config.InMemoryConfigCenter;
import io.yunxi.definition.AgentSpec;
import io.yunxi.runtime.AgentCommand;
import io.yunxi.runtime.ExecutionFacade;
import io.yunxi.runtime.Settle;
import io.yunxi.runtime.tenant.TenantContext;
import io.yunxi.runtime.tenant.TenantLifecycleService;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** 调度验收测试的公共构造物：不依赖真实模型、数据库或外部调度中心。 */
final class SchedulerTestSupport {

    private SchedulerTestSupport() {}

    static AgentSpec spec(String agentId, AgentSpec.ScheduleConfig schedule) {
        return new AgentSpec(
                new AgentSpec.Identity(agentId, agentId, "d"),
                null, null, null, null, null,
                new AgentSpec.SubagentsConfig(List.of()), null, schedule);
    }

    static AgentSpec.ScheduleConfig cron(String expression) {
        return new AgentSpec.ScheduleConfig(
                "CRON", expression, null, null, null, "UTC", "daily", "ops", "t1", null);
    }

    static InMemoryConfigCenter configCenterWith(AgentSpec... specs) {
        InMemoryConfigCenter center = new InMemoryConfigCenter();
        for (AgentSpec spec : specs) {
            center.registerAgentSpec(spec);
        }
        return center;
    }

    static final class StubExecutionFacade implements ExecutionFacade {
        final List<AgentCommand> commands = new CopyOnWriteArrayList<>();
        final List<String> tenants = new CopyOnWriteArrayList<>();
        final CountDownLatch latch = new CountDownLatch(1);
        /** 下一次 settle 返回的终态；null 时返回成功终态（默认）。 */
        volatile Settle nextSettle;

        @Override
        public Flux<AgentEvent> execute(AgentCommand command) {
            commands.add(command);
            return Flux.empty();
        }

        @Override
        public Mono<Settle> settle(AgentCommand command) {
            return Mono.defer(() -> {
                commands.add(command);
                tenants.add(TenantContext.current());
                latch.countDown();
                Settle custom = nextSettle;
                return Mono.just(custom != null ? custom : Settle.ok(command, "ok"));
            });
        }
    }

    static ScheduledJobExecutor executor(
            InMemoryConfigCenter configCenter, StubExecutionFacade facade) {
        // 既有调度验收测试不关注结果闭环：无存储、无投递通道。
        return new ScheduledJobExecutor(facade, configCenter,
                new TenantLifecycleService(configCenter),
                emptyStoreProvider(), List.of());
    }

    /** 空存储 provider：getIfAvailable() 返回 null，对应"无存储 bean"形态。 */
    static org.springframework.beans.factory.ObjectProvider<io.yunxi.observability.ScheduledRunStore>
            emptyStoreProvider() {
        @SuppressWarnings("unchecked")
        org.springframework.beans.factory.ObjectProvider<io.yunxi.observability.ScheduledRunStore> provider =
                org.mockito.Mockito.mock(org.springframework.beans.factory.ObjectProvider.class);
        org.mockito.Mockito.when(provider.getIfAvailable()).thenReturn(null);
        return provider;
    }

    /** 恒返回给定存储的 provider。 */
    static org.springframework.beans.factory.ObjectProvider<io.yunxi.observability.ScheduledRunStore>
            storeProvider(io.yunxi.observability.ScheduledRunStore store) {
        @SuppressWarnings("unchecked")
        org.springframework.beans.factory.ObjectProvider<io.yunxi.observability.ScheduledRunStore> provider =
                org.mockito.Mockito.mock(org.springframework.beans.factory.ObjectProvider.class);
        org.mockito.Mockito.when(provider.getIfAvailable()).thenReturn(store);
        return provider;
    }
}
