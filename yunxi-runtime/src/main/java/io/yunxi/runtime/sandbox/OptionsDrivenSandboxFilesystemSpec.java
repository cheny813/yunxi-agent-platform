package io.yunxi.runtime.sandbox;

import io.agentscope.harness.agent.IsolationScope;
import io.agentscope.harness.agent.filesystem.spec.SandboxFilesystemSpec;
import io.agentscope.harness.agent.sandbox.SandboxClient;
import io.agentscope.harness.agent.sandbox.SandboxClientOptions;
import io.agentscope.harness.agent.sandbox.SandboxExecutionGuard;
import io.agentscope.harness.agent.sandbox.WorkspaceSpec;
import io.agentscope.harness.agent.sandbox.snapshot.SandboxSnapshotSpec;

/**
 * 声明式配置驱动的薄适配层（产品平面 seam，将声明式 sandbox 配置翻译为框架执行器）。
 *
 * <p>只消费 AgentScope-Java 的 {@link SandboxClient} / {@link SandboxFilesystemSpec}，不重新实现执行器
 * （框架已提供同名执行器原语，yunxi 侧不平行实现，仅做声明式配置到选项的翻译）。框架
 * {@code SandboxFilesystemSpec} 的 4 个工厂被设计为无参抽象方法，故本类在构造期接收
 * 已解析的 options / workspace / snapshot / 隔离粒度 / 闸门，并直接委托框架容器执行器，零代码获得隔离执行。
 * yaml 到选项的映射由 {@code io.yunxi.runtime.AgentConfigurer} 负责。</p>
 */
public final class OptionsDrivenSandboxFilesystemSpec extends SandboxFilesystemSpec {

    /** 沙箱客户端选项，包含镜像、工作区根、内存/CPU、端口、网络等参数。 */
    private final SandboxClientOptions clientOptions;
    /** 工作区规格，承载根路径与注入容器的环境变量。 */
    private final WorkspaceSpec workspaceSpec;
    /** 快照规格，当前为 noop（不持久化）。 */
    private final SandboxSnapshotSpec snapshotSpec;

    /** 基于已解析的客户端选项、工作区、快照、隔离粒度与执行闸门构造适配层。 */
    public OptionsDrivenSandboxFilesystemSpec(
            SandboxClientOptions clientOptions,
            WorkspaceSpec workspaceSpec,
            SandboxSnapshotSpec snapshotSpec,
            IsolationScope isolationScope,
            SandboxExecutionGuard executionGuard) {
        this.clientOptions = clientOptions;
        this.workspaceSpec = workspaceSpec;
        this.snapshotSpec = snapshotSpec;
        // 基类 fluent setter：隔离粒度 / 快照覆盖 / 执行闸门，供 HarnessAgent.Builder.filesystem 装配期读取。
        this.isolationScope(isolationScope);
        this.snapshotSpec(snapshotSpec);
        this.executionGuard(executionGuard);
    }

    /** 委托客户端选项创建框架沙箱客户端。 */
    @Override
    protected SandboxClient<?> createClient() {
        return clientOptions.createClient();
    }

    /** 返回沙箱客户端选项。 */
    @Override
    protected SandboxClientOptions clientOptions() {
        return clientOptions;
    }

    /** 返回快照规格。 */
    @Override
    protected SandboxSnapshotSpec snapshotSpec() {
        return snapshotSpec;
    }

    /** 返回工作区规格。 */
    @Override
    protected WorkspaceSpec workspaceSpec() {
        return workspaceSpec;
    }
}
