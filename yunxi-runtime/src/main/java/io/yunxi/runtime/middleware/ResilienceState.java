package io.yunxi.runtime.middleware;

/**
 * 集群韧性状态契约：限流计数与熔断状态的唯一真相源。
 *
 * <p>集群是唯一部署形态，因此本契约是<strong>必需</strong>依赖（非可选增强），生产由 Redis 实现。
 * 放在 runtime 模块（而非具体 Redis 实现处）是为了让韧性中间件只依赖抽象、不绑定存储技术；
 * 装配由平台平面负责，符合「契约在下、实现在上」的依赖方向。
 *
 * <p>实现必须保证：① 计数跨实例累加而非各算各的；② 状态读写原子（Lua 或 CAS）；
 * ③ 后端不可用时 fail-open（限流放行、熔断关闭），不因治理组件故障拖垮业务。
 */
public interface ResilienceState {

    /**
     * 尝试获取一次调用许可（集群限流）。
     *
     * @param key           限流维度键（模型 / 工具）
     * @param limit         窗口内最大许可数
     * @param windowSeconds 固定窗口秒数
     * @return true 放行；false 超出集群配额
     */
    boolean acquirePermission(String key, int limit, int windowSeconds);

    /**
     * 查询集群熔断状态：任一实例打开的熔断对全体生效。
     *
     * @param key 熔断维度键
     * @return true 表示 OPEN（拒绝调用）
     */
    boolean isCircuitOpen(String key);

    /**
     * 回写一次调用结果，驱动共享熔断状态机。
     *
     * @param key                  熔断维度键
     * @param success              是否成功
     * @param failureRateThreshold 失败率阈值（百分比）
     * @param minCalls             触发判定所需最小样本数
     * @param openSeconds          OPEN 状态持续秒数
     */
    void recordOutcome(String key, boolean success, int failureRateThreshold, int minCalls, int openSeconds);
}
