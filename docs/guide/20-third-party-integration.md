# 第三方应用接入指南

面向**机器对机器（M2M）**调用方：第三方应用以应用凭证调用平台的数据面 API。本指南覆盖从创建应用到发起调用的完整流程，以及凭证丢失、轮换、撤销的处置。平台不向第三方开放管理面（`/v1/admin/**`）——管理面只允许平台管理员身份。

## 20.1 三个概念与一条边界

| 概念 | 字段 | 说明 |
|---|---|---|
| 应用 | `appId`、`tenantId`、`status` | 调用方的注册身份，归属一个租户。**未注册的应用不能使用凭证接入**；状态非 ACTIVE 一律拒绝 |
| 凭证 | `keyId`、`secret` | 应用调用平台的密码。平台只存 `keyPrefix` + SHA-256 hash，**不存明文**，明文仅在创建 / 轮换响应中返回一次 |
| 租户 | `tenantId` | 先登记为一等租户，再由应用注册引用，**不接受调用方自报**。凭证身份替你确定租户，请求头里的 `X-Tenant-Id` 会被覆盖 |

**边界**：凭证只能进数据面（`/api/**`、`/v1/chat/completions`、A2A、AG-UI）；管理面（`/v1/admin/**`）要求管理员角色，凭证调用返回 403。

### Web 场景的持密边界（BFF）

浏览器应用不持有平台凭证。第三方应用应把 `appId` / `keyId` / `secret` 放在自己的服务端 BFF：浏览器只访问同源 BFF，BFF 从进程环境变量读取凭证，注入三个请求头后转发数据面 API，并剥离浏览器自带的 `Authorization` / `Cookie` 与伪造凭证头。缺少凭证时 BFF 必须启动失败，避免静默退回弱身份。

本仓的标准参考实现是 `yunxi-nutritionist-web/java-bff/`：独立 Spring Boot 工程（独立 `pom.xml`，不进入平台 Maven reactor），默认端口 8081。`yunxi-nutritionist-web/` 只是 Vite 前端工程，没有 `.env` 凭证模板；凭证由 BFF 进程环境注入：

```bash
export YUNXI_BFF_APP_ID=<appId>
export YUNXI_BFF_KEY_ID=<keyId>
export YUNXI_BFF_SECRET=<secret>
```

PowerShell 对应写法为 `$env:YUNXI_BFF_APP_ID="<appId>"` 等三项。三项缺一时 BFF 拒绝启动；生产环境应由密钥管理系统注入，不写入任何随包发布的文件。本仓管理控制台的 Vite 代理只转发浏览器提交的 `Authorization`，不持有平台凭证；它与第三方应用的 BFF 是两套不同职责。

## 20.2 接入步骤

### 第一步：登记租户（平台管理员）

租户是一等控制面实体，必须先登记，应用才能引用它；应用注册不会隐式创建租户。

```bash
curl -u admin:<管理员口令> -X POST http://localhost:40001/v1/admin/tenants \
  -H 'Content-Type: application/json' \
  -d '{"tenantId":"tenant-a","displayName":"示例租户"}'
```

### 第二步：注册应用（平台管理员）

```bash
curl -u admin:<管理员口令> -X PUT http://localhost:40001/v1/admin/applications \
  -H 'Content-Type: application/json' \
  -d '{"appId":"partner-crm","tenantId":"tenant-a"}'
```

### 第三步：创建凭证（平台管理员）

```bash
curl -u admin:<管理员口令> -X POST http://localhost:40001/v1/admin/application-credentials \
  -H 'Content-Type: application/json' \
  -d '{"appId":"partner-crm","keyId":"primary"}'
```

响应示例（**secret 仅此一次明文返回**）：

```json
{
  "credential": {
    "appId": "partner-crm", "keyId": "primary",
    "keyPrefix": "sk-live-8", "status": "ACTIVE"
  },
  "plaintext": "sk-live-8f3a2c91d4e7b605"
}
```

