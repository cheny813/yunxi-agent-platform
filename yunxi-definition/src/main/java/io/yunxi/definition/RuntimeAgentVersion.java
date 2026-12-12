package io.yunxi.definition;

/**
 * 定义平面。在线创建 Agent 的版本历史行：每次发布（含回滚回写）固化一条不可变快照。
 *
 * <p>回滚 = 把历史行的 spec 回写到 head（在线定义当前态）并广播失效——不删除、不改写任何
 * 历史行，历史只追加。存储键为 {@code agentId:v<version>}，与 head 分属不同类别，互不覆盖。</p>
 */
public record RuntimeAgentVersion(
        /** 归属的在线 agentId。 */
        String agentId,
        /** 版本号（与 head 中该次发布时的版本一致）。 */
        int version,
        /** 该版本固化的定义本体快照。 */
        AgentSpec spec,
        /** 固化时的生命周期状态。 */
        RuntimeAgentDefinition.Status status,
        /** 操作者统一身份。 */
        String createdBy,
        /** 固化时间（ISO-8601 字符串）。 */
        String createdAt,
        /** 操作备注（发布说明 / 回滚原因）。 */
        String note,
        /** 固化时的能力编译元数据；回滚须按它重编译并核验哈希后回写。 */
        RuntimeAgentCompilation compilation) {

    /** 历史行存储键：{@code <agentId>:v<version>}。 */
    public String itemId() {
        return agentId + ":v" + version;
    }
}
