package io.yunxi.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.agentscope.core.message.ToolExecutionDetails;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.tool.ToolBase;
import io.agentscope.core.tool.ToolCallParam;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.durable.DurableJson;
import io.agentscope.durable.DurableRuntime;
import io.agentscope.durable.DurableTypes.SessionKey;
import io.agentscope.durable.DurableTypes.ThreadKey;
import io.agentscope.durable.DurableTypes.ToolExecutionStatus;
import io.agentscope.durable.DurableTypes.TurnStatus;
import io.agentscope.durable.DurableTurn;
import io.agentscope.durable.agentscope.NativeToolReconciliation;
import io.agentscope.extensions.durable.jdbc.LocalBackend;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import reactor.core.publisher.Mono;

/**
 * R4 具名测试：工具执行结果不可确认（UNKNOWN）时的原生语义——Turn 进入 WAITING 等待宿主证据，
 * 错误证据被拒绝、不静默成功；宿主经框架原生 NativeToolReconciliation 提交带证据的终态后
 * Turn 恢复推进；跨 runtime 重启（恢复路径）同样成立。执行边界为框架原生
 * {@code AgentScopeAdapter.forHarness}，副作用状态机零自研。
 */
class DurableUnknownOutcomeReconciliationTest {

    @TempDir
    Path tempDir;

    @Test
    void unknownToolOutcomeParksTurnUntilHostSubmitsEvidence() throws Exception {
        Path store = tempDir.resolve("unknown");
        SessionKey key = new SessionKey("default", "chat-unknown");
        ThreadKey thread = new ThreadKey(key, "main");
        AtomicInteger calls = new AtomicInteger();
        Toolkit toolkit = unknownToolkit(calls);
        NativeToolReconciliation confirmed = new NativeToolReconciliation(
                "proof", "audit://verified",
                List.of(ToolResultBlock.text("verified output")
                        .withIdAndName("call-1", "job")
                        .withState(io.agentscope.core.message.ToolResultState.SUCCESS)));
        NativeToolReconciliation wrong = new NativeToolReconciliation(
                "wrong", "audit://wrong",
                List.of(ToolResultBlock.text("different invocation")
                        .withIdAndName("different", "job")
                        .withState(io.agentscope.core.message.ToolResultState.SUCCESS)));

        String turnId;
        try (DurableRuntime first = runtime(store, toolkit)) {
            first.start();
            var session = first.createSession(key, "agent-1", DurableJson.value(null));
            DurableTurn turn = session.mainThread().submit("initial", "perform effect");
            turnId = turn.turnId();
            awaitStatus(turn, TurnStatus.WAITING);
            assertThat(calls.get()).isEqualTo(1);
            assertThat(turn.getToolCall("call-1").status()).isEqualTo(ToolExecutionStatus.UNKNOWN);
            assertThat(turn.status().recovery()).isNull();

            wrong.submit(first.backend(), thread, turnId);
            awaitStatus(turn, TurnStatus.WAITING);
            assertThat(turn.getToolCall("call-1").status()).isEqualTo(ToolExecutionStatus.UNKNOWN);
            // 错误证据被拒绝后框架会安排一次 RECOVERY 重估，但 Turn 仍停在 WAITING 等待有效证据。

            submitEvidence(first.backend(), thread, turnId, confirmed);
            awaitStatus(turn, TurnStatus.SUCCEEDED);
            assertThat(calls.get()).isEqualTo(1);
        }

        // 重启恢复形态：同一 backend 重新拉起 runtime，已对账的 Turn 保持终态。
        try (DurableRuntime second = runtime(store, unknownToolkit(calls))) {
            second.start();
            assertThat(second.backend().turn(thread, turnId).status())
                    .isEqualTo(TurnStatus.SUCCEEDED);
        }
    }