> 立即把 `appId` / `keyId` / `secret` 交给接入方并安全保存（密钥管理系统 / 环境变量 / Secret Manager）。关闭响应后无法再次取回明文——这是刻意设计，不是缺陷，见 20.5。

### 第四步：接入方调用数据面 API

每个请求携带三个头：

| 头 | 值 |
|---|---|
| `X-Yunxi-App-Id` | `partner-crm` |
| `X-Yunxi-Key-Id` | `primary` |
| `X-Yunxi-Secret` | `sk-live-8f3a2c91d4e7b605` |

示例：

```bash
curl http://localhost:40001/api/mcp/servers \
  -H 'X-Yunxi-App-Id: partner-crm' \
  -H 'X-Yunxi-Key-Id: primary' \
  -H 'X-Yunxi-Secret: sk-live-8f3a2c91d4e7b605'
```

对话接口（OpenAI 协议兼容入口）：

```bash
curl http://localhost:40001/v1/chat/completions \
  -H 'Content-Type: application/json' \
  -H 'X-Yunxi-App-Id: partner-crm' \
  -H 'X-Yunxi-Key-Id: primary' \
  -H 'X-Yunxi-Secret: sk-live-8f3a2c91d4e7b605' \
  -d '{"model":"<agentId>","messages":[{"role":"user","content":"你好"}]}'
```

**Bearer 优先**：若请求同时带 `Authorization: Bearer ...` 与凭证三头，平台按 JWT 验签、不再校验凭证，避免双重验签。两者不要混用。

## 20.3 错误与排查

| 现象 | HTTP | 原因 | 处置 |
|---|---|---|---|
| 凭证无效 / 已撤销 | 401 | secret 不匹配，或凭证状态 REVOKED、已过期、版本栅栏拒绝 | 核对 secret；确认未撤销；如忘记则轮换 |
| 应用未注册 / 停用 | 401 | `appId` 不在注册表，或状态非 ACTIVE | 管理员注册 / 恢复应用 |
| 访问管理面 | 403 | 凭证无 `ROLE_PLATFORM_ADMIN` | 用管理员身份，或改调数据面端点 |
| 租户不匹配 | — | 调用方自报 `X-Tenant-Id` 被忽略 | 租户由注册表决定，勿依赖自报头 |

自检（不消耗凭证、写审计）：

```bash
curl -u admin:<口令> -X POST \
  http://localhost:40001/v1/admin/application-credentials/partner-crm/primary/verify \
  -H 'Content-Type: application/json' -d '{"secret":"sk-live-8f3a2c91d4e7b605"}'
# {"authenticated":true}
```

## 20.4 轮换（不中断）

```bash
curl -u admin:<口令> -X POST \
  http://localhost:40001/v1/admin/application-credentials/partner-crm/primary/rotate
```

响应给出新 `keyId` 和新 `secret`（同样仅一次明文）。旧凭证进入 **GRACE** 状态——**仍能验签**，给接入方留出切换到新密钥的窗口；新凭证为 ACTIVE。切换完成后管理员可提前结束旧密钥宽限期：

```bash
curl -u admin:<口令> -X DELETE \
  http://localhost:40001/v1/admin/application-credentials/partner-crm/primary
```

跨实例生效：写路径把"MySQL 写入 + Redis 版本递增"作为补偿单元，验签前比对版本号，所以轮换 / 撤销在集群内**下一次请求即生效**，不依赖广播最终一致。

## 20.5 secret 忘记 / 泄露怎么办

**不能找回，也不需要找回。** 平台只存 SHA-256 hash，任何接口（包括管理端）都无法还原明文——这是与 GitHub token、云平台 Access Key 一致的标准设计，目的是让数据库泄露不等于全部凭证泄露。

处置方式是**轮换而非找回**：

1. 管理员调 `rotate`，拿到新 `keyId` + 新 `secret`（明文一次）；
2. 把新凭据交给接入方更新配置；旧 secret 在 GRACE 窗口内仍可用，不会中断服务；
3. 接入方确认切换完成后，`DELETE` 撤销旧 `keyId`，结束宽限期。

