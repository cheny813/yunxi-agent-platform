# 配置指南（快速摘要）

本文件是配置快速摘要。完整的配置项说明、权限模式、模型路由、工具箱裁剪等详见 [docs/guide/06-configuration.md](docs/guide/06-configuration.md)。所有敏感信息（API 密钥、密码等）均通过环境变量或外部配置注入，不硬编码。

## 配置体系

平台采用「统一配置中心」：`yunxi-config` 模块持有全部运行时参数，应用通过 `yunxi-app/src/main/resources/application.yml` 中的 `spring.config.import` 拉入。

配置片段位于 `yunxi-config/src/main/resources/config/`，由 `imports.yml` 聚合：

| 片段 | 作用 |
|------|------|
| `server.yml` | 端口与基础 Web 服务 |
| `redis.yml` | Redis 连接（`spring.data.redis.*`） |
| `models.yml` | 模型目录与路由（`yunxi.models`） |
| `mcp.yml` | MCP 首次引导种子（Nacos 全量快照为唯一真相源） |
| `security.yml` | 访问认证 |
| `a2a.yml` | A2A 协议暴露 |
| `agentscope.yml` | 框架参数 |
| `observability.yml` | 追踪 / 指标 |

配置优先级：**环境变量 > 配置片段 > 片段内默认值**。

## 本地开发快速配置

启动脚本 `start-yunxi.ps1` 已内置本地开发默认值，绝大多数场景直接运行即可：

```powershell
.\start-yunxi.ps1          # 自动打包并启动（端口 40001）
.\start-yunxi.ps1 -Web     # 同时拉起前端（http://localhost:5173）
```

仅需按需覆盖以下环境变量（PowerShell 语法）：

### 大模型密钥（对话必需）

```powershell
$env:DASHSCOPE_API_KEY = "sk-你的真实Key"
```

缺失时应用仍可启动，仅对话失败。切换其它厂商在 `config/models.yml` 的 `yunxi.models.catalog` 新增 provider 条目，并把 `defaults.llm` 指向它。

### OpenAI 兼容端点（新版 DashScope 模型，如 qwen4-max）

部分新版模型（如 `qwen4-max`、`qwen3.8-27b`）只提供 OpenAI 兼容端点
（`/compatible-mode/v1/chat/completions`），框架原生 DashScope 端点不支持。
这类模型在 `models.yml` 中声明为 `provider: openai`，由框架原生 `OpenAIModelProvider`
承载，端点与密钥经环境变量注入。`start-yunxi.ps1` 已自动从 `DASHSCOPE_API_KEY` 派生注入；
**直接以 Maven / IDE 启动应用或跑测试时须自行注入**，否则对应 Agent 布建失败：

```powershell
$env:OPENAI_BASE_URL = "https://dashscope.aliyuncs.com/compatible-mode/v1"
$env:OPENAI_API_KEY = $env:DASHSCOPE_API_KEY
```

原生 DashScope 端点的模型（如 `qwen-max`、`qwen-plus`）无需此变量，继续走
`DASHSCOPE_API_KEY`。两种 provider 按模型条目各自声明，互不影响。

### Redis（会话状态 / 轨迹 / 跨实例锁 / 凭证版本栅栏，必需）

Redis 是**所有部署形态的必备快路径**：配置版本栅栏（`ConfigRevisionGate`）注入 `StringRedisTemplate` 作为读新鲜度的快路径，不可达时配置读取降级到 DB 变更日志追平（不阻断启动、不阻断读），standalone 与 cluster 同一条路径。Docker 部署默认密码 `redispass`；非 Docker 用环境变量覆盖：

```powershell
$env:REDIS_HOST = "127.0.0.1"
$env:REDIS_PORT = "6379"
$env:REDIS_PASSWORD = "redispass"
$env:REDIS_DATABASE = "0"
```

### Nacos（MCP 目录 + 服务发现，必需）

Nacos 是**所有部署形态的硬依赖**：MCP 目录以 Nacos 全量快照为唯一真相源（`NacosMcpRegistrationSource`），不可达 / 读写失败即启动失败；cluster 形态另由 Nacos 承载服务发现（分片环与健康 / 权重过滤）。`static-servers` 仅在快照为空时作首次引导种子，之后再改它不生效。

```powershell
$env:YUNXI_NACOS_SERVER_ADDR = "127.0.0.1:8848"        # 分片服务发现
$env:YUNXI_MCP_NACOS_SERVER_ADDR = "127.0.0.1:8848"    # MCP 目录快照
```

### Milvus（可选，仅 mcp-milvus 向量检索类工具需要）

```powershell
$env:MILVUS_HOST = "127.0.0.1"
$env:MILVUS_PORT = "19530"
$env:MILVUS_USERNAME = "root"
$env:MILVUS_PASSWORD = "Milvus"
```

### 分片实例基址（可选）

框架基线已升级至 2.1.0-beta2，旧 AgentScope Service 控制面模块已移除，平台不再提供 aistio 集成与相关环境变量。集群模式下分片实例对外基址改用：

```powershell
$env:YUNXI_SHARD_BASEURL = "http://localhost:40001"
```

## 关于 PostgreSQL

