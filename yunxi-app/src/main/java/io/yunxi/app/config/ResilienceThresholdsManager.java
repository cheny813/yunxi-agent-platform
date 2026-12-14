package io.yunxi.app.config;

import io.yunxi.config.ConfigCenter;
import io.yunxi.config.ConfigFragment;
import io.yunxi.fabric.CrossInstanceEventBus;
import io.yunxi.fabric.CrossInstanceEventType;
import io.yunxi.runtime.middleware.ResilienceThresholds;
import io.yunxi.runtime.middleware.ResilienceThresholdsHolder;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;

/**
 * resilience 阈值片段的唯一运行时装载器：片段存在时片段是唯一真相（缺失回落 yml 装配默认），
 * 构造期装载 + 订阅既有失效广播重载，经 {@link ResilienceThresholdsHolder} 运行期换值热生效。
 * 片段缺失 / 解析失败时沿用当前生效值（fail-open），不拒启、不清空。
 */
public class ResilienceThresholdsManager {

    /** 阈值片段的唯一 id（ConfigFragment.id）。 */
    public static final String FRAGMENT_ID = "resilience_thresholds";
    /** 阈值片段的语义 kind（ConfigFragment.kind）。 */
    public static final String FRAGMENT_KIND = "resilience";

    /** 失败率阈值合法上界（百分比）。 */
    private static final int FAILURE_RATE_UPPER_BOUND = 100;

    /** 装载降级告警的日志入口。 */
    private static final Logger log = LoggerFactory.getLogger(ResilienceThresholdsManager.class);

    /** 阈值持有者：热调整作用层。 */
    private final ResilienceThresholdsHolder holder;
    /** 配置中心：阈值片段的唯一读取方。 */
    private final ConfigCenter configCenter;
    /** yml 装配默认：片段缺失时的回落值。 */
    private final ResilienceProperties fallbackProperties;

    /** 构造并接管持有者：装载已存片段、订阅失效广播（事件总线缺失时只做启动装载）。 */
    public ResilienceThresholdsManager(ResilienceThresholdsHolder holder, ConfigCenter configCenter,
            ResilienceProperties fallbackProperties,
            ObjectProvider<CrossInstanceEventBus> eventBusProvider) {
        this.holder = Objects.requireNonNull(holder, "holder");
        this.configCenter = Objects.requireNonNull(configCenter, "configCenter");
        this.fallbackProperties = Objects.requireNonNull(fallbackProperties, "fallbackProperties");
        CrossInstanceEventBus bus = eventBusProvider == null ? null : eventBusProvider.getIfAvailable();
        if (bus != null) {
            bus.subscribe(CrossInstanceEventType.AGENT_DEF_CHANGED, event -> reload());
        }
        reload();
    }

    /** 从片段重载并应用；片段缺失回落 yml 默认，内容非法沿用当前生效值。 */
    public void reload() {
        try {
            holder.set(readStored().orElseGet(this::fallbackThresholds));
        } catch (RuntimeException malformed) {
            log.warn("[resilience] 阈值片段内容非法，沿用当前生效值: {}", malformed.getMessage());
        }
    }

    /** 已存片段的阈值；片段缺失或内容非法时返回 empty。 */
    public Optional<ResilienceThresholds> configured() {
        return readStored();
    }

    /** yml 装配默认阈值（片段缺失时的生效值）。 */
    public ResilienceThresholds fallbackThresholds() {
        return new ResilienceThresholds(
                fallbackProperties.getSlidingWindowSize(),
                fallbackProperties.getFailureRateThreshold(),
                fallbackProperties.getLimitForPeriod(),
                fallbackProperties.getLimitRefreshSeconds(),
                fallbackProperties.getWaitOpenSeconds());
    }

    /** 校验并把片段内容解析为阈值：五个字段必填且在界内，任一不满足抛 {@link IllegalArgumentException}。 */
    public static ResilienceThresholds validate(Map<String, Object> fields) {
        int slidingWindowSize = intField(fields, "slidingWindowSize");
        int failureRateThreshold = intField(fields, "failureRateThreshold");
        int limitForPeriod = intField(fields, "limitForPeriod");
        int limitRefreshSeconds = intField(fields, "limitRefreshSeconds");
        int waitOpenSeconds = intField(fields, "waitOpenSeconds");
        if (slidingWindowSize < 1 || slidingWindowSize > FAILURE_RATE_UPPER_BOUND * 100) {
            throw new IllegalArgumentException("slidingWindowSize 越界（≥1）: " + slidingWindowSize);
        }
        if (failureRateThreshold < 1 || failureRateThreshold > FAILURE_RATE_UPPER_BOUND) {
            throw new IllegalArgumentException(
                    "failureRateThreshold 越界（1..100）: " + failureRateThreshold);
        }
        if (limitForPeriod < 1 || limitForPeriod > FAILURE_RATE_UPPER_BOUND * 1000) {
            throw new IllegalArgumentException("limitForPeriod 越界（≥1）: " + limitForPeriod);
        }
        if (limitRefreshSeconds < 1 || limitRefreshSeconds > FAILURE_RATE_UPPER_BOUND) {
            throw new IllegalArgumentException("limitRefreshSeconds 越界（≥1）: " + limitRefreshSeconds);
        }
        if (waitOpenSeconds < 1 || waitOpenSeconds > FAILURE_RATE_UPPER_BOUND * 10) {
            throw new IllegalArgumentException("waitOpenSeconds 越界（≥1）: " + waitOpenSeconds);
        }
        return new ResilienceThresholds(
                slidingWindowSize, failureRateThreshold, limitForPeriod, limitRefreshSeconds, waitOpenSeconds);
    }

    /** 阈值转片段内容，供管理端写入 ConfigCenter。 */
    public static Map<String, Object> toContent(ResilienceThresholds thresholds) {
        return Map.of(
                "slidingWindowSize", thresholds.slidingWindowSize(),
                "failureRateThreshold", thresholds.failureRateThreshold(),
                "limitForPeriod", thresholds.limitForPeriod(),
                "limitRefreshSeconds", thresholds.limitRefreshSeconds(),
                "waitOpenSeconds", thresholds.waitOpenSeconds());
    }

    /** 读取已存片段并解析；片段缺失返回 empty，内容非法抛异常（调用方决定降级语义）。 */
    private Optional<ResilienceThresholds> readStored() {
        ConfigFragment fragment;
        try {
            fragment = configCenter.getFragment(FRAGMENT_ID);
        } catch (RuntimeException absent) {
            return Optional.empty();
        }
        return Optional.of(validate(fragment.content() == null ? Map.of() : fragment.content()));
    }

    /** 读取整数字段（兼容 Number 与数字字符串），缺失抛异常。 */
    private static int intField(Map<String, Object> fields, String name) {
        Object value = fields.get(name);
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value instanceof String text && !text.isBlank()) {
            return Integer.parseInt(text.trim());
        }
        throw new IllegalArgumentException("缺少字段 " + name);
    }
}
