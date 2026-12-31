# 云曦第三方应用接口

> 版本：2.1.0 · 由 OpenAPI 规范自动生成，请勿手工编辑；生成命令见 `scripts/generate-third-party-api-docs.ps1`。

面向第三方应用的数据面接口。

认证方式：
1. 自助接入：POST /v1/public/application-requests 提交申请，管理员审批后凭一次性 claimToken 调用 POST /v1/public/application-requests/{requestId}/claim 领取 appId/keyId/secret；
2. 应用凭证三头：X-Yunxi-App-Id、X-Yunxi-Key-Id、X-Yunxi-Secret，仅可访问数据面；
3. Bearer JWT：与凭证三头二选一，优先按 JWT 验签；
4. 终端用户断言：开启能力的应用由 BFF 签发 X-Yunxi-End-User。
管理面 /v1/admin/** 不在本分组内，凭证调用管理面返回 403。

## 接口清单

### GET `/a2a/{agentId}`

**按路径读取 Agent Card**

返回指定 Agent 的 A2A 能力描述卡片

| 参数 | 位置 | 必填 | 说明 |
|---|---|---|---|
| `agentId` | path | 是 |  |
| `X-Yunxi-App-Id` | header | 否 | 已注册第三方应用 ID，与 keyId/secret 配套使用 |
| `X-Yunxi-Key-Id` | header | 否 | 应用凭证密钥 ID |
| `X-Yunxi-Secret` | header | 否 | 应用凭证明文密钥（仅存于调用方环境变量，不明文落库） |
| `Authorization` | header | 否 | 可选：Bearer JWT，与凭证三头二选一，Bearer 优先 |

响应：`200` OK

### POST `/a2a/{agentId}`

**发送 A2A 消息**

按 A2A 协议处理 JSON-RPC 请求并返回协议响应

| 参数 | 位置 | 必填 | 说明 |
|---|---|---|---|
| `agentId` | path | 是 |  |
| `X-Yunxi-App-Id` | header | 否 | 已注册第三方应用 ID，与 keyId/secret 配套使用 |
| `X-Yunxi-Key-Id` | header | 否 | 应用凭证密钥 ID |
| `X-Yunxi-Secret` | header | 否 | 应用凭证明文密钥（仅存于调用方环境变量，不明文落库） |
| `Authorization` | header | 否 | 可选：Bearer JWT，与凭证三头二选一，Bearer 优先 |

请求体：`application/json` · string

响应：`200` OK

### GET `/a2a/{agentId}/.well-known/agent-card.json`

**读取标准 Agent Card**

按 A2A 规范路径返回 Agent 能力描述卡片

| 参数 | 位置 | 必填 | 说明 |
|---|---|---|---|
| `agentId` | path | 是 |  |
| `X-Yunxi-App-Id` | header | 否 | 已注册第三方应用 ID，与 keyId/secret 配套使用 |
| `X-Yunxi-Key-Id` | header | 否 | 应用凭证密钥 ID |
| `X-Yunxi-Secret` | header | 否 | 应用凭证明文密钥（仅存于调用方环境变量，不明文落库） |
| `Authorization` | header | 否 | 可选：Bearer JWT，与凭证三头二选一，Bearer 优先 |

响应：`200` OK

### POST `/agui/run`

**发送 AG-UI 运行请求（SSE 流式）**

| 参数 | 位置 | 必填 | 说明 |
|---|---|---|---|
| `X-Agent-Id` | header | 否 |  |
| `X-Yunxi-App-Id` | header | 否 | 已注册第三方应用 ID，与 keyId/secret 配套使用 |
| `X-Yunxi-Key-Id` | header | 否 | 应用凭证密钥 ID |
| `X-Yunxi-Secret` | header | 否 | 应用凭证明文密钥（仅存于调用方环境变量，不明文落库） |
| `Authorization` | header | 否 | 可选：Bearer JWT，与凭证三头二选一，Bearer 优先 |

请求体：`application/json` · string

响应：`200` OK

### POST `/agui/run/{agentId}`

**发送 AG-UI 运行请求（SSE 流式）**

| 参数 | 位置 | 必填 | 说明 |
|---|---|---|---|
| `agentId` | path | 是 |  |
| `X-Agent-Id` | header | 否 |  |
| `X-Yunxi-App-Id` | header | 否 | 已注册第三方应用 ID，与 keyId/secret 配套使用 |
| `X-Yunxi-Key-Id` | header | 否 | 应用凭证密钥 ID |
| `X-Yunxi-Secret` | header | 否 | 应用凭证明文密钥（仅存于调用方环境变量，不明文落库） |
| `Authorization` | header | 否 | 可选：Bearer JWT，与凭证三头二选一，Bearer 优先 |

请求体：`application/json` · string

响应：`200` OK

### POST `/api/conversations`

**发送会话消息（同步）**

以 JSON 一次性返回本轮对话结果

| 参数 | 位置 | 必填 | 说明 |
|---|---|---|---|
| `X-Yunxi-App-Id` | header | 否 | 已注册第三方应用 ID，与 keyId/secret 配套使用 |
| `X-Yunxi-Key-Id` | header | 否 | 应用凭证密钥 ID |
| `X-Yunxi-Secret` | header | 否 | 应用凭证明文密钥（仅存于调用方环境变量，不明文落库） |
| `Authorization` | header | 否 | 可选：Bearer JWT，与凭证三头二选一，Bearer 优先 |

请求体：`application/json` · ConversationRequest

响应：`200` OK

### POST `/api/conversations/stream`

**发送会话消息（SSE 流式）**

以 SSE 事件流逐帧下发本轮对话结果与状态

| 参数 | 位置 | 必填 | 说明 |
|---|---|---|---|
| `X-Yunxi-App-Id` | header | 否 | 已注册第三方应用 ID，与 keyId/secret 配套使用 |
| `X-Yunxi-Key-Id` | header | 否 | 应用凭证密钥 ID |
| `X-Yunxi-Secret` | header | 否 | 应用凭证明文密钥（仅存于调用方环境变量，不明文落库） |
| `Authorization` | header | 否 | 可选：Bearer JWT，与凭证三头二选一，Bearer 优先 |

请求体：`application/json` · ConversationRequest

响应：`200` OK

### GET `/api/mcp/servers`

**列出 MCP 服务器（只读）**

返回已注册 MCP 服务器目录，凭证字段已掩码；写操作仅管理员可用

| 参数 | 位置 | 必填 | 说明 |
|---|---|---|---|
| `X-Yunxi-App-Id` | header | 否 | 已注册第三方应用 ID，与 keyId/secret 配套使用 |
| `X-Yunxi-Key-Id` | header | 否 | 应用凭证密钥 ID |
| `X-Yunxi-Secret` | header | 否 | 应用凭证明文密钥（仅存于调用方环境变量，不明文落库） |
| `Authorization` | header | 否 | 可选：Bearer JWT，与凭证三头二选一，Bearer 优先 |

响应：`200` OK

### POST `/v1/chat/completions`

**发起对话（OpenAI 兼容，同步 JSON 或 SSE 流式）**

model 字段填 agentId；按请求参数选择同步 JSON 或 SSE 流式响应。

| 参数 | 位置 | 必填 | 说明 |
|---|---|---|---|
| `X-Yunxi-App-Id` | header | 否 | 已注册第三方应用 ID，与 keyId/secret 配套使用 |
| `X-Yunxi-Key-Id` | header | 否 | 应用凭证密钥 ID |
| `X-Yunxi-Secret` | header | 否 | 应用凭证明文密钥（仅存于调用方环境变量，不明文落库） |
| `Authorization` | header | 否 | 可选：Bearer JWT，与凭证三头二选一，Bearer 优先 |

请求体：`application/json` · ChatCompletionsRequest

响应：`200` OK

### POST `/v1/public/application-requests`

**提交第三方应用接入申请**

匿名提交候选 appId、展示名、联系人与用途；返回 requestId 与 PENDING，不返回密钥或租户。被拒后可用同一 appId 重新申请。

| 参数 | 位置 | 必填 | 说明 |
|---|---|---|---|
| `Content-Type` | header | 否 | 请求体格式：application/json |

请求体：`application/json` · SubmitRequest

响应：`200` OK

### POST `/v1/public/application-requests/{requestId}/claim`

**凭一次性令牌领取应用凭证**

管理员审批通过后，应用系统凭一次性 claimToken 领取 appId/keyId/secret；明文仅返回一次，须写入自身环境变量。

| 参数 | 位置 | 必填 | 说明 |
|---|---|---|---|
| `requestId` | path | 是 | 申请单号 |
| `Content-Type` | header | 否 | 请求体格式：application/json |

请求体：`application/json` · ClaimRequest

响应：`200` OK

## 数据模型

### AgentRouting

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `targetAgentId` | string | 否 |  |
| `label` | string | 否 |  |
| `confidence` | number | 否 |  |
| `source` | string | 否 |  |
| `entities` | object | 否 |  |

### ChatCompletionsRequest

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `model` | string | 否 |  |
| `messages` | array | 否 |  |
| `stream` | boolean | 否 |  |
| `tools` | array | 否 |  |

### ChatMessage

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `role` | string | 否 |  |
| `content` | string | 否 |  |
| `name` | string | 否 |  |
| `tool_calls` | array | 否 |  |
| `tool_call_id` | string | 否 |  |

### ClaimRequest

一次性领取令牌请求体

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `claimToken` | string | 是 | 管理员审批或重签时签发的一次性令牌，不进 URL |

### ClaimResult

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `appId` | string | 否 |  |
| `keyId` | string | 否 |  |
| `secret` | string | 否 |  |

### ConversationRequest

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `protocol` | string | 否 |  |
| `agentId` | string | 否 |  |
| `userId` | string | 否 |  |
| `sessionId` | string | 否 |  |
| `text` | string | 否 |  |
| `tenantId` | string | 否 |  |
| `routing` | AgentRouting | 否 |  |
| `invocation` | InvocationContext | 否 |  |
| `context` | object | 否 |  |

### ConversationResponse

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `agentId` | string | 否 |  |
| `sessionId` | string | 否 |  |
| `text` | string | 否 |  |
| `status` | string | 否 |  |
| `errorCode` | string | 否 |  |
| `description` | string | 否 |  |

### FunctionCall

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `name` | string | 否 |  |
| `arguments` | string | 否 |  |

### InvocationContext

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `tenantId` | string | 否 |  |
| `tenantStatus` | string | 否 |  |
| `userId` | string | 否 |  |
| `appId` | string | 否 |  |
| `traceId` | string | 否 |  |
| `authClaims` | object | 否 |  |

### McpServerConfig

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `name` | string | 否 |  |
| `transport` | string | 否 |  |
| `url` | string | 否 |  |
| `command` | string | 否 |  |
| `args` | array | 否 |  |
| `headers` | object | 否 |  |
| `env` | object | 否 |  |
| `timeout` | integer | 否 |  |
| `enabled` | boolean | 否 |  |
| `description` | string | 否 |  |
| `group` | string | 否 |  |
| `toolNamePrefix` | string | 否 |  |
| `status` | string | 否 |  |

### McpServerView

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `name` | string | 否 |  |
| `transport` | string | 否 |  |
| `url` | string | 否 |  |
| `command` | string | 否 |  |
| `args` | array | 否 |  |
| `headers` | object | 否 |  |
| `env` | object | 否 |  |
| `timeout` | integer | 否 |  |
| `enabled` | boolean | 否 |  |
| `description` | string | 否 |  |
| `group` | string | 否 |  |
| `toolNamePrefix` | string | 否 |  |
| `status` | string | 否 |  |

### OpenAITool

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `function` | OpenAIToolFunction | 否 |  |
| `type` | string | 否 |  |

### OpenAIToolFunction

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `name` | string | 否 |  |
| `description` | string | 否 |  |
| `parameters` | object | 否 |  |
| `strict` | boolean | 否 |  |

### ServerSentEventString

### SseEmitter

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `timeout` | integer | 否 |  |

### SubmitRequest

第三方应用自助接入申请

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `appId` | string | 是 | 候选应用标识，2~64 位字母数字及点/下划线/连字符 |
| `displayName` | string | 是 | 应用展示名 |
| `contact` | string | 是 | 联系人信息 |
| `purpose` | string | 是 | 接入用途说明 |

### SubmitResult

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `requestId` | string | 否 |  |
| `status` | string | 否 |  |

### ToolCall

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `index` | integer | 否 |  |
| `id` | string | 否 |  |
| `type` | string | 否 |  |
| `function` | FunctionCall | 否 |  |
