# 更新日志

面向用户与贡献者，按 [Keep a Changelog](https://keepachangelog.com/) 记录用户可见的能力、破坏性变更与修复。当前 `2.x` 与 [AgentScope-Java](https://github.com/agentscope-ai/agentscope-java) 版本同步；`1.x` / `3.x` 为早期独立版本线。

---

## [Unreleased]

### 新增

- **流式静默期心跳**：web 入口（`/api/conversations/stream`）与 OpenAI 兼容入口（`/v1/chat/completions` 流式）在长静默期（推理 / 工具执行无事件）按固定间隔（默认 15 秒）下发 SSE 注释帧保活，防止中间层或客户端把无字节的连接当成死连接掐断；标准 SSE 解析器忽略注释帧，业务事件流不受影响。
- **坏包请求观测**：请求体反序列化失败（含非 UTF-8 编码等）在默认 400 语义之外补记方法 / 路径 / 来源地址 / Content-Type / 失败原因诊断日志，便于定位发来坏包的客户端。
- **管理控制台前后端分离**：`yunxi-admin-web` 独立静态部署（不随后端 jar 分发），后端移除 `/admin/**` 静态放行（匿名访问回落统一认证 401）；构建脚本产物只落 `yunxi-admin-web/dist/`。
- **参考前端第三方应用接入**：`yunxi-nutritionist-web` dev 代理支持以应用凭证三头（`X-Yunxi-App-Id` / `X-Yunxi-Key-Id` / `X-Yunxi-Secret`）调用数据面 API（`YUNXI_APP_ID` / `YUNXI_APP_KEY_ID` / `YUNXI_APP_SECRET`），未配置时回退平台用户 Basic；作为第三方应用接入的参考实现。
- **技能配置片段**：新增 `config/skills.yml` 集中登记 `yunxi.skill.dynamic.enabled`（默认 true；false 时技能仓库构建期冻结），并入配置加载清单。
- **轨迹采集桥**：构建应用自有 OpenTelemetry SDK，把框架 `OtelTracingMiddleware` 产生的 span 经 SpanProcessor 按轮次聚合落入轨迹存储（standalone 内存版容量淘汰 / cluster Redis），管理端 `/v1/admin/traces` 查询从此有真实数据；`yunxi.trace.ingest.enabled`（默认 true）关闭时中间件回退 no-op 零采集。
- **调度执行记录保留清理**：每日按 `finished_at` 删除超过保留期的调度执行记录（`yunxi.scheduler.run-retention-days`，默认 30，<=0 禁用），防止 append-only 记录表随触发次数无界增长。
- **调度结果闭环**：定时任务每次触发的终态（状态、错误码、Agent 回复全文）落库为调度执行记录，管理端可按租户查询（`GET /v1/admin/scheduled-runs`）；调度段新增可选 `webhookUrl`，非空时终态以 JSON POST 到该地址（群机器人 webhook 直接可用），发送失败仅告警不影响执行。
- **身份绑定批量导入**：管理员可经 `POST /v1/admin/identity-links/import` 从已装配的身份来源（`IdentitySource` SPI）批量导入渠道身份绑定，返回新建/换绑/不变分类计数；内建零依赖 CSV 静态来源，未配置 `yunxi.identity.import.csv-path` 时默认关。导入与单条绑定共用同一换绑告警与审计语义。
- **技能动态加载开关**：新增 `yunxi.skill.dynamic.enabled`（默认 true 保持现行为）；设为 false 时技能仓库在构建期冻结为静态快照，不再逐调用重载，适用于技能集稳定的部署形态。
- **在线创建 Agent**：管理员可从发布包模板派生在线 Agent，经发布门禁校验后热装配、版本回滚；派生过程结构上不可扩权，能力段原样继承模板。
- **管理控制台**：Vue 3 单页提供应用注册、凭证创建/轮换/撤销、系统状态；前后端分离，独立静态部署（不随后端 jar 分发），数据接口仍受角色校验。
- **第三方应用直连（M2M）**：应用凭证三头认证接入安全链，验签通过即绑定归属租户，失败一律 401。
- **意图驱动路由**：未指定 Agent 的请求走归一化 → 候选收窄 → 闭集分类 → 决策融合管线，支持配置回退纯关键词路由。
- **调用者策略**：运行期按调用者身份做工具参数级 allow/deny/ask 授权，与构建期权限门形成两道防线。
- **多渠道身份归一**：IM 渠道原始用户经绑定归一到平台统一身份，跨渠道共享会话与权限视图。
- **统一执行内核**：四协议经同一执行契约驱动 Agent，A2A 由薄适配器委托内核；会话闸门、身份与错误语义统一。
- **应用级共享 A2A 执行池**：消除 agent 热装配/下线时的线程池泄漏，受 Spring 生命周期统一关闭。
- **推理轨迹数据模型**：`TraceRecord` / `TraceStore` 统一结构化轨迹，SSE 与 AG-UI 由框架原生事件流产生；轨迹查询与回放端点尚在规划中。
- **LLM 可观测性**：逐次调用日志与 OpenTelemetry token / 耗时指标。

### 变更

- **模块体系按平面重组**：统一 `io.yunxi.*` 命名，横切关切收敛为单一装配入口；旧模块归档至 `legacy/`。
- **配置一致性**：配置写入与变更信号同事务提交，读路径追平数据库变更日志；安全闸门直读数据库，避免镜像落后窗口内撤销放行。
- **身份传播统一**：四协议把完整身份随命令下沉执行内核，协议层只做翻译；AG-UI / IM 的异步入口经请求载体显式传递服务端身份。
- **强制共享基础设施**：凭证版本栅栏、MCP 目录强制依赖 Redis / Nacos，standalone 与 cluster 行为一致。
- **Nacos 服务发现深化**：分片环仅纳入健康实例并按权重分配虚拟节点；不可达时降级为单实例并暴露可观测状态。

### 修复

- **Redis 配置前缀**：统一为 Spring Boot 3.x 的 `spring.data.redis.*`，修复连接配置被忽略导致的健康检查 503。
- **Chat Completions 缺参误报 500**：`/v1/chat/completions` 请求缺失 `model` 时明确拒绝为 400，不再穿透到框架注册表抛 `NullPointerException` 升格 500。
- **SSE 客户端断开误判执行错误**：客户端断开连接后再向已完成 emitter 下发事件不再抛出 `IllegalStateException`，避免把连接断开误记为 `EXECUTION_ERROR` 并刷出误导性堆栈。
- **营养师 Agent 子代理工具空转**：`resident-nutrition-assistant` 定义在构建期移除 `agent_spawn` / `agent_send` / `agent_list`（该 Agent 未开放子代理能力，运行期调用注定被权限拒绝，模型此前会反复空转重试）。
- **ERROR 分派身份丢失**：认证过滤器在错误分派时保留身份上下文，业务错误不再被升格为 401。
- **凭证跨实例即时生效**：撤销后其他实例下次验签即拒绝，不依赖广播最终一致。
- **模型拓扑启动校验**：本地 provider 的 llm 条目拒绝启动，离线演示需显式豁免。
- **工具白名单死规则**：示例定义中的 `memory` 更正为真实工具名，MCP 缺名跳过补 WARN。
- **A2A 执行期身份**：服务端身份快照经协议头传递到执行线程，恢复租户、工具授权与治理审计三道纵深。

---

## [2.0.3] - 2026-09-16

### 新增

- **统一推理轨迹**：`ReasoningSpan` + `TraceComposer` + `TraceStore`，SSE 与 AG-UI 作为轨迹投影；新增轨迹查询与回放 API。
- **能力装配体系**：Agent 装配按能力切片自注册，新增一类能力只需登记一行。
- **居民营养配餐助手**：面向成人 / 老人 / 孕产 / 慢病人群的独立 Agent 定义与评分标准。
- **意图引擎闭环**：意图路由、多域模型、规则 / LLM / 混合分类通道与热更新端点。
- **MCP 动态注册**：运行期 REST API 注册 / 注销 MCP 服务器，无需重启注入工具。

### 升级

- 底层框架升级至 AgentScope-Java 2.0.3 正式版，链路追踪改为框架原生中间件，权限模式全面透传原生枚举。

### 修复

- **OTLP 导出 404**：显式拼接 traces / metrics 信号路径，恢复正常上报。
- **Redis 序列化健壮性**：`ReasoningSpan` 派生 getter 不再被误序列化，跨实例回放恢复。
- **OpenAI 兼容代理 usage**：聚合真实 token 消耗，修复硬编码为 0 的问题。

---

## [2.0.0] - 2026-07-12

对应 AgentScope-Java 2.0.0 正式版。

### 破坏性变更

- 底层框架升至 2.0.0 正式版，全面对齐原生 API。
- 移除 `agent-gateway` / `agent-rule-engine` 模块；多租户隔离改为运行时注入。

### 新增

- MCP 真注册（SSE / STDIO / HTTP），权限引擎、应用层 RAG、Plan 模式、Skill 系统与韧性配置。

---

## [3.5.0] - 2026-06-26

### 破坏性变更

- 升级 AgentScope-Java 2.0.0-RC3：会话持久化、链路追踪、流式调用、中间件签名与事件体系均改为框架新 API。

### 新增

- Redis 后端条件装配；`ModelFactory` 集中注册；本地 Plan / SubTask 模型。

### 修复

- 启动参数强制 IPv4，修复 DNS 解析失败；SSE 异常写为 error 事件；Milvus 默认关闭。

---

## [3.4.0] - 2026-06-04

- 统一支持六种模型提供商；Shell 工具白名单与审批回调；提示注入防护；提示缓存配置化；生成参数全局配置。
- 移除自建 ChatModelProvider / CommandSafety，改复用框架内置能力。

## [3.3.1] - 2026-06-03

- 修复内置工具未分组问题；修复 Toolkit 深拷贝后工具组激活失效。

## [3.2.0] - 2026-06-02

- 框架会话持久化、优雅关闭、统一 `HarnessAgent` 构建模式、Redis 会话后端与 `AgentCustomizer` SPI。

## [1.0.0] - 2026-05-09

- 初始版本：多 Agent 协作、MCP 协议、Web / 企业微信 / 钉钉 / 飞书接入。
