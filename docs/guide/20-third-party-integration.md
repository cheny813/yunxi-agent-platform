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

浏览器应用不持有平台凭证。第三方应用应把 `appId` / `keyId` / `secret` 放在自己的服务端 BFF：浏览器只访问同源 BFF，BFF 从环境变量读取凭证，注入三个请求头后转发数据面 API，并剥离浏览器自带的 `Authorization` / `Cookie` 与伪造凭证头。生产环境缺少凭证时 BFF 应启动失败，避免静默退回弱身份。

`yunxi-nutritionist-web/server/bff.js` 是参考实现：dev 用 Vite middleware 转译前端源码，`npm start` 托管 `dist/`；两种形态共用同一 BFF 转发链。dev 未配置应用凭证时回退 Basic 演示凭据，仅供本地零配置体验，不代表生产形态。本仓示例的 `start-web.ps1` / `start-web.sh` 顶部内置 `YUNXI_APP_ID` / `YUNXI_APP_KEY_ID` / `YUNXI_APP_SECRET` 占位配置（`YUNXI_APP_SECRET` 默认 `REPLACE_WITH_YUNXI_APP_SECRET`）：替换占位符后脚本把凭证注入 BFF 进程，替换前保持 dev Basic 回退、生产 fail-fast。该做法仅用于本地示例，真实凭证应走受控密钥注入。直接运行 npm 脚本时仍可显式传环境变量：

```bash
YUNXI_APP_ID=<appId> YUNXI_APP_KEY_ID=<keyId> YUNXI_APP_SECRET=<secret> npm run dev
```

本仓管理控制台的 Vite 代理只转发浏览器提交的 `Authorization`，不持有平台凭证；它与第三方应用的 BFF 是两套不同职责。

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
