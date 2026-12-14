package io.yunxi.app.config;

import io.yunxi.app.DurableCutoverPolicy;
import io.yunxi.app.DurableCutoverPolicyHolder;
import io.yunxi.config.ConfigCenter;
import io.yunxi.config.ConfigFragment;
import io.yunxi.fabric.CrossInstanceEventBus;
import io.yunxi.fabric.CrossInstanceEventType;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;

/**
 * 切流片段的唯一运行时装载器：片段存在时片段是唯一真相（缺失回落启动期 yml 值），构造期装载 +
 * 订阅失效广播重载，经 {@link DurableCutoverPolicyHolder} 换引用热生效。片段缺失 / 内容非法时
 * 沿用当前生效策略（fail-open），不拒启、不静默全局切换。
 */
public class DurableCutoverManager {

    /** 切流片段唯一 id。 */
    public static final String FRAGMENT_ID = "durable_cutover";
    /** 切流片段语义 kind。 */
    public static final String FRAGMENT_KIND = "durable";

    /** 装载降级告警入口。 */
    private static final Logger log = LoggerFactory.getLogger(DurableCutoverManager.class);

    /** 切流策略持有者：热切流作用层。 */
    private final DurableCutoverPolicyHolder holder;
    /** 配置中心：切流片段唯一读取方。 */
    private final ConfigCenter configCenter;
    /** 启动期默认策略（片段缺失时回落）。 */
    private final DurableCutoverPolicy fallback;

    /** 构造并接管持有者：装载已存片段、订阅失效广播。 */
    public DurableCutoverManager(ConfigCenter configCenter, DurableCutoverPolicyHolder holder,
            DurableCutoverPolicy fallback, ObjectProvider<CrossInstanceEventBus> eventBusProvider) {
        this.configCenter = Objects.requireNonNull(configCenter, "configCenter");
        this.holder = Objects.requireNonNull(holder, "holder");
        this.fallback = Objects.requireNonNull(fallback, "fallback");
        CrossInstanceEventBus bus = eventBusProvider == null ? null : eventBusProvider.getIfAvailable();
        if (bus != null) {
            bus.subscribe(CrossInstanceEventType.AGENT_DEF_CHANGED, event -> reload());
        }
        reload();
    }

    /** 从片段重载并应用；片段缺失回落启动默认，内容非法沿用当前策略。 */
    public void reload() {
        try {
            holder.set(readStored().orElse(fallback));
        } catch (RuntimeException malformed) {
            log.warn("[durable-cutover] 切流片段内容非法，沿用当前策略: {}", malformed.getMessage());
        }
    }

    /** 已配置的切流策略（片段存在且合法时）。 */
    public Optional<DurableCutoverPolicy> configured() {
        return readStored();
    }

    /** 校验并解析片段内容为策略：allTenants 必填布尔，tenantIds 必填字符串列表。 */
    public static DurableCutoverPolicy validate(Map<String, Object> fields) {
        Object rawAll = fields == null ? null : fields.get("allTenants");
        boolean allTenants;
        if (rawAll instanceof Boolean b) {
            allTenants = b;
        } else if (rawAll instanceof String text
                && ("true".equalsIgnoreCase(text.trim()) || "false".equalsIgnoreCase(text.trim()))) {
            allTenants = Boolean.parseBoolean(text.trim());
        } else {
            throw new IllegalArgumentException("字段 allTenants 必须是布尔值");
        }
        Object rawIds = fields.get("tenantIds");
        if (!(rawIds instanceof Collection<?> ids)) {
            throw new IllegalArgumentException("缺少字段 tenantIds");
        }
        Set<String> tenantIds = new LinkedHashSet<>();
        for (Object id : ids) {
            if (!(id instanceof String text) || text.isBlank()) {
                throw new IllegalArgumentException("tenantIds 含空白或非法条目");
            }
            tenantIds.add(text.trim());
        }
        return new DurableCutoverPolicy(allTenants, tenantIds);
    }

    /** 策略转片段内容，供管理端写入 ConfigCenter。 */
    public static Map<String, Object> toContent(DurableCutoverPolicy policy) {
        return Map.of(
                "allTenants", policy.allTenants(),
                "tenantIds", new ArrayList<>(policy.tenantIds()));
    }

    /** 读取已存片段并解析；片段缺失返回 empty，内容非法抛异常。 */
    private Optional<DurableCutoverPolicy> readStored() {
        ConfigFragment fragment;
        try {
            fragment = configCenter.getFragment(FRAGMENT_ID);
        } catch (RuntimeException absent) {
            return Optional.empty();
        }
        return Optional.of(validate(fragment.content() == null ? Map.of() : fragment.content()));
    }
}
