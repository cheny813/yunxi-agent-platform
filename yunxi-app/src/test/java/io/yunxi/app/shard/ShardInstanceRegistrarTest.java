package io.yunxi.app.shard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.alibaba.nacos.api.naming.NamingService;
import com.alibaba.nacos.api.naming.pojo.Instance;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * {@link ShardInstanceRegistrar} 契约测试：本实例向 Nacos 注册时携带 {@code baseUrl} metadata（供跨实例转发寻址），
 * 进程退出 {@code destroy} 触发 {@code deregisterInstance} 优雅下线。
 */
class ShardInstanceRegistrarTest {

    @Test
    void registersWithBaseUrlMetadata() throws Exception {
        NamingService naming = mock(NamingService.class);
        InstanceIdentity identity = mock(InstanceIdentity.class);
        when(identity.instanceKey()).thenReturn("inst-1");

        ShardInstanceRegistrar registrar =
                new ShardInstanceRegistrar(naming, identity, "yunxi-runtime", "http://inst-1:8080", "inst-1-ip", 8080);
        registrar.register();

        ArgumentCaptor<Instance> cap = ArgumentCaptor.forClass(Instance.class);
        verify(naming).registerInstance(eq("yunxi-runtime"), cap.capture());
        Instance inst = cap.getValue();
        assertEquals("inst-1-ip", inst.getIp());
        assertEquals(8080, inst.getPort());
        assertEquals("inst-1", inst.getInstanceId());
        assertEquals("http://inst-1:8080", inst.getMetadata().get("baseUrl"));
    }

    @Test
    void implementsApplicationRunner_registersOnBoot() throws Exception {
        // 真实回归：生产 cluster 形态下 bean 被装配，但 register() 从不自动调用 → Nacos 服务列表永远为空。
        // ApplicationRunner 由 SpringApplication.run 在上下文就绪后调用，是启动期唯一正确的接线点。
        NamingService naming = mock(NamingService.class);
        InstanceIdentity identity = mock(InstanceIdentity.class);
        when(identity.instanceKey()).thenReturn("inst-1");

        ShardInstanceRegistrar registrar =
                new ShardInstanceRegistrar(naming, identity, "yunxi-runtime", "http://inst-1:8080", "inst-1-ip", 8080);
        org.springframework.boot.ApplicationRunner runner =
                assertInstanceOf(org.springframework.boot.ApplicationRunner.class, registrar);
        runner.run(mock(org.springframework.boot.ApplicationArguments.class));

        verify(naming).registerInstance(eq("yunxi-runtime"), org.mockito.ArgumentMatchers.any(Instance.class));
    }

    @Test
    void runnerSwallowsNacosFailure_forSdkRedoSelfHealing() throws Exception {
        // Nacos 3.x 临时实例注册先把实例缓存进 redo 队列（cacheInstanceForRedo），
        // 再由 gRPC 发包；网络抖动时 SDK 自动重连并重做注册。注册失败不得阻断启动。
        // destroy 仍须尝试注销：redo 自愈可能已让实例真实存在，否则会留脏节点到 TTL 过期。
        NamingService naming = mock(NamingService.class);
        InstanceIdentity identity = mock(InstanceIdentity.class);
        when(identity.instanceKey()).thenReturn("inst-1");
        org.mockito.Mockito.doThrow(new com.alibaba.nacos.api.exception.NacosException(500, "Nacos 不可达"))
                .when(naming).registerInstance(eq("yunxi-runtime"), org.mockito.ArgumentMatchers.any(Instance.class));

        ShardInstanceRegistrar registrar =
                new ShardInstanceRegistrar(naming, identity, "yunxi-runtime", "http://inst-1:8080", "inst-1-ip", 8080);
        org.springframework.boot.ApplicationRunner runner =
                assertInstanceOf(org.springframework.boot.ApplicationRunner.class, registrar);
        runner.run(mock(org.springframework.boot.ApplicationArguments.class));
        registrar.destroy();

        verify(naming).deregisterInstance("yunxi-runtime", "inst-1-ip", 8080);
    }

    @Test
    void deregisterOnDestroy() throws Exception {
        NamingService naming = mock(NamingService.class);
        InstanceIdentity identity = mock(InstanceIdentity.class);
        when(identity.instanceKey()).thenReturn("inst-1");

        ShardInstanceRegistrar registrar =
                new ShardInstanceRegistrar(naming, identity, "yunxi-runtime", "http://inst-1:8080", "inst-1-ip", 8080);
        registrar.register();
        registrar.destroy();

        verify(naming).deregisterInstance("yunxi-runtime", "inst-1-ip", 8080);
    }
}
