package io.yunxi.fabric;

/**
 * 跨实例业务事件类型枚举（事件契约的一部分）。
 *
 * <p>yunxi 平台级业务事件，经 {@link CrossInstanceEventBus} 扇出：cluster 形态走 Redis pub/sub，
 * standalone 形态走进程内传输。每个枚举值对应一个逻辑通道（通道名 = {@code cross-instance:<NAME>}，
 * 由 {@link CrossInstanceEventBus} 约定），订阅方按类型路由、未知类型安全忽略。
 *
 * <p>事件类型：
 * <ul>
 *   <li>{@link #AGENT_DEF_CHANGED} — Agent 定义（agents dataId）快照发生增删改。</li>
 *   <li>{@link #TENANT_CONFIG_CHANGED} — 租户配置或租户→Agent 分配（allocation / tenants dataId）变更。</li>
 *   <li>{@link #SHARD_REBALANCE} — 实例成员集发生变更（上线 / 下线），需重算分片环。</li>
 *   <li>{@link #MCP_RECOVERED} — 构建期不可达的 MCP 服务器恢复，所有实例须重新布建受影响 Agent。</li>
 *   <li>{@link #AGENT_CAPABILITY_CHANGED} — Agent 终态能力或权限变更，所有实例精确重建目标 Agent，
 *       刷新构建期能力真值（长期记忆据此裁决过期的工具可用性断言）。</li>
 *   <li>{@link #AGENT_REMOVED} — Agent 定义被删除，payload 携带 {@code agentId} 供定点注销。</li>
 * </ul>
 *
 * <p>新增事件类型必须在此登记；订阅方对未识别的 {@code type} 一律安全忽略，避免未知类型导致处理失败。
 */
public enum CrossInstanceEventType {

    /** Agent 定义（agents dataId）快照变更。 */
    AGENT_DEF_CHANGED,

    /** 租户配置或租户→Agent 分配（allocation / tenants dataId）变更。 */
    TENANT_CONFIG_CHANGED,

    /** 实例成员集变更，需重算分片环。 */
    SHARD_REBALANCE,

    /** 构建期不可达的 MCP 服务器恢复：广播让所有实例重新布建，避免各实例 pending 表分叉。 */
    MCP_RECOVERED,

    /**
     * Agent 终态能力或权限变更（payload 携带 {@code agentId}）：广播让所有实例精确重建该 Agent。
     * 重建时从终态工具箱重新派生能力真值，注入长期记忆治理提示词，使过期的工具不可用结论自动失效。
     */
    AGENT_CAPABILITY_CHANGED,

    /**
     * Agent 定义被物理删除（payload 携带 {@code agentId}）：各实例对这一个 Agent 做定点注销，
     * 不重建其它 Agent、不打断在途会话。与 {@link #AGENT_DEF_CHANGED}（镜像一致性）并行，互不替代。
     */
    AGENT_REMOVED
}
