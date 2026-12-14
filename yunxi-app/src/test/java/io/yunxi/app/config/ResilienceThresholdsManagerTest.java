package io.yunxi.app.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.zaxxer.hikari.HikariConfig;
import io.yunxi.config.ConfigCenter;
import io.yunxi.config.ConfigFragment;
import io.yunxi.fabric.CrossInstanceEventBus;
import io.yunxi.fabric.CrossInstanceEventType;
import io.yunxi.fabric.InProcessMessageBus;
import io.yunxi.runtime.middleware.ResilienceThresholds;
import io.yunxi.runtime.middleware.ResilienceThresholdsHolder;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/**
 * resilience 阈值片段装载契约：片段缺失回落 yml 装配默认；片段生效即换值；广播触发重载；
 * 非法片段沿用当前值（fail-open）；参数校验集中一处。
 */
class ResilienceThresholdsManagerTest {

    @SuppressWarnings("unchecked")
    private static ObjectProvider<CrossInstanceEventBus> providerOf(CrossInstanceEventBus bus) {
        ObjectProvider<CrossInstanceEventBus> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(bus);
        return provider;
    }

    private static ResilienceProperties fallbackProps() {
        ResilienceProperties props = new ResilienceProperties();
        props.setSlidingWindowSize(12);
        props.setFailureRateThreshold(60);
        props.setLimitForPeriod(200);
        props.setLimitRefreshSeconds(2);
        props.setWaitOpenSeconds(40);
        return props;
    }

    private static ConfigCenter configCenterWith(ConfigFragment fragment) {
        ConfigCenter configCenter = mock(ConfigCenter.class);
        when(configCenter.getFragment(ResilienceThresholdsManager.FRAGMENT_ID)).thenReturn(fragment);
        return configCenter;
    }

    @Test
    void missingFragment_fallsBackToYmlDefaults() {
        ConfigCenter configCenter = mock(ConfigCenter.class);
        when(configCenter.getFragment(ResilienceThresholdsManager.FRAGMENT_ID))
                .thenThrow(new IllegalArgumentException("unknown fragment"));
        ResilienceThresholdsHolder holder = new ResilienceThresholdsHolder(ResilienceThresholds.defaults());
        new ResilienceThresholdsManager(holder, configCenter, fallbackProps(), providerOf(null));

        assertThat(holder.get()).isEqualTo(new ResilienceThresholds(12, 60, 200, 2, 40));
    }

    @Test
    void storedFragment_appliedToHolder() {
        ConfigCenter configCenter = configCenterWith(new ConfigFragment(
                ResilienceThresholdsManager.FRAGMENT_ID, ResilienceThresholdsManager.FRAGMENT_KIND,
                ResilienceThresholdsManager.toContent(new ResilienceThresholds(20, 70, 300, 3, 50))));
        ResilienceThresholdsHolder holder = new ResilienceThresholdsHolder(ResilienceThresholds.defaults());
        new ResilienceThresholdsManager(holder, configCenter, fallbackProps(), providerOf(null));

        assertThat(holder.get()).isEqualTo(new ResilienceThresholds(20, 70, 300, 3, 50));
        assertThat(managerOf(holder, configCenter).configured())
                .contains(new ResilienceThresholds(20, 70, 300, 3, 50));
    }

    @Test
    void invalidFragment_keepsCurrentValues() {
        ConfigCenter configCenter = configCenterWith(new ConfigFragment(
                ResilienceThresholdsManager.FRAGMENT_ID, ResilienceThresholdsManager.FRAGMENT_KIND,
                Map.of("slidingWindowSize", 0)));
        ResilienceThresholdsHolder holder = new ResilienceThresholdsHolder(
                new ResilienceThresholds(12, 60, 200, 2, 40));
        new ResilienceThresholdsManager(holder, configCenter, fallbackProps(), providerOf(null));

        assertThat(holder.get()).isEqualTo(new ResilienceThresholds(12, 60, 200, 2, 40));
    }

    @Test
    void invalidationBroadcast_triggersReload() {
        ConfigCenter configCenter = mock(ConfigCenter.class);
        when(configCenter.getFragment(ResilienceThresholdsManager.FRAGMENT_ID))
                .thenThrow(new IllegalArgumentException("absent"))
                .thenReturn(new ConfigFragment(
                        ResilienceThresholdsManager.FRAGMENT_ID, ResilienceThresholdsManager.FRAGMENT_KIND,
                        ResilienceThresholdsManager.toContent(new ResilienceThresholds(20, 70, 300, 3, 50))));
        ResilienceThresholdsHolder holder = new ResilienceThresholdsHolder(ResilienceThresholds.defaults());
        CrossInstanceEventBus bus = new CrossInstanceEventBus(new InProcessMessageBus());
        new ResilienceThresholdsManager(holder, configCenter, fallbackProps(), providerOf(bus));

        assertThat(holder.get().limitForPeriod()).isEqualTo(200);

        bus.publish(io.yunxi.fabric.CrossInstanceEvent.of(
                CrossInstanceEventType.AGENT_DEF_CHANGED, Map.of(), "test"));

        long deadline = System.currentTimeMillis() + 2000;
        while (holder.get().limitForPeriod() != 300 && System.currentTimeMillis() < deadline) {
            Thread.onSpinWait();
        }
        assertThat(holder.get().limitForPeriod()).isEqualTo(300);
    }

    @Test
    void validate_rejectsOutOfBounds() {
        assertThatThrownBy(() -> ResilienceThresholdsManager.validate(Map.of(
                "slidingWindowSize", 0, "failureRateThreshold", 50,
                "limitForPeriod", 100, "limitRefreshSeconds", 1, "waitOpenSeconds", 30)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ResilienceThresholdsManager.validate(Map.of(
                "slidingWindowSize", 10, "failureRateThreshold", 101,
                "limitForPeriod", 100, "limitRefreshSeconds", 1, "waitOpenSeconds", 30)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ResilienceThresholdsManager.validate(Map.of(
                "slidingWindowSize", 10, "failureRateThreshold", 50,
                "limitForPeriod", 100, "limitRefreshSeconds", 1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static ResilienceThresholdsManager managerOf(ResilienceThresholdsHolder holder,
            ConfigCenter configCenter) {
        return new ResilienceThresholdsManager(holder, configCenter, fallbackProps(), providerOf(null));
    }
}
