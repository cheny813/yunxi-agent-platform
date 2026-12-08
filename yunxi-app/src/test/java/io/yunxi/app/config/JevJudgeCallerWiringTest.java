package io.yunxi.app.config;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.agentscope.extensions.judge.jev.JevClient;
import io.agentscope.extensions.judge.jev.SystemOneRequest;
import io.agentscope.extensions.judge.jev.SystemOneResult;
import io.yunxi.runtime.jev.JevCallerAdapter;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import reactor.core.publisher.Mono;

/**
 * JEV 判定 caller 双模式装配测试：judge-mode 决定判定内核的接入方式。
 *
 * <ul>
 *   <li>{@code remote-systemone}：经共享 {@link JevClient} 直连 SystemOne 判定服务（商业决策模型），
 *       客户端构造期 fail-fast 校验 base-url 与密钥——判定护栏配错密钥没有合法降级场景；</li>
 *   <li>{@code local-chat}：经 chat 契约用本地占位决策模型模拟 SystemOne（现状路径）。</li>
 * </ul>
 */
class JevJudgeCallerWiringTest {

    private final JevBeanConfiguration configuration = new JevBeanConfiguration();

    @Test
    void remoteClient_builds_whenConfigValid() {
        JevClient client = configuration.systemOneJevClient(
                "https://llm-zcmgdecox0yio073.cn-beijing.maas.aliyuncs.com/compatible-mode/v1",
                "decision-model", "test-key", "5000");

        // 构造成功即代表 JevClient 的启动期校验（baseUrl 合法 / model 非空）全部通过。
        assertNotNull(client);
    }

    @Test
    void remoteClient_failsFast_whenApiKeyBlank() {
        // 判定护栏密钥缺失属配置错误：无合法降级场景（回退 chat 占位反而放大攻击面），
        // 启动期直接拒绝，错误信息须指明来源环境变量。
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> configuration.systemOneJevClient(
                        "https://decision.example.com/compatible-mode/v1", "decision-model", " ", "5000"));
        assertTrue(error.getMessage().contains("DASHSCOPE_API_KEY"),
                "错误信息须指明密钥来源: " + error.getMessage());
    }

    @Test
    void remoteClient_failsFast_whenBaseUrlBlank() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> configuration.systemOneJevClient(" ", "decision-model", "test-key", "5000"));
        assertTrue(error.getMessage().contains("base-url"), "错误信息须指明 base-url: " + error.getMessage());
    }

    @Test
    void remoteMode_delegatesToSharedClient() {
        @SuppressWarnings("unchecked")
        ObjectProvider<JevClient> provider = mock(ObjectProvider.class);
        JevClient client = configuration.systemOneJevClient(
                "https://decision.example.com/compatible-mode/v1", "decision-model", "test-key", "5000");
        when(provider.getObject()).thenReturn(client);

        Function<SystemOneRequest, Mono<SystemOneResult>> caller =
                configuration.jevSystemOneCaller("remote-systemone", "ollama:tev1:0.8b", provider);

        // 远程 caller 直接引用共享客户端（同契约，判定内核透明替换）；不发起真实网络调用。
        assertNotNull(caller);
    }

    @Test
    void localChatMode_buildsChatInvokerAdapter() {
        @SuppressWarnings("unchecked")
        ObjectProvider<JevClient> provider = mock(ObjectProvider.class);

        Function<SystemOneRequest, Mono<SystemOneResult>> caller =
                configuration.jevSystemOneCaller("local-chat", "ollama:tev1:0.8b", provider);

        assertInstanceOf(JevCallerAdapter.class, caller);
    }
}
