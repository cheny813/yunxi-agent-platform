package io.yunxi.app.billing;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/** 一次直调已预留的金额桶与待计量 token 桶句柄，保证结算或回滚最多执行一次。 */
public final class AiBudgetReservation {

    /** 单个已预留金额桶：结算按该桶对应价目主体的实际成本修正差额。 */
    record CostBucket(String key, long reserveMicros, boolean platformPriceScope) {
    }

    private final List<CostBucket> costBuckets = new ArrayList<>();
    private final Set<String> tokenKeys = new LinkedHashSet<>();
    private final AtomicBoolean completed = new AtomicBoolean(false);

    void addCostBucket(String key, long reserveMicros, boolean platformPriceScope) {
        costBuckets.add(new CostBucket(key, reserveMicros, platformPriceScope));
    }

    void addTokenKey(String key) {
        tokenKeys.add(key);
    }

    List<CostBucket> costBuckets() {
        return costBuckets;
    }

    Set<String> tokenKeys() {
        return tokenKeys;
    }

    boolean markCompleted() {
        return completed.compareAndSet(false, true);
    }
}