**平台应用以 PostgreSQL 为唯一配置真相源**：ConfigCenter 的生产装配只接受 `yunxi.config.backend=postgres`（连接参数来自 `POSTGRES_JDBC_URL` / `POSTGRES_USER` / `POSTGRES_PASSWORD`），`yunxi_config` 单表承载 AgentSpec、租户、租户 → Agent 分配、应用凭证、身份绑定、调用者策略等全部运行期状态；数据库不可达或表缺失即 fail-fast，不存在 Nacos 后端或内存降级路径。`mysql` / `nacos` / `memory` 均被显式拒绝。

`deploy/infra` 中另有 MySQL 容器（`mysql-nutrition`），仅服务 `mcp-nutrition` MCP 服务（库 `yunxi_nutrition`，由 `deploy/infra/init/nutrition-schema.sql` 初始化表结构）——那是 MCP 服务自己的业务库，不属于平台自有持久化，与平台配置库分属不同实例，互不混淆。建表统一由 `deploy/infra/init/*.sql` 管理，平台代码不在启动时自动建表。平台主库使用 `postgres:19-alpine`，数据卷挂载 `/var/lib/postgresql`（官方镜像 18+ 的 PGDATA 为 `/var/lib/postgresql/19/docker`）。

## 租户级 Agent 分配（Per-Tenant Allocation）

yunxi 提供「租户 → Agent」分配能力，用于多租户场景下按租户隔离可被调用的 Agent。分配关系存配置中心（`yunxi_config` 表的 `tenant_allocation` 类别），与 Agent 定义（`agent_spec`）物理隔离但共享同一 PostgreSQL 真相源与变更广播失效路径。

### 存储与写入

- **唯一真相源**：PostgreSQL `yunxi_config` 表，`kind=tenant_allocation`，一条记录一个租户的允许名单；
- **写入方式**：管理端接口或启动期种子导入，经 ConfigCenter 原子 upsert；跨实例通过 `CrossInstanceEventBus` 广播失效，各实例内存镜像按需重载，无需重启；
- **无 Nacos 控制台这一层**：Nacos 只做服务发现与 MCP 目录快照，不承载租户分配数据。

允许名单内容为 JSON 数组：`["<agentId>", ...]`。示例：

```json
["nutritionist", "weather-assistant"]
```

**"有记录 / 无记录"如何判断（即拒绝边界）**——以该租户是否有一条分配记录为准，而非任何开关：

- 租户**有记录**（值即使是 `["nutritionist"]`）→ 仅放行数组内的 Agent；
- 租户**无记录** → 走 fail-open（放行全量目录，向后兼容）；
- 租户记录为 **`[]`（显式空数组）** → 仍算"有记录"，表示 allow-none（拒绝该租户取用任何 Agent）。

### 运行时语义

- **四协议入口强制校验**：web / Chat Completions / A2A / AG-UI 任一协议在解析目标 Agent 前，均调用 `TenantAgentAllocationService.assertAllowed(tenantId, agentId)`；越权请求以 `404 NO_AGENT` 拒绝。
- **租户解析**：经请求头（如 `X-Tenant-Id`）解析租户，未携带时回落到默认租户配置。
- **fail-open**：某租户在分配表中无记录时按「全量目录」放行（不拒绝任何既有全局 Agent）；仅当租户有记录但其目标 Agent 不在集合内才拒绝。

### 运维端点

- `GET /v1/admin/tenants/{tenantId}/agents`：返回指定租户被授权 Agent 的简要身份（`agentId` / `name` / `description`）。该端点受全局认证保护（未认证返回 `401`），`{tenantId}` 由路径显式传入、不依赖请求上下文租户。
- 返回内容由「分配集合 ∩ 当前 Agent 定义目录」组装；无分配时返回全量目录（fail-open）。

## 技能可写后端与 MUSE 使用遥测

用户/MUSE 技能默认写入框架原生 JDBC 技能仓，连接参数复用平台 PostgreSQL；使用遥测随该后端默认启用。剪枝时以服务端事件聚合覆盖模型自报的使用次数，并激活「使用者广度」画像判据。

| 配置项 | 默认值 | 说明 |
|---|---|---|
| `yunxi.skill.jdbc.enabled` | `true` | 可写技能后端开关。设 `YUNXI_SKILL_JDBC_ENABLED=false` 可关闭，关闭后技能仅存本地文件系统 |
| `yunxi.muse.usage.enabled` | 跟随 `yunxi.skill.jdbc.enabled` | 技能使用事件遥测开关。技能仓库启用则自动启用（同一数据源同一生命周期）；显式设置可否决——`false` 单独关闭，`true` 在数据面缺失时启动报错 |

事件表 `skill_usage_event` 由 `deploy/infra/init/skill-store.sql` 统一创建（建表单一真相源），应用代码不在启动时自动建表。

## 生产部署

- 密钥一律走环境变量 / Secrets，切勿提交明文。
- Docker / Kubernetes 编排见 `deploy/` 目录（含 `infra` 与 `aistio`）。
- 通过网关或环境变量注入真实大模型密钥与管理员口令，不使用脚本内置的 dev 默认值。

## 故障排除

- **配置不生效**：确认环境变量已设置、配置片段已加入 `imports.yml`、文件编码为 UTF-8。
- **Redis 连接失败（`NOAUTH`）**：密码与 `deploy/infra/docker-compose.yml` 的 `--requirepass` 不一致，用 `REDIS_PASSWORD` 覆盖。
- **密钥错误**：确认 `DASHSCOPE_API_KEY` 正确且网络可达。