    @Test
    void unknownOutcomeSurvivesRestartAndResolvesAfterEvidence() throws Exception {
        Path store = tempDir.resolve("unknown-restart");
        SessionKey key = new SessionKey("default", "chat-unknown-restart");
        ThreadKey thread = new ThreadKey(key, "main");
        AtomicInteger calls = new AtomicInteger();
        NativeToolReconciliation confirmed = new NativeToolReconciliation(
                "proof", "audit://verified",
                List.of(ToolResultBlock.text("verified output")
                        .withIdAndName("call-1", "job")
                        .withState(io.agentscope.core.message.ToolResultState.SUCCESS)));

        String turnId;
        try (DurableRuntime first = runtime(store, unknownToolkit(calls))) {
            first.start();
            var session = first.createSession(key, "agent-1", DurableJson.value(null));
            DurableTurn turn = session.mainThread().submit("initial", "perform effect");
            turnId = turn.turnId();
            awaitStatus(turn, TurnStatus.WAITING);
        }

        try (DurableRuntime second = runtime(store, unknownToolkit(calls))) {
            second.start();
            DurableTurn turn = second.getSession(key).getTurn(turnId);
            awaitStatus(turn, TurnStatus.WAITING);
            assertThat(turn.getToolCall("call-1").status()).isEqualTo(ToolExecutionStatus.UNKNOWN);

            submitEvidence(second.backend(), thread, turnId, confirmed);
            awaitStatus(turn, TurnStatus.SUCCEEDED);
            assertThat(turn.getToolCall("call-1").status()).isEqualTo(ToolExecutionStatus.SUCCEEDED);
            assertThat(turn.getToolCall("call-1").applied()).isTrue();
            assertThat(calls.get()).isEqualTo(1);
        }
    }

    @Test
    void reconciliationOnUnclaimedTurnIsRejected() {
        Path store = tempDir.resolve("unclaimed");
        SessionKey key = new SessionKey("default", "chat-unclaimed");
        ThreadKey thread = new ThreadKey(key, "main");
        NativeToolReconciliation confirmed = new NativeToolReconciliation(
                "proof", "audit://verified",
                List.of(ToolResultBlock.text("verified output")
                        .withIdAndName("call-1", "job")
                        .withState(io.agentscope.core.message.ToolResultState.SUCCESS)));
        try (io.agentscope.durable.SessionBackend backend = LocalBackend.open(store)) {
            backend.create(new io.agentscope.durable.DurableTypes.SessionSpec(key,
                    new io.agentscope.durable.DurableTypes.ThreadBinding(
                            DurableRuntimeConfiguration.HARNESS_NAME, "agent-1",
                            io.agentscope.durable.codec.agentscope.AgentScopeCheckpointCodec.STATE_VERSION),
                    DurableJson.value(null)));
            backend.submit(thread, "initial", DurableJson.value("perform effect"));
            assertThatThrownBy(() -> confirmed.submit(backend, thread,
                            backend.turns(thread, null, 10).items().get(0).turnId()))
                    .isInstanceOfSatisfying(io.agentscope.durable.DurableException.class,
                            e -> assertThat(e.code())
                                    .isEqualTo(io.agentscope.durable.DurableException.Code.CONFLICT));
        }
    }

    /** 注册返回 UNKNOWN 执行结果的工具：结果不可确认，进入宿主证据对账。 */
    private static Toolkit unknownToolkit(AtomicInteger calls) {
        Toolkit toolkit = new Toolkit();
        toolkit.registerAgentTool(new ToolBase(
                ToolBase.builder()
                        .name("job")
                        .description("fixture")
                        .inputSchema(Map.of("type", "object"))) {
            @Override
            public Mono<ToolResultBlock> callAsync(ToolCallParam param) {
                calls.incrementAndGet();
                return Mono.just(ToolResultBlock.error("provider exit unknown")
                        .withExecutionDetails(new ToolExecutionDetails(
                                "fixture", ToolExecutionDetails.Outcome.UNKNOWN, null, false)));
            }
        });
        return toolkit;
    }

    private DurableRuntime runtime(Path directory, Toolkit toolkit) {
        return DurableTestAgents.runtime(directory,
                DurableTestAgents.adapter(DurableTestAgents.scripted(
                        new DurableTestAgents.ScriptedModel(true), toolkit)));
    }

    /**
     * 证据提交与框架 RECOVERY 重估存在竞态：Turn 在被 worker 重估的瞬间不接受对账信号，
     * 按短退避重试直到对账窗口可达。
     */
    private static void submitEvidence(io.agentscope.durable.SessionBackend backend,
            io.agentscope.durable.DurableTypes.ThreadKey thread, String turnId,
            NativeToolReconciliation evidence) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 30_000;
        while (System.currentTimeMillis() < deadline) {
            try {
                evidence.submit(backend, thread, turnId);
                return;
            } catch (io.agentscope.durable.DurableException busy) {
                Thread.sleep(50);
            }
        }
        throw new IllegalStateException("Turn never accepted native tool reconciliation");
    }

    private static void awaitStatus(DurableTurn turn, TurnStatus expected)
            throws InterruptedException {
        long deadline = System.currentTimeMillis() + 30_000;
        while (System.currentTimeMillis() < deadline) {
            if (turn.status().status() == expected) {
                return;
            }
            Thread.sleep(50);
        }
        assertThat(turn.status().status()).isEqualTo(expected);
    }
}
