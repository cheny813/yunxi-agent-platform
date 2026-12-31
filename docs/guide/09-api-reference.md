# 09. API 参考

完整的 API 文档。

> **第三方应用接口以自动生成文档为准**：第三方可调用端点（自助接入申请/领证、会话消息、OpenAI 兼容对话、A2A、AG-UI、MCP 只读列表）由 Controller 源码经 springdoc 自动生成 OpenAPI 规范，不含管理面端点。
>
> - 在线 Swagger UI：`http://localhost:40001/swagger-ui/index.html`（选择「第三方应用接口」分组）
> - 实时规范：`GET http://localhost:40001/v3/api-docs/third-party`
> - 导出 Markdown 与 JSON：`scripts/generate-third-party-api-docs.ps1`（或 `.sh`），产物写入 `docs/guide/third-party-api.md` 与 `docs/guide/openapi/third-party.json`，禁止手工编辑
> - 开关：`API_DOCS_ENABLED=false` 关闭规范端点，`SWAGGER_UI_ENABLED=false` 关闭 Swagger UI
>
> 下文为协议概念与背景说明；具体第三方路径、字段与状态码以上述自动生成文档为准。

## API 设计原则

平台对外暴露 REST 风格的 HTTP 端点：数据面以 `/api`、`/v1` 为前缀，管理面以 `/v1/admin` 为前缀，使用标准 HTTP 方法（GET/POST/PUT/DELETE）与状态码，接口按资源语义组织（会话、轨迹、MCP 服务器等）。下文按功能分组列出端点；完整契约以各模块实际 Controller 为准。

---

## 认证方式