如果怀疑 secret 泄露（而非单纯丢失），轮换后**立即** `DELETE` 旧 keyId，不要留 GRACE 窗口。

> 实践建议：创建 / 轮换响应返回时，管理员应立即将 secret 写入团队密钥管理系统，并在工单中记录 `appId` + `keyId` + `keyPrefix`（前缀可用于核对，不是秘密）。WEB 管理界面同样只弹窗展示一次、不缓存、不写入审计详情。

## 20.6 管理端点速查

| 操作 | 方法与路径 |
|---|---|
| 注册 / 列示应用 | `PUT /v1/admin/applications`、`GET /v1/admin/applications` |
| 应用启停 | `PATCH /v1/admin/applications/{appId}/status` |
| 创建凭证 | `POST /v1/admin/application-credentials` |
| 轮换凭证 | `POST /v1/admin/application-credentials/{appId}/{keyId}/rotate` |
| 自检凭证 | `POST /v1/admin/application-credentials/{appId}/{keyId}/verify` |
| 列示凭证（不含明文） | `GET /v1/admin/application-credentials/{appId}` |
| 撤销凭证 | `DELETE /v1/admin/application-credentials/{appId}/{keyId}` |

以上均需平台管理员身份（HTTP Basic 或管理员 JWT）。

## 20.7 Java BFF 示例与断言头

`yunxi-nutritionist-web/java-bff/` 是独立 Spring Boot 工程（默认端口 8081，独立 pom、不进平台 reactor），把 `/api`、`/v1`、`/js` 原样转发到平台并注入应用凭证三头，同时剥离浏览器自带的认证头与伪造凭证头。前端 Vite 开发服务器（主入口 `5180`，`-Web` 或 `npm run dev` 备用 `5173`）把这些路径连同 `/bff` 一起代理到该 BFF，浏览器不直接持有平台凭证。完整运行说明见该目录的 `README.md`。

该示例默认开启终端用户断言：BFF 从 `X-End-User` 头读取终端用户标识（缺省 `demo-user`），按 `appId=...&userId=...&exp=...` 规范串用应用 secret 计算 HMAC-SHA256，签发短期 `X-Yunxi-End-User` 头；关闭断言时只注入凭证三头。业务系统应把真实用户 id 放进 `X-End-User`，并让同一会话的请求携带稳定取值。

会话列表属于第三方应用自己的数据，由该 BFF 的 `GET/POST/DELETE /bff/sessions` 维护，按应用与终端用户隔离。平台流式响应中的 `session` 命名事件给出 canonical `sessionId`，前端据此登记，无需调用平台会话列表接口。启动方式：先启动平台，再导出 `YUNXI_BFF_APP_ID` / `YUNXI_BFF_KEY_ID` / `YUNXI_BFF_SECRET`，然后执行前端目录的 `start-web.ps1` 或 `start-web.sh`；脚本同时拉起 Java BFF 与 Vite，BFF 未就绪即失败退出。前端不再读取 `.env`，凭证只从 BFF 进程环境注入。

### 自报身份观测（机构 / 用户下拉数据来源）

管理端的机构、用户下拉候选来自平台对调用身份的观测：每次 Agent 调用在入口从已验签的 `InvocationContext` 快照一次租户 / 应用 / 机构 / 用户，按 `(tenant, app, org, site, user)` 去重 upsert 到 `yunxi_call_identity`。**匿名调用不观测；落库失败只告警，不中断调用。**

第三方的机构与展示名属于**自报、未验签**信息，与签名的身份断言严格隔离：BFF 从自己的进程配置读取 `YUNXI_BFF_REPORTED_ORG_ID` / `YUNXI_BFF_REPORTED_ORG_NAME` / `YUNXI_BFF_REPORTED_USER_NAME`，按 form-urlencoded 编码后注入 `X-Yunxi-Reported-Org` / `X-Yunxi-Reported-Org-Name` / `X-Yunxi-Reported-User-Name` 三个头（HTTP 头只承载 ASCII，中文展示名须编码，平台入口解码）。浏览器自带的同名头会被 BFF 剥离，无法伪造观测数据。这三个值**不进入** `X-Yunxi-End-User` 签名串，也不参与身份判定、租户隔离、配额桶键或账本归因；验签 org 为空时自报 org 仅作为观测行的机构 ID。

