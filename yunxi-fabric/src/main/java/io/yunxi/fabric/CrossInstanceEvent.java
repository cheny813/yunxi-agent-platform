package io.yunxi.fabric;

import java.util.Collections;
import java.util.Map;

/**
 * 跨实例业务事件信封（事件契约的核心载荷）。
 *
 * <p>设计要点：
 * <ul>
 *   <li>{@code type} — {@link CrossInstanceEventType}，订阅方据此路由；未知类型安全忽略。</li>
 *   <li>{@code version} — 契约版本（当前 {@code "1"}），供订阅方按版本处理或拒绝。</li>
 *   <li>{@code payload} — 自包含的业务数据（{@code Map}，JSON 友好），订阅方按 type 解读，禁止引用内部状态。</li>
 *   <li>{@code sourceInstanceKey} — 发起实例标识，订阅方可据此跳过自身广播，避免冗余刷新。</li>
 *   <li>{@code timestamp} — 发起时间戳（毫秒）。</li>
 * </ul>
 *
 * <p>序列化：经 {@link CrossInstanceEventBus} 转为 {@code Map<String,Object>} 后由底层 RedisMessageBus
 * 写 JSON；接收侧用 Jackson {@code convertValue} 还原，故字段需具备标准 getter/setter。
 */
public class CrossInstanceEvent {

    /** 事件类型，订阅方据此路由；未知类型安全忽略。 */
    private CrossInstanceEventType type;
    /** 事件契约版本（当前 "1"）。 */
    private String version;
    /** 自包含业务数据：key=字段名，value=JSON 友好值，订阅方按 type 解读。 */
    private Map<String, Object> payload;
    /** 发起实例标识，订阅方可据此跳过自身广播。 */
    private String sourceInstanceKey;
    /** 发起时间戳（毫秒）。 */
    private long timestamp;

    /** Jackson 反序列化所需的无参构造。 */
    public CrossInstanceEvent() {
        // Jackson 反序列化需要无参构造
    }

    /** 由 Builder 构建：payload 为 null 时用空 Map。 */
    private CrossInstanceEvent(Builder b) {
        this.type = b.type;
        this.version = b.version;
        this.payload = b.payload != null ? b.payload : Collections.emptyMap();
        this.sourceInstanceKey = b.sourceInstanceKey;
        this.timestamp = b.timestamp;
    }

    /** 创建事件 Builder（version 默认契约版本，timestamp 默认当前时间）。 */
    public static Builder builder() {
        return new Builder();
    }

    /** 便捷工厂：以当前时间戳与默认契约版本构造一个事件。 */
    public static CrossInstanceEvent of(
            CrossInstanceEventType type, Map<String, Object> payload, String sourceInstanceKey) {
        return builder()
                .type(type)
                .payload(payload)
                .sourceInstanceKey(sourceInstanceKey)
                .build();
    }

    /** 获取事件类型。 */
    public CrossInstanceEventType getType() {
        return type;
    }

    /** 设置事件类型。 */
    public void setType(CrossInstanceEventType type) {
        this.type = type;
    }

    /** 获取事件契约版本。 */
    public String getVersion() {
        return version;
    }

    /** 设置事件契约版本。 */
    public void setVersion(String version) {
        this.version = version;
    }

    /** 获取业务数据载荷。 */
    public Map<String, Object> getPayload() {
        return payload;
    }

    /** 设置业务数据载荷。 */
    public void setPayload(Map<String, Object> payload) {
        this.payload = payload;
    }

    /** 获取发起实例标识。 */
    public String getSourceInstanceKey() {
        return sourceInstanceKey;
    }

    /** 设置发起实例标识。 */
    public void setSourceInstanceKey(String sourceInstanceKey) {
        this.sourceInstanceKey = sourceInstanceKey;
    }

    /** 获取发起时间戳（毫秒）。 */
    public long getTimestamp() {
        return timestamp;
    }

    /** 设置发起时间戳（毫秒）。 */
    public void setTimestamp(long timestamp) {
        this.timestamp = timestamp;
    }

    /** 事件构造器：version 默认契约版本、timestamp 默认当前时间。 */
    public static final class Builder {
        /** 事件类型。 */
        private CrossInstanceEventType type;
        /** 契约版本（默认 "1"）。 */
        private String version = CrossInstanceEventBus.CONTRACT_VERSION;
        /** 业务数据载荷。 */
        private Map<String, Object> payload;
        /** 发起实例标识。 */
        private String sourceInstanceKey;
        /** 发起时间戳（毫秒，默认当前时间）。 */
        private long timestamp = System.currentTimeMillis();

        /** 设置事件类型。 */
        public Builder type(CrossInstanceEventType type) {
            this.type = type;
            return this;
        }

        /** 设置契约版本。 */
        public Builder version(String version) {
            this.version = version;
            return this;
        }

        /** 设置业务数据载荷。 */
        public Builder payload(Map<String, Object> payload) {
            this.payload = payload;
            return this;
        }

        /** 设置发起实例标识。 */
        public Builder sourceInstanceKey(String sourceInstanceKey) {
            this.sourceInstanceKey = sourceInstanceKey;
            return this;
        }

        /** 设置发起时间戳（毫秒）。 */
        public Builder timestamp(long timestamp) {
            this.timestamp = timestamp;
            return this;
        }

        /** 构建事件实例（payload 为 null 时置空 Map）。 */
        public CrossInstanceEvent build() {
            return new CrossInstanceEvent(this);
        }
    }
}