平台身份由 `yunxi.identity.mode` 决定：`dev` 模式以请求头传递（`X-Yunxi-User` / `X-Tenant-Id` / `X-Yunxi-App-Id`）；`jwt` 模式下 `Authorization: Bearer <jwt>` 经 JWKS 验签后，**验签结果覆写入站裸头**（tenant / user / app 三头统一遮蔽伪造值）——攻击者持合法 JWT 伪造 `X-Tenant-Id` 越权切换租户或冒用他人身份的路径被堵死。已通过平台认证的请求若验签失败直接 401，不回退裸头（IM 渠道回调端点无认证上下文，真实性由框架回调验签保证，不受此闸门影响）。入口 `UserIdCaptureFilter` 验签成功后绑定完整 `InvocationContext`（tenant/user/app/trace）到 Reactor 上下文，全链路（含内容安全判定与审计）读到同一份身份事实。IM 渠道的身份由框架 Channel 验签后在 `RuntimeContext` 注入（见 [16.8 IM 渠道网关](./16-ingress-gateway.md)）。应用层安全模型（端点放行、角色约束）见 [06. 配置指南 · 安全配置](./06-configuration.md#安全配置)。

```http
X-Yunxi-User: your-user-id
```

```http
Authorization: Bearer your-jwt-token
```

> 说明：平台不提供独立的 MCP Token。外部 MCP 服务器（如 yunxi-mcp-servers 各服务）如需鉴权，在其自身配置中设置，与平台 API 调用无关。

---

## Chat API

统一入口：`POST /api/conversations`（非流式，一次性返回 `ConversationResponse`）；流式专用入口：`POST /api/conversations/stream`（SSE，事件以 `event: agent-event` 命名事件下发）。

> **端点范围说明**：`yunxi-ingress` 当前仅由 `ConversationController` 暴露这两个端点。下方「会话管理」「Agent 中断控制」「MCP 动态注册」等端点表描述的是其他模块 Controller 提供的附加能力（分属 capability / yunxi-app 等），**不**在 `ConversationController` 内，使用前请对照实际 Controller 校验路径与字段；「推理轨迹」由管理端 `/v1/admin/traces` 提供查询端点，不属于 `ConversationController`。

### 发送消息（同步）

**请求**

```http
POST /api/conversations
Content-Type: application/json
X-Yunxi-User: user001

{
  "agentId": "example-assistant",
  "userId": "user001",
  "sessionId": "s-001",
  "text": "你好"
}
```

**请求字段**

| 字段 | 类型 | 必填 | 说明 |
|------|------|------|------|
| `agentId` | string | 是 | Agent 唯一标识（对应 AgentSpec 的 `identity.agentId`，如 `example-assistant`） |
| `text` | string | 是 | 用户消息文本 |
| `userId` | string | 否 | 用户标识（建议填写，用于身份与多轮隔离；经 `X-Yunxi-User` 头或字段传入均可） |
| `sessionId` | string | 否 | 会话 ID。同一会话多轮请自行生成并复用（响应会原样回显传入值）；不传则服务端不生成随机会话 id，每轮都是全新会话、无历史上下文 |
| `protocol` | string | 否 | 协议类型，默认 `web`（web / a2a / agui / chat-completions 共用同一请求类型） |
| `context` | object | 否 | 附加上下文（Map，透传给运行时） |

**响应（sync）**

`POST /api/conversations` 返回 `ConversationResponse`（HTTP 状态码由 `Settle.Status` 映射：`OK`→200、`NO_AGENT`→404、`BUSY`/`STATE_CONFLICT`→409、`REJECTED`/`OVERLOAD`→429、`EXECUTION_ERROR`→500）：

```json
{
  "agentId": "example-assistant",
  "sessionId": "s-001",
  "text": "你好！有什么可以帮助你的？",
  "status": "OK",
  "errorCode": null,
  "description": null
}
```

### 发送消息（流式 SSE）

```http
POST /api/conversations/stream
Content-Type: application/json
X-Yunxi-User: user001

{
  "agentId": "example-assistant",
  "userId": "user001",
  "sessionId": "s-001",
  "text": "你好"
}
```

流式响应为 `text/event-stream`，每条事件以 **`event: agent-event`** 命名事件下发，其 `data:` 为一条 AgentScope-Java `AgentEvent` JSON（含 `type` / `timestamp` / `content` 等字段），`type` 取值包括 `content`（回复增量）、`thinking`（思考过程）、`tool_call`、`tool_result`、`agent_status`、`error` 等。框架 `AgentEventType` **无 `todo_update` 类型**——任务清单不经由独立事件下发（详见 [任务清单透出机制](#任务清单透出机制)）。

#### 任务清单透出机制

任务清单（`todo_write`）是 AgentScope-Java 框架原生能力，由 `HarnessAgent.Builder.enableTaskList()` 构建期开关控制。yunxi 已在 `AgentConfigurer.configure()` 唯一装配点接线该开关，采用双通道、默认关闭：**全局开关 `yunxi.agent.taskList.enabled`**（Spring 环境属性，默认 false）与 **per-Agent `agent.plan.taskList`**（经 `AgentSpec.PlanConfig`，旧定义不含该段时解析为 null 即默认 false）二者 OR 生效。即 `agent.plan.taskList: true` 已正式生效，无需额外配置即可按 Agent 开启任务清单。

**透出链路（与代码/前端实现一致）**：后端 `ConversationController.stream` 以 `event: agent-event` **纯透传**框架 `AgentEvent`，**不合成** `todo_update` 事件；任务清单随 `todo_write` 工具执行，以 `TOOL_RESULT_TEXT_DELTA`（`toolCallName=todo_write`，即 `TodoTools.render()` 的 markdown）流式下发，`TOOL_RESULT_END` 收尾。前端 SDK `yunxi-chat.js` 按 `toolCallId` 累积这些增量、在 `TOOL_RESULT_END` 还原为结构化列表并经 `onTodo` 回调透出（full-list-replace 语义）。

**前端取数**：

```javascript
yunxiChat({
  mode: 'stream',
  onTodo: (todos, meta) => {
    // todos: [{ content, status, priority }] 全量列表；meta: { toolCallId, revision }
    renderTodoPanel(todos);
  }
});
```

> 框架原生另提供 `CUSTOM`（`name=state_updated`）结构化信号表达任务/权限状态变更，可作为未来更健壮的取数来源；本次透出机制以已实现的 `TOOL_RESULT_TEXT_DELTA` 解析为准。

**说明**：

- `status` 取值：`pending`（待执行）/ `in_progress`（执行中）/ `completed`（已完成）；同一时刻至多一个 `in_progress`（模型违反约束时工具返回错误，清单不被破坏）
- **全量透出**：AgentScope 采用 full-list-replace 语义，前端应**整体替换**任务列表渲染，不做增量合并
- 任务状态持久化于 `AgentState.tasksContext`，默认即有文件存储（`~/.agentscope/state/<agentId>/`），跨会话续传开箱可用；仅多副本部署时需配置 Redis 会话存储

#### REQUIRE_USER_CONFIRM 事件（人机确认）

Agent 调用需人工确认的工具时（由 Agent 配置的 `extensions.hitl.toolGate` 指定），
服务端推送该事件并**挂起 Agent**，需由调用方携带确认结果重新发起请求才会继续执行。

**事件负载**（与 `tool_result` 等结构化事件同一编码惯例：**`content` 为 JSON 字符串**，
需二次解析；解析后即事件对象本身）：

```json
{
  "type": "REQUIRE_USER_CONFIRM",
  "timestamp": "2026-08-29T10:00:00Z",
  "conversationId": "conv-123",
  "content": "{\"type\":\"REQUIRE_USER_CONFIRM\",\"id\":\"evt-001\",\"createdAt\":\"2026-08-29T10:00:00+08:00\",\"replyId\":\"reply-1\",\"toolCalls\":[{\"type\":\"tool_use\",\"id\":\"call_b96c5668e76847468992f1\",\"name\":\"write_file\",\"input\":{\"path\":\"notes.txt\",\"content\":\"hello\"}}]}"
}
```

`content` 解析后的结构：

```json
{
  "type": "REQUIRE_USER_CONFIRM",
  "id": "evt-001",
  "createdAt": "2026-08-29T10:00:00+08:00",
  "replyId": "reply-1",
  "toolCalls": [
    { "type": "tool_use",
      "id": "call_b96c5668e76847468992f1",
      "name": "write_file",
      "input": { "path": "notes.txt", "content": "hello" } }
  ]
}
```

> 回传确认结果时需要的 `toolCallId` / `toolName` / `input`，即取自 `toolCalls[]` 中的
> `id` / `name` / `input`。

**恢复方式（入口层尚未接通，见下方边界）**：AgentScope-Java 框架层的恢复契约是——使用**相同的会话**重新调用流式接口，并在请求体中携带
`confirmResults`（每项对应一个待确认工具调用，字段取自事件中的 `toolCalls[]`）：

> **边界（如实告知）**：平台入口层尚未接通这条回传路径——`ConversationRequest` 没有 `conversationId` / `confirmResults` 字段，协议适配器组装命令时确认结果固定为空、执行门面不消费。当前按本节示例回传 `confirmResults` **不会生效**（请求只会被当作普通文本消息）。若前端始终不回传，会话会停在挂起点——生产环境应确保前端实现确认交互，或将相关工具从确认清单中移除。本节其余内容保留为框架层契约，供入口接线落地后直接使用。

```http
POST /api/conversations/stream
Content-Type: application/json
X-Yunxi-User: user001

{
  "agentId": "example-assistant",
  "conversationId": "conv-123",
  "sessionId": "s-001",
  "text": "确认执行",
  "confirmResults": [
    { "toolCallId": "call_b96c5668e76847468992f1",
      "approved": true,
      "toolName": "write_file",
      "input": { "path": "notes.txt", "content": "hello" } }
  ]
}
```

**请求字段（`confirmResults[]`）**：

| 字段 | 类型 | 必填 | 说明 |
|------|------|------|------|
| `toolCallId` | string | 是 | 待确认的工具调用 ID，取自事件 `toolCalls[].id`。必须对应当前处于待确认状态的调用，否则框架会拒绝 |
| `approved` | boolean | 否 | 是否批准执行，**默认 `false`（拒绝）**——采用安全默认 |
| `toolName` | string | 否 | 工具名，取自事件 `toolCalls[].name`，建议回传 |
| `input` | object | 否 | 工具入参，取自事件 `toolCalls[].input`。用户也可修改入参后再执行 |

**说明**：

- 不携带 `confirmResults` 时即普通对话；携带后本应用于恢复挂起的调用（当前入口未接线，见上方边界）
- 拒绝（`approved: false`）时该工具调用被终止，Agent 会收到拒绝结果并继续生成回复
- 框架负责校验（ID 有效性、重复、是否处于待确认状态）；平台入口当前的参数转换尚未接线（见上方边界）

### 会话管理

`yunxi-ingress` 的 `ConversationController` 只暴露两个会话端点：

| 方法 | 端点 | 说明 |
|------|------|------|
| POST | `/api/conversations` | 同步对话（一次性返回 `ConversationResponse`） |
| POST | `/api/conversations/stream` | 流式对话（SSE，`agent-event` 等命名事件） |

会话列表查询、按会话 id 查消息、子路径追加聊天、取消执行、活跃请求数等端点**当前不存在**——历史文档列过的 `/api/conversations/list`、`/api/conversations/{conversationId}`、`/api/conversations/{conversationId}/messages`、`/api/conversations/{conversationId}/chat`、`/api/conversations/{conversationId}/stream`、`/api/conversations/cancel/{cancelToken}`、`/api/conversations/requests/active-count` 均为未实现的旧契约，使用前请以实际 Controller 为准。会话历史的持久化由框架状态存储承担（standalone 本地文件 / cluster Redis），不经 HTTP 查询端点暴露。

### Agent 中断控制

`/api/conversations/agent/{name}/interrupt`、`/status`、`/resume` 端点**当前不存在**（历史文档列过，全仓无对应实现）。中断/恢复属 AgentScope-Java 框架层能力，平台入口未暴露 HTTP 端点。

### 推理轨迹（Trace）

`yunxi-observability` 提供轨迹的**数据模型与存储接口**：`TraceRecord`（`traceId` / `userId` / `sessionId` / `createdAt` / `spans`）、`TraceSummary`（列表概要投影，`spans` 替换为 `spanCount` 计数）、`TraceStore`；生产唯一存储实现是 `JdbcTraceStore`（平台共享数据库的 `yunxi_trace` 表，standalone 与 cluster 同一实现，写入经有界异步队列、读到刚写入的数据为最终一致）。框架 `OtelTracingMiddleware` 产生 span，平台自有 OpenTelemetry SDK + `TraceStoreSpanProcessor` 把一次 Agent 轮次的 `invoke_agent` / `chat` / `execute_tool` span 聚合写入 `TraceStore`（默认开启，`yunxi.trace.ingest.enabled=false` 可关闭）。

管理端只读查询入口（tenantId 必填，不提供跨租户无过滤全量查询；列表返回 `TraceSummary` 投影、不含 spans 正文，正文经单条获取）：

```http
GET /v1/admin/traces?tenantId=<tenant>&userId=&sessionId=&from=&to=&offset=0&limit=50
GET /v1/admin/traces/<traceId>?tenantId=<tenant>   # 归属不匹配返回 404
GET /v1/admin/traces/<traceId>/replay?tenantId=<tenant>   # text/event-stream，只读回放
```

回放端点把已落库的 span 按起始时间排序，逐条输出 `event: span`，最后输出 `event: done`；每个 span 事件携带序号、相对偏移与原始 span 字段。它只投影历史轨迹，不重新执行 Agent、模型或工具，也不提供续跑。SSE / AG-UI 实时输出仍由框架 Agent 事件流直接产生，不经过轨迹库。详见 [14. 可观测](./14-observability.md)。

### 健康检查

```http
GET /actuator/health
```

**响应**

```json
{
  "status": "UP",
  "components": {
    "redis": { "status": "UP" }
  }
}
```

> 健康检查的核心组件为 `redis`（`spring.data.redis.*`，Spring Boot 3.x 的绑定前缀）与 `db`（ConfigCenter 的 MySQL）：任一不可用时聚合状态变为 `DOWN`（HTTP 503）。Redis 库号由 `REDIS_DATABASE` 环境变量控制。若 `redis` 组件报 `NOAUTH`，说明连接未带上密码——先确认配置前缀是否为 `spring.data.redis`（写成旧的 `spring.redis` 会被静默忽略，表现为「配置看着全对但健康检查 503」）。

---

## MCP 工具（外部服务器注册）

平台**不对外暴露** HTTP MCP 端点（不存在 `POST /mcp` 或 `X-MCP-Token` 请求头）。MCP 服务器作为独立进程运行（见 [yunxi-mcp-servers](https://gitcode.com/chenyao813/yunxi-mcp-servers)，端口以各服务 README 为准，如 `nutrition-mcp` 40602、`text2sql-mcp` 40110），平台作为 MCP **客户端**连接它们，并把工具注册进 Agent 的 Toolkit。

### 注册机制

Agent 启动时由 `AgentConfigurer` 经 `McpDirectory` 读取 MCP 服务器配置（`yunxi-config/src/main/resources/config/mcp.yml` 的 `yunxi.mcp.nacos.static-servers` 仅在 Nacos 快照为空时作首次引导种子，之后以 Nacos 全量快照为唯一真相源），使用框架原生 `McpClientBuilder` 以 SSE / stdio / Streamable HTTP 三种传输方式连接服务器，随后通过 `Toolkit.registration().mcpClient(...).group(name).apply()` 把工具按服务器名分组注册进各 Agent。单个服务的启用/停用由目录条目的 `enabled` 控制（动态注册接口写入 Nacos 快照）。

### 配置示例（SSE 模式）

```yaml
yunxi:
  mcp:
    nacos:
      static-servers:
        - name: database
          enabled: true            # 环境变量：YUNXI_MCP_STATIC_SERVERS_0_ENABLED
          transport: sse
          url: http://localhost:40101/mcp/sse
          timeout: 60000
          description: "数据库操作 MCP 服务器"
```

### 配置示例（stdio 模式）

```yaml
yunxi:
  mcp:
    nacos:
      static-servers:
        - name: puppeteer
          enabled: false
          transport: stdio
          command: npx
          args: ["-y", "@modelcontextprotocol/server-puppeteer"]
```

### 工具调用方式

注册后的 MCP 工具与普通工具一样，由 Agent 在对话过程中根据任务自主调用（工具按服务器名分组），客户端无需直接调用 MCP 接口，通过 Chat API 即可触发。注册项可选 `toolNamePrefix`，该前缀经框架原生 MCP 注册选项加在模型可见工具名上；空前缀沿用远端工具名，用于同名工具与内置工具或其他 MCP 工具共存时避免互相覆盖。

### 动态注册（运行时 REST API）

除静态配置外，平台提供运行期动态注册 MCP 服务器的 REST API，适用于「不停机接入新工具」「多实例统一治理」等场景。动态注册以 Nacos 配置中心为协调底座：

- 每个 MCP 服务器作为目录条目持久化到 Nacos `dataId`（默认 `yunxi.mcp-servers.json`，`group` 默认 `YUNXI_MCP_GROUP`），进程重启后目录不丢失；
- 多实例经同一配置快照对齐目录（各实例监听快照变更实时重建内存权威目录），不使用 Nacos Naming 服务发现；
- 目标服务器不可达时，该服务器仅 WARN 降级并在下次调用时自动重连，**不会**阻塞 HTTP 请求或抛 500；
- Nacos 是必备底座，不可达或读写失败即启动失败，不存在本地内存降级路径。

> 说明：动态注册的服务器与首次引导种子共享同一套 `Toolkit` 注册逻辑，工具同样按服务器名分组、由 Agent 在对话中自主调用。所有写操作先更新内存目录、再以 CAS 发布完整快照回 Nacos；Nacos 不可达即启动失败。所有接口位于 `/api/mcp/servers`，受平台统一安全模型保护（见 [06. 配置指南 · 安全配置](./06-configuration.md#安全配置)）。

**列出当前目录**

```http
GET /api/mcp/servers
```

返回 `McpServerConfig` 列表（字段对齐 MCP 官方 `server.json` 规范，便于生态互认；`status` 为运行时只读字段）。示例：

```json
[
  {
    "name": "nutrition",
    "transport": "sse",
    "url": "http://localhost:40602/mcp/sse",
    "enabled": true,
    "status": "UP",
    "group": "nutrition"
  }
]
```

| 字段 | 类型 | 说明 |
|------|------|------|
| `name` | string | 服务器名（即工具组名） |
| `transport` | string | 传输方式：`sse` / `stdio` / `streamable-http` |
| `url` | string | sse / streamable-http 模式地址 |
| `command` | string | stdio 模式启动命令 |
| `args` | string | stdio 模式参数（空格分隔） |
| `headers` | string | 自定义请求头（JSON） |
| `env` | string | 环境变量（JSON） |
| `timeout` | string | 连接超时（毫秒） |
| `enabled` | boolean | 是否注入 Toolkit |
| `toolNamePrefix` | string | 可选工具名前缀；空串表示使用远端工具名 |
| `status` | string | 健康状态：`UP` / `DOWN`（由目录探活得出，无本地降级态） |

**注册（或更新）一个服务器**

```http
POST /api/mcp/servers?name=nutrition
```

请求体为 `McpServerConfig`，常用字段：

| 字段 | 类型 | 必填 | 说明 |
|------|------|------|------|
| `transport` | string | 是 | 传输方式：`sse` / `stdio` / `streamable-http`（字段名以 `McpServerConfig.transport` 为准，不是 `type`） |
| `url` | string | sse/http 必填 | 服务器地址 |
| `command` | string | stdio 必填 | 启动命令 |
| `args` | array | stdio 可选 | 启动参数 |
| `headers` | map | 可选 | 自定义请求头 |
| `env` | map | 可选 | 环境变量 |
| `timeout` | int | 可选 | 连接超时（毫秒，默认 60000） |
| `description` | string | 可选 | 服务器描述 |
| `group` | string | 可选 | 工具组名（默认与 `name` 相同） |
| `toolNamePrefix` | string | 可选 | 模型可见工具名前缀；未设置或空串沿用远端名 |

SSE 模式示例：

```bash
curl -X POST "http://localhost:40001/api/mcp/servers?name=nutrition" \
  -H "Content-Type: application/json" \
  -d '{
    "transport": "sse",
    "url": "http://localhost:40602/mcp/sse",
    "timeout": 60000,
    "description": "营养计算 MCP 服务器"
  }'
```

返回 HTTP 200（空响应体）；注册失败（如 Nacos 快照发布失败）返回 5xx 并带错误信息。

注册为异步注入：HTTP 仅创建目录条目并激活工具组，真实连接（含 `initialize` 握手）在后台完成；若目标此刻不可达，仅记录 WARN 并在首次调用时自动重连。

**注销一个服务器**

```http
DELETE /api/mcp/servers?name={name}
```

返回 HTTP 200（空响应体）；从目录移除并卸载对应工具组，全量快照同步回写 Nacos。

---

## 工作区规则（管理端）

租户级工作区规则以配置中心 `agent_rule` kind 为唯一真相源，管理端维护入口为：

```http
GET    /v1/admin/rules?tenantId=<tenant>
POST   /v1/admin/rules
PUT    /v1/admin/rules/{name}
DELETE /v1/admin/rules/{name}?tenantId=<tenant>
```

请求体字段为 `tenantId` / `name` / `type` / `description` / `enabled` / `content`；`type` 取 `ALWAYS` / `ON_DEMAND` / `MANUAL`。租户须已登记，同名创建返回 409。只有 `ALWAYS` 且 `enabled=true` 的规则会在每次请求生成系统提示词时按名称排序追加为「工作区规则」段；`ON_DEMAND` / `MANUAL` 只登记不自动注入。运行时不缓存规则正文，禁用或删除后下一次请求即生效；写操作落 `rule.create` / `rule.update` / `rule.delete` 管理审计。

## 租户技能管理（管理端）

内置技能以只读条目展示，租户技能读写全部委托框架原生 `AgentSkillRepository` 的租户路由实现，平台不另存技能正文。仅当 `yunxi.skill.jdbc.enabled=true` 时装配以下入口：

```http
GET    /v1/admin/skills?tenantId=<tenant>
POST   /v1/admin/skills
PUT    /v1/admin/skills/{name}
DELETE /v1/admin/skills/{name}?tenantId=<tenant>
```

请求体字段为 `tenantId` / `name` / `description` / `content`；租户须已登记，同名创建返回 409，内置技能不可修改。写操作落 `skill.create` / `skill.update` / `skill.delete` 管理审计。

## 自定义 Agent（管理端）

自定义 Agent 使用独立 `custom.<tenantId>.<localName>` 命名空间，与发布包定义物理隔离；只有 `PUBLISHED` 状态进入运行时装配。管理端支持完整 YAML 草稿与版本生命周期：

管理控制台「工作区配置」页的新建/编辑对话框提供内置模板（通用只读 / 文档处理 / 代码执行 Docker 沙箱 / MCP 集成）与 MCP 订阅、允许工具、摘除工具多选控件，表单修改自动写回 YAML；工具候选来自 `GET /v1/admin/tool-catalog`（运行中 Agent 真实工具目录，含工具名与展示名），展示名按「内置映射 → 目录 title → 英文名」回退：MCP 工具在服务器 tool 声明中提供 title 即显示该名称，无需改动前端；目录不可用时仍可手输。

```http
POST   /v1/admin/custom-agents                         # 保存草稿，不改动运行时
POST   /v1/admin/custom-agents/{agentId}/publish       # 发布并精确重建本实例目标 Agent
POST   /v1/admin/custom-agents/{agentId}/rollback/{vN} # 回滚并精确重建
GET    /v1/admin/custom-agents?tenantId=<tenant>
GET    /v1/admin/custom-agents/{agentId}/definition
GET    /v1/admin/custom-agents/{agentId}/versions
DELETE /v1/admin/custom-agents/{agentId}               # 摘除定义与版本历史
```

保存请求体为 `tenantId` / `localName` / `yaml`；发布、回滚与摘除请求体可选 `operator` / `note`，操作者以认证主体为准。所有操作落 `custom_agent.*` 管理审计；发布与回滚经平台发布门禁校验，其他实例经配置中心广播最终一致。

## 工作区与部署配置（管理端）

```http
GET /v1/admin/workspace-config/capabilities  # 当前部署是否启用可写租户技能后端
GET /v1/admin/bootstrap-config               # 只读展示引导期配置
```

部署配置端点分组返回数据库连接、Redis 连接、身份模式与部署形态的当前生效值及来源，口令 / 密钥类字段只回显是否已设置或掩码，不返回明文。这类配置属引导期依赖，不支持管理端热改；修改须落在环境变量或 `config/*.yml` 并重启生效。

## 管理员账号（管理端）

平台管理员口令存数据库（配置中心 `admin_credential` kind 行，BCrypt 哈希，明文不落库）；`yunxi.security.user-password` 只作首启播种种子，库中已有凭证后该配置不再参与认证。修改口令须先验证当前口令，新口令长度不得少于 8 位且不得与当前口令相同：

```http
POST /v1/admin/account/password
Content-Type: application/json

{
  "currentPassword": "yunxi-dev-pass",
  "newPassword": "new-pass-1234"
}
```

成功返回 `200 {"changed": true}`；当前口令错误、新口令强度不足或与当前相同返回 `400 {"error": "..."}`。变更即时全局生效（认证路径直读数据库，多实例部署下改密即时一致）。管理控制台「账号安全」页调用同一端点。忘记口令时用 `yunxi.security.reset-admin-credential=true`（须同时配置 `yunxi.security.user-password`）启动期覆盖库中凭证。

## 管理员账号管理（管理端）

管理员账号（登录名 + 口令）存数据库，支持创建多个账号；所有账号权限一致（同获平台管理角色），菜单与数据权限暂不区分：

```http
GET /v1/admin/users

POST /v1/admin/users
Content-Type: application/json

{
  "username": "ops-user",
  "password": "ops-pass-123"
}
```

列表返回 `{"users": [{"username": "...", "status": "ACTIVE", "updatedAt": "...", "menuPermissions": ["*"], "tenantScope": "ALL", "allowedTenantIds": []}]}`，不携带口令哈希。创建成功返回 `200 {"created": true}`；用户名重复返回 `409 {"error": "..."}` 且不覆盖既有凭证（原子判重）；用户名（字母、数字、下划线、点、连字符，1–64 位）或口令（≥ 8 位）不合规返回 `400`。新账号即时全局生效（认证路径直读数据库），创建落 `user.create` 管理审计。管理控制台「用户管理」页调用同一组端点。

账号状态与授权管理：

```http
GET  /v1/admin/users/me                         # 当前账号授权（用户名/状态/菜单权限/租户范围；不含口令哈希）
GET  /v1/admin/users/menu-catalog               # 可授权菜单码目录（前端表单与后端校验同源）
POST /v1/admin/users/{username}/status          # {"status":"DISABLED"|"ACTIVE"} 停用/启用
DELETE /v1/admin/users/{username}               # 删除账号
PUT  /v1/admin/users/{username}/grant           # {"menuPermissions":["/tenants","*"],"tenantScope":"LIST","allowedTenantIds":["t1"]}
```

- 只有 ACTIVE 且菜单与租户范围均为全权限的账号可创建、停用、启用、删除或授权账号；受限账号可查看列表，写操作返回 403。
- 停用账号立即拒绝认证；删除从真相源移除；**最后一个 ACTIVE 全权限管理员不可停用、删除或回收全权限**（防自锁，返回 400）。
- 菜单权限码是前端路由 path（如 `/tenants`、`/quota`），`*` 表示全部；`/v1/admin/users/me` 返回当前账号授权，前端据此隐藏无权限菜单（仅为体验，安全边界在后端）。
- 数据权限：`tenantScope=ALL` 可见全部租户；`LIST` 仅可访问 `allowedTenantIds` 中租户。**所有管理端点统一经后端数据权限切面**：带 `tenantId` 参数（路径/查询/请求体）的端点越权返回 403；只带资源 ID 的端点按应用 / Agent ID 反查租户（含请求体 `appId` / `agentId`），多个来源任一越权即拒绝。全局列表端点按白名单收缩结果。无租户维度的全局端点仅受菜单权限控制。
- 每个写操作落 `user.status` / `user.delete` / `user.grant` 管理审计（只记事件不记口令）。

## Durable 执行内核管理端点（管理端）

Durable 统一执行内核（`yunxi.durable.enabled=true` 时装配）的管理面入口，复用 `/v1/admin/**` 认证与 RBAC；Durable 未启用时返回 404。会话 / 线程 / Turn / 事件查询以 `tenantId` 必填红线作用于租户键空间；工具执行结果不可确认（UNKNOWN）时经宿主证据对账恢复：

```http
POST /v1/admin/durable/{sessionId}/threads/{threadId}/turns/{turnId}/reconciliation
```

HITL 待审与裁决回流：工具触发 HITL 确认时 Turn 进入 `WAITING` 并持久化待审交互，服务重启后由其他实例接管，不丢审批：

```http
GET  /v1/admin/durable/pending-interactions?tenantId=<tenant>[&sessionId=<session>]
POST /v1/admin/durable/{sessionId}/threads/{threadId}/turns/{turnId}/interactions/{interactionId}/respond
```

- 待审查询返回定位键（sessionId/threadId/turnId）、等待条件与 pending 交互清单（`interactionId` / `kind` / `status` / `call`）；automatic 与已应答交互被过滤。提供 `sessionId` 时只枚举该会话（大会话量租户建议收窄查询）。
- 裁决提交请求体 `{"requestId": "resp-1", "approved": true}`（confirmation 交互要求 boolean）。`requestId` 为幂等键，重试沿用原值；重复裁决、已应答或 Worker 托管的交互由框架拒绝（409/400/404 语义映射）。裁决值原样透传框架，拒绝与恢复语义由框架权限引擎保证；每次提交（含拒绝）落管理审计 `durable.interaction.respond`。

### 灰度切流（管理端）

人工决定哪些租户走 Durable 执行内核（Durable 未启用时端点返回 404）。唯一真相源是配置中心片段 `durable_cutover`，`config/*.yml` 的 `yunxi.durable.cutover-all` / `cutover-tenants` 仅作首启种子；写入后经失效广播驱动全部实例热生效，无需重启，并落管理审计 `durable.cutover.change`：

```http
GET  /v1/admin/durable/cutover                 # {"effective":{"allTenants":bool,"tenantIds":[]},"configured":{...},"source":"fragment|fallback"}
PUT  /v1/admin/durable/cutover
Content-Type: application/json

{"allTenants": false, "tenantIds": ["tenant-a", "tenant-b"]}
```

`allTenants=true` 时全部租户走 Durable，`tenantIds` 应提交空数组；`allTenants=false` 时仅显式名单生效，名单为空或字段缺失返回 400。片段重载失败时沿用当前策略（fail-open），不静默全量切换。管理控制台「灰度切流」页调用同一端点，并只呈现真实指标 / 审计 / 轨迹供人工判定，不计算晋级评分、不自动切换。

### 模型 Provider 白名单（只读）

目录条目的 `provider` 只能引用启动期固定的白名单 id（框架 ServiceLoader 发现的 `ModelProvider` 实现 + `openai-compatible`）。HTTP 面提交工厂类名 / 反射加载 / 未登记 id 一律 400 拒绝，无法从管理端扩充工厂：

```http
GET /v1/admin/model-catalog/providers   # {"allowedProviderIds":[...],"spiProviderIds":[...]}
```

管理控制台「模型目录」页只读展示该白名单，OpenAI 兼容自定义端点通道保持不变。

## 配额与计费管理端点（管理端）

复用 `/v1/admin/**` 认证。配额覆盖写配置中心（跨实例一致），价目/账单/用量真相源在 PostgreSQL。

### 配额覆盖（租户 / 用户 / 机构三级）

```http
GET/PUT/DELETE /v1/admin/quota/tenants/{tenantId}                    # 租户级
GET/PUT/DELETE /v1/admin/quota/tenants/{tenantId}/users/{userId}     # 用户级
GET    /v1/admin/quota/tenants/{tenantId}/orgs                       # 机构聚合级（另有单条 GET）
PUT    /v1/admin/quota/tenants/{tenantId}/orgs/{orgId}
DELETE /v1/admin/quota/tenants/{tenantId}/orgs/{orgId}
```

租户级 PUT 请求体 `{"dailyRequestLimit": 1000, "concurrentSessionLimit": 5, "dailyTokenLimit": 500000, "dailyCostLimit": 10000000, "dailyCostReserve": 1000000}`，字段可空（未设维度不限额），全空返回 400。用户级 PUT `{"dailyTokenLimit": 200000, "dailyCostLimit": 2000000}`（token 与金额至少一项必填）。机构级 PUT `{"dailyRequestLimit": 1000, "dailyTokenLimit": 500000, "dailyCostLimit": 10000000}`，全空返回 400；机构桶键为 `租户 + 机构`，不含 userId，即「该机构下所有用户之和」的上限。DELETE 后回到不限额；变更落管理审计 `quota.change`。

金额字段单位为微元（1e-6 元），与价目（元/百万 token）纯整数换算对齐。每日金额是强限额：调用入口按 `dailyCostReserve`（未配置时运行时取内置默认 1 元）原子预留单次调用预估金额，预留后累计超限即回退预留并返回 429；调用结束按实际用量（各 token 类别价目 × token 数之和）一次性结算修正。预留 ≥ 实际即零超支；超支被限制在预估误差内。

### 身份候选与机构目录

```http
GET    /v1/admin/identities/{tenantId}?appId=&orgId=&q=   # {"orgs":[...],"users":[...]}
GET    /v1/admin/orgs/{tenantId}
GET    /v1/admin/orgs/{tenantId}/{orgId}
PUT    /v1/admin/orgs/{tenantId}
DELETE /v1/admin/orgs/{tenantId}/{orgId}
```

身份候选来自观测表 `yunxi_call_identity`（调用入口按 `(tenant, app, org, site, user)` 去重 upsert），按租户强制过滤，`appId` / `orgId` / `q` 可选过滤并去重。每个候选项为 `{"id": "...", "displayName": "...", "source": "DIRECTORY|REPORTED|RAW"}`：展示名按目录权威名 > 第三方自报名（未验签）> 原始 ID 叠加，`source` 标明来源。自报值只作展示，不参与身份判定或配额桶键。

机构目录 `yunxi_org_directory` 是管理端维护的权威元数据：PUT 请求体 `{"orgId": "...", "parentOrgId": "", "nature": "养老机构", "displayName": "..."}`（`orgId` 必填，`parentOrgId` 空表示顶层，须同租户且不形成父子环，否则 400）。`nature` 是纯展示分组元数据，框架与运行时不读取；`displayName` 覆盖自报名。写入与删除落管理审计 `identity.org.write` / `identity.org.delete`。两表由 `deploy/infra/init/identity-catalog-schema.sql` 创建。

### 价目管理

```http
PUT /v1/admin/prices/{tenantId}/{priceMetric}   # priceMetric = INPUT_TOKENS | OUTPUT_TOKENS | CALLS
GET /v1/admin/prices/{tenantId}?priceMetric=CALLS&modelId=dashscope:qwen-plus
```

PUT 请求体 `{"modelId": "dashscope:qwen-plus", "pricePerUnit": 4, "validFrom": "2026-06-01T00:00:00Z"}`：`modelId` 为框架模型 id（provider:model，与用量账本 `model_id` / 路由决策同一命名空间），留空表示租户默认兜底价。`pricePerUnit` 的单位由指标决定：`INPUT_TOKENS` / `OUTPUT_TOKENS` 为每百万 token 金额，`CALLS` 为每千次模型调用金额（如 4 表示 4 元/千次，即 0.004 元/次）；每次模型调用结束事件记 1 次调用，零 token 调用同样计入。写入即在同一事务内关闭同键（租户 × 模型 × 指标）当前生效版本（`valid_to = validFrom`）并插入新版本；`validFrom` 必须晚于该键最新版本，否则 400。历史版本永久保留，按模型 + 指标 + 生效起点排序返回。变更落管理审计 `billing.price.change`。

### 金额账单

```http
POST /v1/admin/bills/{tenantId}/generate?orgId=&from=&to=
GET  /v1/admin/bills/{tenantId}?orgId=
GET  /v1/admin/bills/{tenantId}/{billId}
```

`from` / `to` 为定宽 ISO-8601，`[from, to)` 左闭右开；`orgId` 留空表示整租户账单。生成按用量时刻解析命中价目，以 BigDecimal 按指标单位量计算金额并汇总为不可变快照（明细含 `inputTokens` / `outputTokens` / `callCount` 与命中价目版本），相同账期 + scope 重复生成返回既有账单（幂等）。`unpricedRows > 0` 表示存在未命中价目的用量行（已标记，不按 0 吞掉）。详情含逐行明细供对账。生成落管理审计 `billing.bill.generate`。

### 用量对账

```http
GET /v1/admin/usage/{tenantId}?orgId=&modelId=&from=&to=
```

按账期 + scope + 模型查询用量账本行（append-only 真相源），字段含应用/机构/用户/模型归因、请求内容摘要与 input/output token；机构与模型过滤均可选。Redis 配额计数不作计费依据。

管理端的「价目管理 / 金额账单 / 用量对账」三页以 `YYYY-MM-DD HH:mm:ss` 录入与展示账期日期时间（公共时间控件），提交给 API 的仍是定宽 ISO-8601 `YYYY-MM-DDTHH:mm:ssZ`：界面只换分隔符、不做时区换算，避免账期边界在字典序命中时发生平移。表格中的「发生时刻 / 创建时刻 / 生成时刻」是真实瞬时点，按浏览器本地时区显示。

## 错误码

### HTTP 状态码

| 状态码 | 说明 |
|--------|------|
| 200 | 成功 |
| 400 | 请求参数错误 |
| 401 | 未认证 |
| 403 | 无权限 |
| 404 | 资源不存在 |
| 500 | 服务器内部错误 |

### MCP 协议错误码（参考，供 MCP 服务器实现使用）

| 错误码 | 名称 | 说明 |
|--------|------|------|
| -32700 | PARSE_ERROR | 解析错误 |
| -32600 | INVALID_REQUEST | 无效请求 |
| -32601 | METHOD_NOT_FOUND | 方法未找到 |
| -32602 | INVALID_PARAMS | 无效参数 |
| -32603 | INTERNAL_ERROR | 内部错误 |

---

## SDK 使用

平台前端 SDK 是 **`agent-web-sdk`**（源码共享形态，非 npm 发布包）：消费方经构建别名引用同一份源码，页面即挂载 `window.yunxiChat` / `window.resetYunxiConversation` 全局接口。当前无官方 Java/Android/iOS SDK，App 与业务后端直接调用上文 REST 端点。

### 前端 SDK（浏览器）

```javascript
import '@web-sdk/yunxi-chat.js';   // 挂载 window.yunxiChat / window.resetYunxiConversation

// 流式对话（默认模式）：事件级回调
window.yunxiChat({
  agentId: 'example-assistant',     // Agent 唯一标识（必填）
  text: '你好，请介绍一下自己',
  userId: 'user001',                // 可选：终端用户标识
  // sessionId 省略时 SDK 自动生成并跨轮复用（autoManageConversation 默认开）
  onDelta: (delta, full) => console.log('[回复]', full),
  onTodo:  (todos, meta) => console.log('[任务]', todos),
  onA2ui:  (payload) => console.log('[A2UI]', payload),
  onDone:  (full) => console.log('[结束]', full)
});

// 同步对话：一次性返回完整文本
const text = await window.yunxiChat({ agentId: 'example-assistant', text: '你好', mode: 'sync' });

// 新开一轮对话：重置自动管理的会话
window.resetYunxiConversation();
```

- `opts` 请求体字段与后端 `ConversationRequest` 一一对应：`agentId` / `text` / `sessionId` / `userId` / `context`；另支持 `mode: 'stream'`（默认）| `'sync'` 与 `autoManageConversation: false`（关闭会话自动管理）
- 回调：`onDelta(delta, fullSoFar)`、`onTodo(todos, meta)`、`onA2ui(payload)`、`onMacroDsl(dsl)`、`onDone(fullText)`、`onError(err)`
- SDK 自身不注入认证头：同源部署依赖浏览器既有会话，第三方跨域场景由 BFF 注入凭证三头（见 [第三方应用接入](./20-third-party-integration.md)）

完整 API 见 [agent-web-sdk/README.md](../../agent-web-sdk/README.md)。

---

**上一页**: [08. 部署指南](./08-deployment.md)  
**下一页**: [10. 技能系统 →](./10-skills.md)
