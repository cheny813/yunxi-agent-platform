package io.yunxi.definition;

/**
 * 定义平面。在线创建 Agent 的存储形态（head 行）：{@link AgentSpec} 定义本体 + 管理元数据。
 *
 * <p>与发布包定义（classpath 种子，存 ConfigCenter 的 {@code agent_spec} 类别）在存储层物理隔离：
 * 在线定义存独立类别，且 agentId 强制 {@code runtime:<tenantId>:<localName>} 命名空间。
 * 发布包定义的「比对后覆盖」只作用于裸名 agentId，物理上不可能覆盖在线定义——两层保险中的
 * 命名空间层由存储隔离实现，{@link #source()}（恒 {@link Source#ONLINE_CREATED}）作为审计元数据
 * 记录写入来源。</p>
 *
 * <p>纯数据 record，不携带运行时或框架语义；生命周期状态机 DRAFT → PUBLISHED（→ ARCHIVED）由
 * 运行时平面的管理服务驱动，读侧（装配）只消费 PUBLISHED 状态的定义。</p>
 */
public record RuntimeAgentDefinition(
        /** 在线定义唯一 id：强制 {@code runtime:<tenantId>:<localName>} 命名空间。 */
        String agentId,
        /** 定义本体：与发布包同一契约（唯一真相源形态），发布门禁校验通过后进入 PUBLISHED。 */
        AgentSpec spec,
        /** 生命周期状态：草稿不可装配，发布后进入运行时读侧。 */
        Status status,
        /** 写入来源，恒为 ONLINE_CREATED（与发布包 source=PUBLISHED_PACKAGE 区分，审计元数据）。 */
        Source source,
        /** 创建者统一身份（审计追溯用）。 */
        String createdBy,
        /** 所属租户（命名空间组成部分，同时是租户路由与灰度分发的归属键）。 */
        String tenantId,
        /** 当前版本号：从 1 开始，每次发布（或回滚回写）递增/回写。 */
        int version,
        /** 初次创建时间（ISO-8601 字符串，与身份绑定等 payload 时间字段约定一致）。 */
        String createdAt,
        /** 最近一次状态变更时间（ISO-8601 字符串）。 */
        String updatedAt) {

    /** 生命周期状态。 */
    public enum Status {
        /** 草稿：已写入但未通过发布门禁流程，读侧不消费。 */
        DRAFT,
        /** 已发布：通过门禁校验，读侧（Agent 装配）可见。 */
        PUBLISHED,
        /** 归档：从运行时读侧摘除，定义与版本历史保留。 */
        ARCHIVED
    }

    /** 定义来源。发布包定义不在本类别存储，此处只有在线创建。 */
    public enum Source {
        /** 在线创建（模板派生）。 */
        ONLINE_CREATED
    }

    /** 在线命名空间前缀。 */
    public static final String RUNTIME_PREFIX = "runtime:";

    /** 构造在线定义 agentId：{@code runtime:<tenantId>:<localName>}。 */
    public static String runtimeAgentId(String tenantId, String localName) {
        return RUNTIME_PREFIX + tenantId + ":" + localName;
    }

    /** 判断 agentId 是否属于在线命名空间。 */
    public static boolean isRuntimeAgentId(String agentId) {
        return agentId != null && agentId.startsWith(RUNTIME_PREFIX);
    }

    /** 从在线 agentId 提取 localName（{@code runtime:<tenantId>:<}localName{@code >}）。 */
    public String localName() {
        if (!isRuntimeAgentId(agentId)) {
            throw new IllegalArgumentException("非在线命名空间 agentId: " + agentId);
        }
        int secondColon = agentId.indexOf(':', RUNTIME_PREFIX.length());
        if (secondColon < 0) {
            throw new IllegalArgumentException("在线 agentId 缺少 localName 段: " + agentId);
        }
        return agentId.substring(secondColon + 1);
    }
}
