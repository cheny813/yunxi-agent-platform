# 更新日志

面向用户与贡献者，按 [Keep a Changelog](https://keepachangelog.com/) 记录用户可见的能力、破坏性变更与修复。当前 `2.x` 与 [AgentScope-Java](https://github.com/agentscope-ai/agentscope-java) 版本同步；`1.x` / `3.x` 为早期独立版本线。

---

## [Unreleased]

### 新增

- **管理员账号生命周期与授权（菜单权限 + 数据权限）**：新增账号停用/启用、删除与授权端点（`POST /v1/admin/users/{username}/status`、`DELETE /v1/admin/users/{username}`、`PUT /v1/admin/users/{username}/grant`、`GET /v1/admin/users/me`）；停用账号立即拒绝认证，最后一个 ACTIVE 全权限管理员不可停用/删除/回收全权限（防自锁）。授权模型为账号直绑菜单权限码（前端路由 path，`*` 表示全部）与租户数据域（`ALL` 或 `LIST` + `allowedTenantIds`）；所有账号（含新建）初始全权限、按需回收。管理控制台「用户管理」页支持停用/启用、删除与授权表单，菜单码目录由 `GET /v1/admin/users/menu-catalog` 下发；账号写操作仅限全权限管理员，防止受限账号自我扩权；登录后拉取 `/me` 按权限过滤菜单与路由。**数据权限由后端统一切面强制**：所有管理端点按当前账号租户白名单校验 `tenantId`，并按应用 / Agent ID 反查租户（含请求体 `appId` / `agentId`；多个来源任一越权即 403），全局列表结果按白名单收缩，前端隐藏仅为体验。所有写操作落 `user.*` 管理审计。
- **管理员账号管理与添加用户**：新增 `GET /v1/admin/users`（列表，不携带口令哈希）与 `POST /v1/admin/users`（创建新账号，用户名唯一原子判重、重名 409 不覆盖既有凭证；用户名 1–64 位限字母/数字/下划线/点/连字符，口令 ≥ 8 位）。账号真相源沿用配置中心 `admin_credential` kind（BCrypt 哈希），认证路径直读数据库，新账号创建后即时全局生效（多实例一致）；所有账号权限一致（同获平台管理角色），菜单与数据权限暂不区分。创建落 `user.create` 管理审计。管理控制台新增「用户管理」页（列表 + 添加用户对话框）。
- **子 Agent 引用关联（refAgentId）**：`subagents.subagents` 各行新增两种来源形态——内联声明（原有）与引用已有 Agent（`refAgentId` 指向同租户已 `PUBLISHED` 的自定义 Agent）。引用模式下能力（提示词 / 模型 / 工具 / 技能 / 步数）只有一份真相，全部来自被引用 Agent 自己的已发布定义，父定义不复制能力数据；被引用 Agent 更新重新发布后下一次委派即生效。护栏：`refAgentId` 与内联能力字段互斥（校验器拒绝混填）；发布门禁拒绝跨租户、未发布 / 不存在与自引用引用，并对已发布定义做循环引用环检测（保存 / 发布 / 回滚入口同批把关）；运行期经框架原生 `subagentFactory` 装配，子 Agent 权限为被引用 Agent 权限与父 Agent 有效拒绝集的交集（引用不绕过父级工具边界），每次委派按父会话派生子会话（多父复用不串状态），被引用 Agent 回滚 / 摘除后委派显式报错不静默降级。管理控制台「子 Agent 编排」表单新增「内联声明 / 引用已有 Agent」来源切换，引用模式只展示已发布自定义 Agent 下拉与可选覆盖描述。
- **HITL 裁决沉淀为长期权限规则（规则账本）**：管理端裁决请求支持可选 `saveRule=true`，把本次批准/拒绝沉淀为该 Agent 对该工具的长期 ALLOW/DENY 规则（批准→ALLOW、拒绝→DENY）。规则唯一真相源是配置中心（`permission_rule` kind，按 Agent 整体原子替换，多实例经既有失效广播最终一致），构建期经框架原生合并语义注入权限上下文并触发热重建：同类调用不再进入人工确认。合并语义安全边界：账本 ALLOW 只在有人值守（DEFAULT）模式生效，无人值守白名单/黑名单模式下忽略（失败封闭）；账本 DENY 全模式生效且优先级最高。工具名取自待裁决交互自身的工具调用证据，Agent 身份由框架 thread binding 解析，未知工具在裁决提交前拒绝写入。新增复核面 `GET/DELETE /v1/admin/agents/{agentId}/permission-rules`（tenantId 必填），查看与撤销已沉淀规则（撤销同样落 `permission.rule.change` 管理审计并热生效）。`yunxi.durable.enabled=false` 时沉淀与复核端点 404。
- **HITL 待审交互超时自动拒绝**：新增 `yunxi.durable.interaction.timeout-seconds`（默认 0 = 不启用），启用后平台扫描器周期检查 WAITING 轮次的 pending 人工交互，等待起点（框架事件日志最新 `turn.waiting` 事件的 occurredAt）超过 SLA 即经框架 RESPOND 自动拒绝并记 `durable.interaction.timeout` 管理审计；`GET /v1/admin/durable/pending-interactions` 每行新增 `waitingSince`（毫秒 epoch）供管理端展示已等待时长。待审状态唯一真相源仍是框架 SessionBackend，平台不新增任何状态存储。
- **HITL 待审查询与裁决回流（管理端）**：Durable 执行内核下工具触发 HITL 确认时，Turn 持久停等（服务重启不丢审批）；管理端新增 `GET /v1/admin/durable/pending-interactions`（按租户或会话列出 WAITING Turn 及其 pending 交互清单）与 `POST /v1/admin/durable/.../interactions/{interactionId}/respond`（提交批准/拒绝裁决，requestId 幂等，每次提交落管理审计）。裁决与待审状态的唯一真相源是 Durable SessionBackend，平台层零状态副本；`yunxi.durable.enabled=false` 时端点 404。

- **每日金额配额（强限额）**：配额体系新增金额维度（租户 / 机构 / 用户三级，与既有桶同构），金额以微元（1e-6 元）为单位、与价目（元/百万 token）纯整数换算对齐。金额闸门为强限额「预留-结算」两阶段：调用入口按单次调用预估金额（`dailyCostReserve`，未配置时内置默认 1 元）原子预留（Redis，24h 窗口），预留后累计超限即回退预留并返回 429；调用结束按实际用量（各 token 类别价目 × token 数，经价目内存镜像按用量时刻命中）一次性结算修正——预留 ≥ 实际即零超支，中途不截断调用。管理端「配额管理」页新增每日金额上限与单次调用预留金额输入（以元展示、微元提交）；价目读取新增短 TTL 内存镜像（写入整表失效，跨实例改价生效延迟上限 1 分钟）。
- **用户级配额端点行为变更（破坏性）**：`PUT /v1/admin/quota/tenants/{tenantId}/users/{userId}` 请求体由「`dailyTokenLimit` 必填」改为「`dailyTokenLimit` 与 `dailyCostLimit` 至少一项必填」，仅配金额限额不再需要同时填 token。
- **租户/用户两级 token 配额管理端化**：管理员可经 `/v1/admin/quota/tenants[/{tenantId}][.../users/{userId}]` 配置租户与用户两级的每日 token 限额（并发会话 / 每日请求数保持既有语义，新增每日 token 维度），变更即热生效并记 `quota.change` 管理审计；超限请求返回 429。未配置任何限额的租户/用户不限额。
- **租户级工作区规则管理**：管理员可经 `GET/POST /v1/admin/rules`、`PUT/DELETE /v1/admin/rules/{name}` 按租户维护规则（类型 `ALWAYS` / `ON_DEMAND` / `MANUAL`），真相源为配置中心 `agent_rule` kind；构建期只挂接中间件，请求期读取当前租户下启用且类型为 `ALWAYS` 的规则注入系统提示词，不缓存正文，禁用或删除后下一请求即生效。写操作落 `rule.create` / `rule.update` / `rule.delete` 管理审计。
- **租户技能管理端**：新增 `GET/POST /v1/admin/skills`、`PUT/DELETE /v1/admin/skills/{name}`，租户技能读写全部委托框架原生 `AgentSkillRepository` 的租户路由实现，内置技能以只读条目展示；仅在 `yunxi.skill.jdbc.enabled=true` 时装配，租户须已登记，写操作落 `skill.*` 管理审计。
- **自定义 Agent 管理端**：新增 `POST /v1/admin/custom-agents`、`POST /v1/admin/custom-agents/{agentId}/publish`、`POST /v1/admin/custom-agents/{agentId}/rollback/{version}`、`GET /v1/admin/custom-agents`、`GET /v1/admin/custom-agents/{agentId}/definition`、`GET /v1/admin/custom-agents/{agentId}/versions`、`DELETE /v1/admin/custom-agents/{agentId}`，支持完整 YAML 草稿、发布、回滚与摘除；agentId 固定 `custom.<tenantId>.<localName>`，与发布包定义物理隔离，只有 `PUBLISHED` 进入运行时装配，发布 / 回滚 / 摘除在本实例精确重建。
- **MCP 工具名命名空间前缀**：MCP 服务器注册项新增可选 `toolNamePrefix`，经框架原生 `mcpToolNamePrefix` 应用到该服务器装载的工具，空值沿用远端工具名；同名远端工具与内置工具或其他 MCP 工具共存时不再互相覆盖。
- **工具目录端点**：新增 `GET /v1/admin/tool-catalog`，聚合运行中 Agent live Toolkit 的真实工具目录（工具名 + 展示名 title；MCP 工具的 title 由框架透传服务器侧声明，服务器更新展示名后前端无需改动），作为管理端工具多选控件候选；不维护静态清单副本，候选不完整时表单仍可手输。
- **自定义 Agent 表单控件与内置模板**：新建/编辑对话框提供模板选择（通用只读 / 文档处理 / 代码执行 Docker 沙箱 / MCP 集成）与 MCP 订阅、允许工具、摘除工具多选控件；表单修改自动写回 YAML（保留其余注释节点），编辑时从 YAML 回填，YAML 仍是唯一提交形态与门禁校验对象。
- **管理控制台配置面补齐**：新增工作区配置、部署配置、数据库连接池、韧性阈值、模型路由默认值与 JEV 内容安全策略页面；部署配置页只读展示引导期连接参数与身份模式，敏感值掩码，不支持管理端热改。

### 变更

- **管理控制台登录态跨刷新保留**：登录凭据从页面内存改为 sessionStorage 保存——同一标签页内刷新不再退出登录，关闭标签页或退出登录立即失效；凭据不进 localStorage、不跨浏览器会话落盘，服务端认证语义不变（仍为每请求 Basic 头）。
- **凭证轮换宽限期带过期时间**：双密钥轮换时旧密钥转 GRACE 并按 `yunxi.security.credential-grace-minutes`（默认 1440 即 24 小时，`<=0` 表示宽限期无界、仅可显式撤销）携带过期时间，到期由凭证过期扫描（每 5 分钟）自动转 REVOKED 并落 `credential.lifecycle` / `credential.lifecycle.summary` 管理审计（system 租户），验签随之拒绝；此前 GRACE 旧密钥永不过期，只能手工撤销。系统状态页「凭证生命周期事件」随之可见真实吊销事件。
- **401 不再触发浏览器原生登录框**：认证失败的 401 响应不再携带 `WWW-Authenticate: Basic` 质询头，避免与管理控制台自带登录框形成双重登录；Basic 凭证仍照常经 `Authorization` 头使用，登录界面收敛为控制台登录框一个。
- **管理员口令库化与在线改密（破坏性）**：管理员口令真相源改为配置中心 `admin_credential` kind 行（BCrypt 哈希，明文不落库），认证路径直读数据库，多实例部署下改密即时全局生效；`yunxi.security.user-password` 降级为首启播种种子（库中已有凭证后不再参与认证），库中无凭证且配置口令缺失时拒绝启动。新增 `POST /v1/admin/account/password` 修改口令（须验证当前口令，新口令 ≥ 8 位且不得与当前相同），管理控制台新增「账号安全」页调用同一端点。新增 `yunxi.security.reset-admin-credential`（默认 false，env `YUNXI_SECURITY_RESET_ADMIN_CREDENTIAL`）：true 且配置口令齐备时启动期覆盖库中凭证，作为口令找回通道。
- **开发身份模式的生产约束**：`yunxi.identity.mode=dev` 允许裸头身份，现仅在本地开发形态可用；当 `yunxi.cluster.mode=cluster` 或激活 profile 含 `prod` / `production`（大小写不敏感、支持逗号分隔）时启动期直接拒绝并提示改用 `YUNXI_IDENTITY_MODE=jwt`，避免生产 / SaaS 误用可伪造身份。

- **轨迹落库异步化与列表瘦身（破坏性）**：`JdbcTraceStore` 写入改为有界异步队列（容量 1024，`record` 序列化后入队即返回，单条守护线程逐条落库；队列满或落库失败 WARN 丢弃），`GET /v1/admin/traces` 列表改返回概要投影 `TraceSummary`（不含 `spans` 正文，携带 `spanCount` 计数），spans 正文经单条详情按 traceId 获取；`yunxi_trace` 表新增 `span_count` 列（部署 SQL 已同步，既有部署需 `ALTER TABLE yunxi_trace ADD COLUMN IF NOT EXISTS span_count INT NOT NULL DEFAULT 0`）；保留期清理改主键子查询分批删除（每批 500 行）。升级注意：轨迹读取为最终一致，写线程排干前查询可能暂时看不到刚完成的轮次。

- **轨迹存储改为数据库唯一真相源（破坏性）**：`TraceStore` 生产唯一实现改为 `JdbcTraceStore`（平台共享数据库的 `yunxi_trace` 表，部署 SQL `deploy/infra/init/trace-schema.sql` 初始化），standalone 与 cluster 同一实现、不按模式切换；删除内存与 Redis 生产轨迹实现（内存版仅作测试替身）。新增轨迹保留期清理（`yunxi.trace.retention-days` 默认 30，`<=0` 禁用）与表名配置（`yunxi.trace.table`，白名单校验）。升级需用部署 SQL 建 `yunxi_trace` 表，升级前的轨迹不迁移。

- **租户配额配置改由数据库承载（破坏性）**：删除 `yunxi.tenant.quota.*` 配置键与 `tenant.yml` 配额段，配额唯一来源改为配置中心（Web 管理端 `/v1/admin/quota`），配置文件不再参与配额；升级后原配置文件中的配额设置不生效，须改在管理端重新配置。

- **流式静默期心跳**：web 入口（`/api/conversations/stream`）与 OpenAI 兼容入口（`/v1/chat/completions` 流式）在长静默期（推理 / 工具执行无事件）按固定间隔（默认 15 秒）下发 SSE 注释帧保活，防止中间层或客户端把无字节的连接当成死连接掐断；标准 SSE 解析器忽略注释帧，业务事件流不受影响。
- **坏包请求观测**：请求体反序列化失败（含非 UTF-8 编码等）在默认 400 语义之外补记方法 / 路径 / 来源地址 / Content-Type / 失败原因诊断日志，便于定位发来坏包的客户端。
- **管理控制台前后端分离**：`yunxi-admin-web` 独立静态部署（不随后端 jar 分发），后端移除 `/admin/**` 静态放行（匿名访问回落统一认证 401）；构建脚本产物只落 `yunxi-admin-web/dist/`。
- **参考前端第三方应用接入**：`yunxi-nutritionist-web` 是纯 Vite 前端，`yunxi-nutritionist-web/java-bff` 是独立 Spring Boot 示例；凭证只由 BFF 进程环境变量 `YUNXI_BFF_APP_ID` / `YUNXI_BFF_KEY_ID` / `YUNXI_BFF_SECRET` 注入，缺一启动失败，不再读前端 `.env`、不再回退 Basic；删除历史 Node BFF 与前端凭证文件，作为标准第三方应用接入参考。
- **技能配置片段**：新增 `config/skills.yml` 集中登记 `yunxi.skill.dynamic.enabled`（默认 true；false 时技能仓库构建期冻结），并入配置加载清单。
- **轨迹采集桥**：构建应用自有 OpenTelemetry SDK，把框架 `OtelTracingMiddleware` 产生的 span 经 SpanProcessor 按轮次聚合落入轨迹存储（数据库 `yunxi_trace` 表，`yunxi.trace.ingest.enabled` 默认 true，关闭时中间件回退 no-op 零采集），管理端 `/v1/admin/traces` 查询从此有真实数据。
- **调度执行记录保留清理**：每日按 `finished_at` 删除超过保留期的调度执行记录（`yunxi.scheduler.run-retention-days`，默认 30，<=0 禁用），防止 append-only 记录表随触发次数无界增长；清理按主键子查询分批删除（每批 500 行），避免大表单条 DELETE 的长事务与长锁。
- **调度结果闭环**：定时任务每次触发的终态（状态、错误码、Agent 回复全文）落库为调度执行记录，管理端可按租户查询（`GET /v1/admin/scheduled-runs`）；调度段新增可选 `webhookUrl`，非空时终态以 JSON POST 到该地址（群机器人 webhook 直接可用），发送失败仅告警不影响执行。
- **身份绑定批量导入**：管理员可经 `POST /v1/admin/identity-links/import` 从已装配的身份来源（`IdentitySource` SPI）批量导入渠道身份绑定，返回新建/换绑/不变分类计数；内建零依赖 CSV 静态来源，未配置 `yunxi.identity.import.csv-path` 时默认关。导入与单条绑定共用同一换绑告警与审计语义。
- **技能动态加载开关**：新增 `yunxi.skill.dynamic.enabled`（默认 true 保持现行为）；设为 false 时技能仓库在构建期冻结为静态快照，不再逐调用重载，适用于技能集稳定的部署形态。
- ~~**在线创建 Agent**：管理员可从发布包模板派生在线 Agent，经发布门禁校验后热装配、版本回滚；派生过程结构上不可扩权，能力段原样继承模板。~~（此项已移除，见下方「移除」；当前在线定义统一走 `/v1/admin/custom-agents`。）
- **管理控制台**：Vue 3 单页提供应用注册、凭证创建/轮换/撤销、系统状态；前后端分离，独立静态部署（不随后端 jar 分发），数据接口仍受角色校验。
- **第三方应用直连（M2M）**：应用凭证三头认证接入安全链，验签通过即绑定归属租户，失败一律 401。
- **意图驱动路由**：未指定 Agent 的请求走归一化 → 候选收窄 → 闭集分类 → 决策融合管线，支持配置回退纯关键词路由。
- **调用者策略**：运行期按调用者身份做工具参数级 allow/deny/ask 授权，与构建期权限门形成两道防线。
- **多渠道身份归一**：IM 渠道原始用户经绑定归一到平台统一身份，跨渠道共享会话与权限视图。
- **统一执行内核**：四协议经同一执行契约驱动 Agent，A2A 由薄适配器委托内核；会话闸门、身份与错误语义统一。
- **应用级共享 A2A 执行池**：消除 agent 热装配/下线时的线程池泄漏，受 Spring 生命周期统一关闭。
- **推理轨迹数据模型**：`TraceRecord` / `TraceStore` 统一结构化轨迹，SSE 与 AG-UI 由框架原生事件流产生；轨迹查询端点可用，回放端点提供已落库 span 的只读 SSE 投影（不续跑、不重新执行）。
- **LLM 可观测性**：逐次调用日志与 OpenTelemetry token / 耗时指标。

### 移除

- **在线创建 Agent（模板派生管线）与能力片段整链（裁决变更）**：移除 `/v1/admin/runtime-agents` 端点族、`/v1/admin/capability-fragments` 端点族与对应管理控制台页面；`RuntimeAgentCatalog`、`CapabilityFragmentCompiler`、能力片段存储类别（`capability_fragment` kind）与在线定义存储类别（`runtime_agent` / `runtime_agent_version` kind）一并删除。保留动因：Agent 创建已由「自定义 Agent」（`/v1/admin/custom-agents`，完整 YAML IDE）一条路径覆盖，模板派生的「结构上不可扩权」保证在只有可信管理员操作管理台的部署形态下没有额外收益；能力片段的唯一消费者是派生管线，随管线同批移除。发布安全门禁抽出为独立 `AgentSpecPublishGate`（yunxi-runtime），自定义 Agent 的保存 / 发布 / 回滚继续经同一套安全不变量校验。此前经该管线创建的在线定义不再被识别（当前无存量数据）。

### 变更

- **模板派生在线 Agent 命名空间改点分格式（历史变更；该管线已移除）**：模板派生在线 Agent 曾把 agentId 从 `runtime:<tenantId>:<localName>` 改为 `runtime.<tenantId>.<localName>`，以满足框架 agentId 字符集要求；当前在线定义统一使用 `custom.<tenantId>.<localName>`，旧 `runtime:*` / `runtime.*` 格式不再被识别（无存量数据）。
- **框架 agentId 统一为平台身份**：Agent 装配时显式设置框架 agentId 为平台 canonical agentId；管理盘点面（`/actuator/agentscope-agents`）、AG-UI / Durable 载荷、租户访问判定与实例注册表均以 canonical agentId 呈现，不再出现框架随机 UUID。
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
- **营养师 MCP 未启动时无最终食谱与流式重复**：`resident-nutrition-assistant` 构建期一并摘除未放行的 `rag_retrieve` / `web_search` / `web_fetch`（避免模型误当评分或菜品检索工具连续调用被拒耗尽迭代轮次），并补充评分服务降级分支——MCP 未启动时仍输出完整食谱正文、JSON 摘要（省略评分字段）与 `<a2ui-json>` 载荷，明确告知不提供营养评分，不编造分数。营养师前端折叠被拒重试导致的连续重复句，智能界面载荷改为生成结束后再挂载，不再在流式中途提前高亮。
- **营养师 MCP 开启后评分工具仍被判定不可用、流式连接悬挂**：平台侧 `nutrition-mcp` 注册启用后，历史长期记忆中的「工具被拒 / 不可用」结论仍压制当前工具列表，导致模型反复检索记忆或走降级；提示词明确「工具可用性只以本次请求实际可见的工具列表为准」，并清理过时记忆记录；声明调整宏量营养素后须用调整后参数重新调用 `evaluate_recipe`，不得沿用调整前评分。Java BFF 上游 SSE 流结束补调 `SseEmitter.complete()`，连接在 `[DONE]` 后立即关闭，不再悬挂至 10 分钟超时。
- **MCP 目录变更自动刷新能力真值与失效过期记忆**：Agent 构建期把终态工具清单注入框架原生 flush / consolidation 提示词，禁止「工具不可用 / 被拒」等瞬时状态写成长期事实；MCP 服务器注册 / 启停 / 刷新 / 注销后自动找出订阅该服务器的 Agent 并跨实例广播精确重建，重建时刷新能力真值，并把既有长期记忆中与当前终态工具清单冲突的旧结论确定性地标记 `[superseded]`、移出活跃正文，同时向当日流水追加能力真值观察以触发框架后续合并（不删除、不清空 `MEMORY.md` 或每日流水）。瞬时能力状态禁令同步覆盖调用者策略拒绝（`Blocked by caller policy`）、用户拒绝（`Permission denied by user`）、技能加载/资源缺失（`Skill not found` / `Resource not found`）与模型配额耗尽、HTTP 403 / 429 等状态；技能可用性以本次请求 `<available_skills>` 为准。统一事件 `AGENT_CAPABILITY_CHANGED` 把所有改变 Agent 终态能力或权限的管理入口（MCP 目录变更、权限规则撤销与 HITL 规则沉淀、自定义 Agent 发布/回滚/摘除）收敛到同一跨实例广播重建通道，总线不可用时降级本地重建。
- **身份与关系事实长期记忆治理**：flush / consolidation 提示词要求自述身份带「主体、关系、对象、语境」与来源日期；父亲、丈夫、儿子等分属不同关系对象的角色并存不互相覆盖，同一复合键出现不同值时由新事实覆盖旧结论并标 `[superseded]`；用户明确纠错写 `[correction]` 优先于原结论；转述、假设、玩笑、角色扮演不写为长期身份事实，同键异值无法裁决时标待澄清；记忆中的自称不构成认证身份或权限依据。
- **通用事实冲突状态机**：新增 `FactStatusResolver`，对结构化 `[claim]` 声明按「主体｜关系或属性｜对象｜语境」复合键裁决 current / contested / superseded 三态，采用双时间轴（事实有效时间与系统作废时间）、来源优先级（用户直述 > 系统推断 > 外部导入）与显式纠错优先；不同键的事实天然并存，同键异值且无明确新旧时标待澄清、不自动选边。裁决结果写回 `MEMORY.md` 的活跃正文与「已失效」区，不删除原始流水；`MEMORY.md` 保持唯一真相源，外部向量/图索引仅可作为派生视图。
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