机构层级与权威显示名由管理端「机构目录」维护（`yunxi_org_directory`，按 `parentOrgId` 成树，可设机构性质 `nature` 作展示分组）。候选展示名按「目录权威名 > 第三方自报名 > 原始 ID」叠加并标注来源；toC 产品可不使用机构层，用户直接挂租户。相关管理端点见 API 参考的身份候选与机构目录一节。部署时需执行 `deploy/infra/init/identity-catalog-schema.sql`（docker compose 首次初始化自动挂载为 `08-*`）。

## 20.8 自助申请与审批发证

除管理员手工注册外，第三方应用可经开放 API 自助申请接入，由平台管理员审批确定租户，应用系统再自动领取密钥。管理面 `/v1/admin/**` 权限不变，开放面只含申请与领证两个端点，不含任何管理员能力。

**第一步：应用系统提交申请（匿名）**

```bash
curl -X POST http://localhost:40001/v1/public/application-requests \
  -H 'Content-Type: application/json' \
  -d '{"appId":"partner-crm","displayName":"CRM 接入","contact":"ops@partner.example","purpose":"对话集成"}'
# {"requestId":"req-...","status":"PENDING"}
```

响应只返回申请单号与 `PENDING`，**不含密钥、领取令牌或 tenantId**；请求中的 tenantId 字段不参与身份判定。同一 `appId` 已有 `PENDING` 或 `APPROVED` 申请单时返回 409。

**第二步：管理员审批（指定或新建租户）**

```bash
curl -u admin:<管理员口令> -X POST \
  http://localhost:40001/v1/admin/application-requests/<requestId>/approve \
  -H 'Content-Type: application/json' \
  -d '{"tenantId":"tenant-a"}'
# {"request":{"requestId":"...","status":"APPROVED","tenantId":"tenant-a",...},"claimToken":"..."}
```

租户尚未登记时，可同时传 `newTenantDisplayName` 由管理员在审批中一并创建；可选 `endUserAssertionEnabled` 控制终端用户断言能力。管理员拒绝调用 `POST /v1/admin/application-requests/<requestId>/reject`，申请单进入终态并记录原因。

**第三步：应用系统凭一次性令牌领取密钥**

```bash
curl -X POST http://localhost:40001/v1/public/application-requests/<requestId>/claim \
  -H 'Content-Type: application/json' \
  -d '{"claimToken":"<审批返回的领取令牌>"}'
# {"appId":"partner-crm","keyId":"...","secret":"..."}
```

审批只授予发证资格，凭证在领取时才生成；平台只存 `keyPrefix` + SHA-256 hash，明文 secret 仅此一次返回，应用系统应立即写入自身环境变量或密钥管理系统。领取令牌默认 10 分钟有效（`yunxi.security.claim-token-ttl-minutes` 可配），仅存 hash、单次消费、绑定该申请单；若过期或丢失，在未领证前可由管理员调用 `POST /v1/admin/application-requests/<requestId>/reissue-claim` 重签（旧令牌立即失效），已领证后不可重签，须走既有凭证轮换流程。

**被拒绝后如何再次申请**：无需重启应用，也无需更换申请单 ID 的获取方式。应用系统直接用同一 `appId` 再次调用第一步的申请端点即可创建新申请单；旧 `REJECTED` 记录保留为审计历史。管理端「应用管理 → 自助接入申请」提供待审批列表、批准/拒绝与重签领取令牌操作。

**部署边界**：申请与领证端点匿名可达，须由部署网关实施速率限制；同 `appId` 状态防重、请求字段校验与人工审批共同抑制滥用。租户归属、应用状态与凭证验签的真相源与手工注册路径完全相同。

