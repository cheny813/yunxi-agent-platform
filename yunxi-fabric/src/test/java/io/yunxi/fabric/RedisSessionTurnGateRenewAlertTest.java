package io.yunxi.fabric;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.agentscope.harness.agent.gateway.TurnBusyException;
import io.agentscope.harness.agent.gateway.TurnLease;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

/**
 * 续租失败必须可观测：Redis 不可达时打 WARN 告警，恢复后清零以便下次失败再次告警，
 * 且同一轮连续失败不得逐次刷屏。
 */
class RedisSessionTurnGateRenewAlertTest {

    @SuppressWarnings("unchecked")
    private StringRedisTemplate redis() {
        StringRedisTemplate tpl = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(tpl.opsForValue()).thenReturn(ops);
        return tpl;
    }

    @Test
    void renewFailure_logsWarn() throws InterruptedException, TurnBusyException {
        StringRedisTemplate redis = redis();
        when(redis.opsForValue().setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);
        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class)))
                .thenThrow(new IllegalStateException("redis unreachable"));
        RedisSessionTurnGate gate = new RedisSessionTurnGate(redis, "p:");
        TurnLease lease = gate.acquire("k");

        Logger logger = (Logger) LoggerFactory.getLogger(RedisSessionTurnGate.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            gate.renewOnceForTest("p:turn:k", "token");

            assertEquals(1, appender.list.stream()
                    .filter(e -> e.getLevel() == Level.WARN)
                    .filter(e -> e.getFormattedMessage().contains("p:turn:k"))
                    .count(), "续租失败须打 WARN 且带锁键便于定位");
        } finally {
            logger.detachAppender(appender);
            appender.stop();
            lease.close();
            gate.shutdown();
        }
    }

    @Test
    void repeatedRenewFailure_doesNotFloodWarnLogs() throws InterruptedException, TurnBusyException {
        StringRedisTemplate redis = redis();
        when(redis.opsForValue().setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);
        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class)))
                .thenThrow(new IllegalStateException("redis unreachable"));
        RedisSessionTurnGate gate = new RedisSessionTurnGate(redis, "p:");
        TurnLease lease = gate.acquire("k");

        Logger logger = (Logger) LoggerFactory.getLogger(RedisSessionTurnGate.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            gate.renewOnceForTest("p:turn:k", "token");
            gate.renewOnceForTest("p:turn:k", "token");
            gate.renewOnceForTest("p:turn:k", "token");

            assertEquals(1, appender.list.stream()
                    .filter(e -> e.getLevel() == Level.WARN)
                    .filter(e -> e.getFormattedMessage().contains("p:turn:k"))
                    .count(), "同一轮连续失败不应逐次刷屏");
        } finally {
            logger.detachAppender(appender);
            appender.stop();
            lease.close();
            gate.shutdown();
        }
    }

    @Test
    void renewRecovery_thenFailure_logsWarnAgain() throws InterruptedException, TurnBusyException {
        StringRedisTemplate redis = redis();
        when(redis.opsForValue().setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);
        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class)))
                .thenThrow(new IllegalStateException("redis unreachable"));
        RedisSessionTurnGate gate = new RedisSessionTurnGate(redis, "p:");
        TurnLease lease = gate.acquire("k");

        Logger logger = (Logger) LoggerFactory.getLogger(RedisSessionTurnGate.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            gate.renewOnceForTest("p:turn:k", "token");
            doReturn(1L).when(redis).execute(any(RedisScript.class), anyList(), any(Object[].class));
            gate.renewOnceForTest("p:turn:k", "token");
            when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class)))
                    .thenThrow(new IllegalStateException("redis unreachable again"));
            gate.renewOnceForTest("p:turn:k", "token");

            assertEquals(2, appender.list.stream()
                    .filter(e -> e.getLevel() == Level.WARN)
                    .filter(e -> e.getFormattedMessage().contains("p:turn:k"))
                    .count(), "恢复后再次失败须重新告警");
        } finally {
            logger.detachAppender(appender);
            appender.stop();
            lease.close();
            gate.shutdown();
        }
    }
}
