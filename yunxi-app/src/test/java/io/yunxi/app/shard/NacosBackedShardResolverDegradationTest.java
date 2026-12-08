package io.yunxi.app.shard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.api.naming.NamingService;
import com.alibaba.nacos.api.naming.pojo.Instance;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/**
 * 方向 D 契约：分片环降级必须可观测，且区分「Nacos 不可达」与「可达但无可用实例」两种成因。
 * 降级只改变可观测状态与日志级别，不改变 owns 的 fail-open 语义。
 */
class NacosBackedShardResolverDegradationTest {

    private static final String SERVICE = "yunxi-runtime";

    @Test
    void nacosUnreachable_marksDegradedWithUnreachableReason() throws Exception {
        NamingService naming = mock(NamingService.class);
        when(naming.getAllInstances(SERVICE)).thenThrow(new NacosException());

        NacosBackedShardResolver resolver =
                new NacosBackedShardResolver(naming, identity("inst-1"), SERVICE, 160);

        assertTrue(resolver.isDegraded());
        assertEquals(NacosBackedShardResolver.DEGRADED_NACOS_UNREACHABLE,
                resolver.getDegradationReason());
        assertTrue(resolver.owns("any-agent"));
    }

    @Test
    void reachableButNoActiveInstance_marksDegradedWithEmptyReason() throws Exception {
        NamingService naming = mock(NamingService.class);
        when(naming.getAllInstances(SERVICE)).thenReturn(List.of());

        NacosBackedShardResolver resolver =
                new NacosBackedShardResolver(naming, identity("inst-1"), SERVICE, 160);

        assertTrue(resolver.isDegraded());
        assertEquals(NacosBackedShardResolver.DEGRADED_NO_ACTIVE_INSTANCES,
                resolver.getDegradationReason());
        assertTrue(resolver.owns("any-agent"));
    }

    @Test
    void healthyInstances_notDegraded() throws Exception {
        NamingService naming = mock(NamingService.class);
        Instance i1 = instance("inst-1");
        Instance i2 = instance("inst-2");
        when(naming.getAllInstances(SERVICE)).thenReturn(List.of(i1, i2));

        NacosBackedShardResolver resolver =
                new NacosBackedShardResolver(naming, identity("inst-1"), SERVICE, 160);

        assertFalse(resolver.isDegraded());
        assertNull(resolver.getDegradationReason());
    }

    @Test
    void nacosRecovers_clearsDegradedState() throws Exception {
        NamingService naming = mock(NamingService.class);
        when(naming.getAllInstances(SERVICE)).thenThrow(new NacosException());

        NacosBackedShardResolver resolver =
                new NacosBackedShardResolver(naming, identity("inst-1"), SERVICE, 160);
        assertTrue(resolver.isDegraded());

        Instance i1 = instance("inst-1");
        Instance i2 = instance("inst-2");
        // 覆盖前一条 thenThrow：用 when() 重设会先执行旧 stub 抛异常，必须用 doReturn。
        doReturn(List.of(i1, i2)).when(naming).getAllInstances(SERVICE);
        resolver.refreshRingFromNacos();

        assertFalse(resolver.isDegraded());
        assertNull(resolver.getDegradationReason());
    }

    @Test
    void repeatedEmptyRefresh_doesNotFloodWarnLogs() throws Exception {
        NamingService naming = mock(NamingService.class);
        Instance i1 = instance("inst-1");
        when(naming.getAllInstances(SERVICE)).thenReturn(List.of(i1));

        NacosBackedShardResolver resolver =
                new NacosBackedShardResolver(naming, identity("inst-1"), SERVICE, 160);

        Logger logger = (Logger) LoggerFactory.getLogger(NacosBackedShardResolver.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            doReturn(List.of()).when(naming).getAllInstances(SERVICE);
            resolver.refreshRingFromNacos();
            resolver.refreshRingFromNacos();

            long warnCount = appender.list.stream()
                    .filter(event -> event.getLevel() == Level.WARN)
                    .count();
            assertEquals(1, warnCount, "降级状态未变化时不应重复打 WARN");
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }

    private static InstanceIdentity identity(String key) {
        InstanceIdentity identity = mock(InstanceIdentity.class);
        when(identity.instanceKey()).thenReturn(key);
        return identity;
    }

    private static Instance instance(String id) {
        Instance inst = mock(Instance.class);
        when(inst.getInstanceId()).thenReturn(id);
        when(inst.isHealthy()).thenReturn(true);
        when(inst.isEnabled()).thenReturn(true);
        when(inst.getWeight()).thenReturn(1.0);
        return inst;
    }
}
