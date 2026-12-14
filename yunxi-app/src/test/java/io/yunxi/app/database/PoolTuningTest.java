package io.yunxi.app.database;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.yunxi.config.ConfigFragment;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 池参数片段内容的解析与校验契约：坏内容进不来，字段语义与边界固定。 */
class PoolTuningTest {

    @Test
    void fromFragment_parsesPoolEntries() {
        ConfigFragment fragment = new ConfigFragment(PoolTuning.FRAGMENT_ID, PoolTuning.FRAGMENT_KIND,
                Map.of("pools", Map.of(
                        "yunxi-config-center-pool", Map.of("maximumPoolSize", 6, "minimumIdle", 2),
                        "yunxi-skill-store", Map.of("maximumPoolSize", 20, "minimumIdle", 4))));

        Map<String, PoolTuning> tunings = PoolTuning.fromFragment(fragment);

        assertThat(tunings).containsKeys("yunxi-config-center-pool", "yunxi-skill-store");
        assertThat(tunings.get("yunxi-config-center-pool").maximumPoolSize()).isEqualTo(6);
        assertThat(tunings.get("yunxi-config-center-pool").minimumIdle()).isEqualTo(2);
        assertThat(tunings.get("yunxi-skill-store").maximumPoolSize()).isEqualTo(20);
    }

    @Test
    void fromFragment_missingPoolsSection_isEmpty() {
        assertThat(PoolTuning.fromFragment(
                new ConfigFragment(PoolTuning.FRAGMENT_ID, PoolTuning.FRAGMENT_KIND, Map.of())))
                .isEmpty();
    }

    @Test
    void fromFragment_nullFragment_isEmpty() {
        assertThat(PoolTuning.fromFragment(null)).isEmpty();
    }

    @Test
    void maximumPoolSize_outOfBounds_rejected() {
        assertThatThrownBy(() -> PoolTuning.fromEntry("p1", Map.of("maximumPoolSize", 0, "minimumIdle", 1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maximumPoolSize");
        assertThatThrownBy(() -> PoolTuning.fromEntry("p1", Map.of("maximumPoolSize", 129, "minimumIdle", 1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maximumPoolSize");
    }

    @Test
    void minimumIdle_aboveMaximum_rejected() {
        assertThatThrownBy(() -> PoolTuning.fromEntry("p1", Map.of("maximumPoolSize", 4, "minimumIdle", 5)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("minimumIdle");
    }

    @Test
    void missingFields_rejected() {
        assertThatThrownBy(() -> PoolTuning.fromEntry("p1", Map.of("minimumIdle", 1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PoolTuning.fromEntry("p1", Map.of("maximumPoolSize", 4)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void blankPoolName_rejected() {
        assertThatThrownBy(() -> PoolTuning.fromEntry(" ", Map.of("maximumPoolSize", 4, "minimumIdle", 1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void toContent_roundTrips() {
        List<PoolTuning> tunings = List.of(
                new PoolTuning("p1", 6, 2),
                new PoolTuning("p2", 10, 1));

        Map<String, Object> content = PoolTuning.toContent(tunings);

        Map<String, PoolTuning> parsed = PoolTuning.fromFragment(
                new ConfigFragment(PoolTuning.FRAGMENT_ID, PoolTuning.FRAGMENT_KIND, content));
        assertThat(parsed).isEqualTo(Map.of(
                "p1", new PoolTuning("p1", 6, 2),
                "p2", new PoolTuning("p2", 10, 1)));
    }
}
