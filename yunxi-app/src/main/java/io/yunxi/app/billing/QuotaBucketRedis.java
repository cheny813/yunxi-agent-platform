package io.yunxi.app.billing;

import org.springframework.data.redis.core.script.RedisScript;

/**
 * 配额与预算桶共享的 Redis Lua 原子脚本与键空间定义。
 *
 * <p>客户配额桶与受治理直调预算守卫共用同一份 Lua 脚本与键命名，防止同一桶因两处键字符串漂移而重复计量。</p>
 */
public final class QuotaBucketRedis {

    /** 客户配额 Redis 键前缀（与既有配额桶完全兼容）。 */
    public static final String TENANT_KEY_PREFIX = "yunxi:tenant-quota:";

    /** AI 场景预算 Redis 键前缀。 */
    public static final String AI_BUDGET_KEY_PREFIX = "yunxi:ai-budget:";

    /** token 增量累加脚本：INCRBY 增量；键无 TTL 时补 24h 固定窗口。 */
    public static final RedisScript<Long> INCRBY_TOKENS_SCRIPT = RedisScript.of(
            "local v = redis.call('incrby', KEYS[1], ARGV[1])\n"
                    + "if redis.call('ttl', KEYS[1]) < 0 then redis.call('expire', KEYS[1], 86400) end\nreturn v",
            Long.class);

    /** 金额桶预留/结算共用脚本：INCRBY 增量（可为负）；结果 <=0 删键，其余无 TTL 补 24h 窗口。 */
    public static final RedisScript<Long> COST_BUCKET_SCRIPT = RedisScript.of(
            "local v = redis.call('incrby', KEYS[1], ARGV[1])\n"
                    + "if v <= 0 then redis.call('del', KEYS[1])\n"
                    + "elseif redis.call('ttl', KEYS[1]) < 0 then redis.call('expire', KEYS[1], 86400) end\nreturn v",
            Long.class);

    private QuotaBucketRedis() {
    }

    public static String tenantTokenKey(String tenantId) {
        return TENANT_KEY_PREFIX + tenantId + ":tokens:daily";
    }

    public static String tenantCostKey(String tenantId) {
        return TENANT_KEY_PREFIX + tenantId + ":cost:daily";
    }

    public static String orgTokenKey(String tenantId, String orgId) {
        return TENANT_KEY_PREFIX + tenantId + ":org:" + orgId + ":tokens:daily";
    }

    public static String orgCostKey(String tenantId, String orgId) {
        return TENANT_KEY_PREFIX + tenantId + ":org:" + orgId + ":cost:daily";
    }

    public static String sceneTokenKey(String budgetKey) {
        return AI_BUDGET_KEY_PREFIX + budgetKey + ":tokens:daily";
    }

    public static String sceneCostKey(String budgetKey) {
        return AI_BUDGET_KEY_PREFIX + budgetKey + ":cost:daily";
    }
}
