package io.yunxi.fabric;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agentscope.harness.agent.IsolationScope;
import io.agentscope.harness.agent.sandbox.SandboxExecutionGuard;
import io.agentscope.harness.agent.sandbox.SandboxIsolationKey;
import io.agentscope.harness.agent.sandbox.SandboxLease;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

/**
 * 验证 maxConcurrentSandboxes 生效：同一隔离键允许 N 个并发许可，第 N+1 个阻塞；
 * 释放一个许可后第 N+1 个进入。覆盖单机计数守卫（InMemory）语义。
 */
class CountingSandboxExecutionGuardTest {

    @Test
    void countingGuard_allowsNConcurrentAndBlocksNplus1() throws Exception {
        InMemoryDistributedRuntimeConfig config = new InMemoryDistributedRuntimeConfig(null);
        SandboxExecutionGuard guard = config.sandboxExecutionGuard(3);
        SandboxIsolationKey key = SandboxIsolationKey.resolve(IsolationScope.AGENT, null, "agent-count").get();

        List<SandboxLease> held = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            held.add(guard.tryEnter(key));
        }

        AtomicBoolean fourthEntered = new AtomicBoolean(false);
        Thread blocker = new Thread(() -> {
            try {
                SandboxLease lease = guard.tryEnter(key);
                fourthEntered.set(true);
                lease.close();
            } catch (InterruptedException ignored) {
            }
        });
        blocker.start();
        Thread.sleep(300);
        assertFalse(fourthEntered.get(), "第 4 个并发必须阻塞（上限 3）");

        held.get(0).close();
        blocker.join(2000);
        assertTrue(fourthEntered.get(), "释放一个许可后第 4 个必须进入");
        held.forEach(SandboxLease::close);
    }

    @Test
    void distinctKeysHaveIndependentQuotas() throws Exception {
        InMemoryDistributedRuntimeConfig config = new InMemoryDistributedRuntimeConfig(null);
        SandboxExecutionGuard guard = config.sandboxExecutionGuard(1);
        SandboxIsolationKey keyA = SandboxIsolationKey.resolve(IsolationScope.AGENT, null, "agent-a").get();
        SandboxIsolationKey keyB = SandboxIsolationKey.resolve(IsolationScope.AGENT, null, "agent-b").get();

        SandboxLease leaseA = guard.tryEnter(keyA);
        SandboxLease leaseB = guard.tryEnter(keyB);
        leaseA.close();
        leaseB.close();
    }
}
