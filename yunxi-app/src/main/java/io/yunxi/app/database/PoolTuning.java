package io.yunxi.app.database;

import io.yunxi.config.ConfigCenter;
import io.yunxi.config.ConfigFragment;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 数据库连接池参数调优条目：单个池的 {@code maximumPoolSize} / {@code minimumIdle}。
 *
 * <p>以 ConfigCenter 通用配置片段（id={@link #FRAGMENT_ID}）为唯一真相源持久化，经既有跨实例
 * 失效广播驱动各实例的 {@link DatabasePoolManager} 热应用；解析与校验集中在本类，坏内容拒绝进入。
 */
public record PoolTuning(String poolName, int maximumPoolSize, int minimumIdle) {

    /** 池参数片段的唯一 id（ConfigFragment.id）。 */
    public static final String FRAGMENT_ID = "db-pool-config";
    /** 池参数片段的语义 kind（ConfigFragment.kind）。 */
    public static final String FRAGMENT_KIND = "database_pool";

    /** 非法条目跳过告警的日志入口。 */
    private static final Logger log = LoggerFactory.getLogger(PoolTuning.class);

    /** 最大连接数允许上界：超出视为误配置，拒绝写入。 */
    private static final int MAXIMUM_POOL_SIZE_UPPER_BOUND = 128;

    /**
     * 从片段内容解析全部池条目；片段为 null 或缺 pools 段时返回空映射（池保持装配默认）。
     * 单条目非法时 WARN 跳过该条目、其余条目照常返回（逐条目容错，坏条目不清空好配置）。
     */
    public static Map<String, PoolTuning> fromFragment(ConfigFragment fragment) {
        if (fragment == null || fragment.content() == null) {
            return Map.of();
        }
        Object pools = fragment.content().get("pools");
        if (!(pools instanceof Map<?, ?> poolMap)) {
            return Map.of();
        }
        Map<String, PoolTuning> result = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : poolMap.entrySet()) {
            if (!(entry.getKey() instanceof String name) || !(entry.getValue() instanceof Map<?, ?> raw)) {
                throw new IllegalArgumentException("db-pool-config pools 段条目结构非法: " + entry);
            }
            try {
                Map<String, Object> fields = castStringKeys(raw);
                result.put(name, fromEntry(name, fields));
            } catch (RuntimeException invalid) {
                log.warn("[db-pool] 池参数条目非法，跳过（池={}）: {}", name, invalid.getMessage());
            }
        }
        return Map.copyOf(result);
    }

    /** 解析并校验单个池条目：池名非空、maximumPoolSize ∈ [1,128]、minimumIdle ≥ 1 且 ≤ maximumPoolSize。 */
    public static PoolTuning fromEntry(String poolName, Map<String, Object> fields) {
        if (poolName == null || poolName.isBlank()) {
            throw new IllegalArgumentException("池名不能为空白");
        }
        Integer maximum = intField(fields, "maximumPoolSize");
        Integer minimum = intField(fields, "minimumIdle");
        if (maximum == null || minimum == null) {
            throw new IllegalArgumentException(
                    "池 " + poolName + " 缺少 maximumPoolSize / minimumIdle 字段");
        }
        if (maximum < 1 || maximum > MAXIMUM_POOL_SIZE_UPPER_BOUND) {
            throw new IllegalArgumentException(
                    "池 " + poolName + " maximumPoolSize 越界（1.." + MAXIMUM_POOL_SIZE_UPPER_BOUND + "）: " + maximum);
        }
        if (minimum < 1 || minimum > maximum) {
            throw new IllegalArgumentException(
                    "池 " + poolName + " minimumIdle 非法（须 ≥1 且 ≤ maximumPoolSize）: " + minimum);
        }
        return new PoolTuning(poolName, maximum, minimum);
    }

    /** 全部池条目转片段内容（pools 段），供管理端写入 ConfigCenter。 */
    public static Map<String, Object> toContent(List<PoolTuning> tunings) {
        Map<String, Object> pools = new LinkedHashMap<>();
        for (PoolTuning tuning : tunings) {
            Objects.requireNonNull(tuning, "tuning");
            pools.put(tuning.poolName(), Map.of(
                    "maximumPoolSize", tuning.maximumPoolSize(),
                    "minimumIdle", tuning.minimumIdle()));
        }
        return Map.of("pools", pools);
    }

    /** 从已存片段读取某池的配置条目；片段缺失或池未配置时返回 null。 */
    public static PoolTuning storedTuningFor(ConfigCenter configCenter, String poolName) {
        try {
            return fromFragment(configCenter.getFragment(FRAGMENT_ID)).get(poolName);
        } catch (RuntimeException absent) {
            return null;
        }
    }

    /** 读取整数字段（兼容 Number 与数字字符串），字段缺失返回 null。 */
    private static Integer intField(Map<String, Object> fields, String name) {
        Object value = fields.get(name);
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value instanceof String text && !text.isBlank()) {
            return Integer.valueOf(text.trim());
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castStringKeys(Map<?, ?> raw) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : raw.entrySet()) {
            if (!(entry.getKey() instanceof String key)) {
                throw new IllegalArgumentException("db-pool-config 字段键须为字符串: " + entry.getKey());
            }
            result.put(key, entry.getValue());
        }
        return result;
    }
}
