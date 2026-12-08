package io.yunxi.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

/** ConfigRevisionGate 契约：按 kind 隔离版本键、读写失败 fail-open、standalone no-op 不阻断读。 */
class ConfigRevisionGateTest {

    private static final String PREFIX = "yunxi:config:revision:";

    private ValueOperations<String, String> valueOps;
    private ConfigRevisionGate gate;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        valueOps = mock(ValueOperations.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        gate = new ConfigRevisionGate(redis, PREFIX);
    }

    @Test
    void version_readsKindSpecificKey() {
        when(valueOps.get(PREFIX + "agent")).thenReturn("7");

        assertThat(gate.version("agent")).isEqualTo(7L);
        verify(valueOps).get(PREFIX + "agent");
    }

    @Test
    void version_missingKeyIsZero() {
        when(valueOps.get(PREFIX + "tenant")).thenReturn(null);

        assertThat(gate.version("tenant")).isZero();
    }

    @Test
    void bump_incrementsKindSpecificKeyOnly() {
        gate.bump("tenant");

        verify(valueOps).increment(PREFIX + "tenant");
        verify(valueOps, org.mockito.Mockito.never()).increment(PREFIX + "agent");
    }

    @Test
    void ensureFresh_falseWhenRedisAheadOfObserved() {
        when(valueOps.get(PREFIX + "agent")).thenReturn("3");

        assertThat(gate.ensureFresh("agent", 2L)).isFalse();
    }

    @Test
    void ensureFresh_trueWhenObservedCurrentOrAhead() {
        when(valueOps.get(PREFIX + "agent")).thenReturn("3");
        assertThat(gate.ensureFresh("agent", 3L)).isTrue();
        assertThat(gate.ensureFresh("agent", 5L)).isTrue();
    }

    @Test
    void noOpGate_versionZeroAndAlwaysFresh() {
        ConfigRevisionGate noOp = ConfigRevisionGate.noOp();

        assertThat(noOp.version("agent")).isZero();
        assertThat(noOp.ensureFresh("agent", 0L)).isTrue();
        assertThatCode(() -> noOp.bump("agent")).doesNotThrowAnyException();
    }

    @Test
    void redisFailure_failOpen_readsNotBlocked() {
        when(valueOps.get(anyString())).thenThrow(new RuntimeException("redis down"));
        org.mockito.Mockito.doThrow(new RuntimeException("redis down"))
                .when(valueOps).increment(anyString());

        assertThat(gate.version("agent")).isZero();
        assertThat(gate.ensureFresh("agent", 0L)).isTrue();
        assertThatCode(() -> gate.bump("agent")).doesNotThrowAnyException();
    }

    @Test
    void nonNumericVersion_failOpenAsZero() {
        when(valueOps.get(PREFIX + "agent")).thenReturn("corrupted");

        assertThat(gate.version("agent")).isZero();
        assertThat(gate.ensureFresh("agent", 0L)).isTrue();
    }
}
