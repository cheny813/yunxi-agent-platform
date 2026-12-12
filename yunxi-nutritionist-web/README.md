# 云曦营养师前端（yunxi-nutritionist-web）

机构级 AI 营养管家网页应用。本目录只放 Vite 前端；示例后端是同目录下的独立 Spring Boot 工程 `java-bff/`（独立 pom，不进入平台 Maven reactor）。Agent 编排与营养评分能力来自云曦平台。

## 组成与边界

- **前端**：`index.html` / `pages/recipe-make.html`，Vite 开发服务器默认 `http://localhost:5173`；浏览器只访问页面与同源代理路径，不读取任何凭证环境变量。仓库不再提供 `.env` / `.env.example`。
- **Java BFF**：`java-bff/` 是独立 Spring Boot 工程，默认 `http://localhost:8081`。它把 `/api`、`/v1`、`/js` 原样转发到平台（默认 `http://localhost:40001`），从自身进程环境读取应用凭证并注入 `X-Yunxi-App-Id` / `X-Yunxi-Key-Id` / `X-Yunxi-Secret`（M2M 身份），三项缺一即启动失败。它还从 `X-End-User` 读取终端用户、按平台规范串签发短期 `X-Yunxi-End-User` 断言（HMAC-SHA256），剥离浏览器自带的认证头与伪造凭证头，SSE 逐帧透传。独立运行说明见 [`java-bff/README.md`](java-bff/README.md)。
- **平台管理面**：`yunxi-admin-web`（Vue 应用）用于登记租户、注册应用、创建与轮换凭证。平台应用注册表是凭证身份与租户归属的真相源，BFF 环境变量只是运行时注入通道。

对话主流程：`window.yunxiChat` → `/api/conversations`（同步）或 `/api/conversations/stream`（SSE），经 Java BFF 转发到平台。侧栏即时问答与自动填表走 `/v1/chat/completions` 轻量透传，不具备评分与记忆能力。

## 页面

- `index.html` —— 产品首页（Hero + 核心能力 + 应用场景 + 工作流程 + CTA），通过 `PageAgentSDK.init()` 接入页面级 Agent 能力
- `pages/recipe-make.html` —— 智能配餐工作台：左侧会话列表 + 目标表单 + 右侧 AI 助手
  - **主流程**（方案生成）走 `yunxiChat({ mode: 'stream' })` → `/api/conversations/stream`
  - **侧栏**（即时问答 / 自动填表）走 `/v1/chat/completions` 轻量透传
  - **任务清单 / A2UI / 报表**由 SDK 的 `onTodo` / `onA2ui` / `onMacroDsl` 回调渲染在结果区之外的独立面板

> 已剔除：定价/方案页、客户案例/数据背书（无真实数据，不杜撰）。

### 多页站托管契约

本工程是**多页站**（没有客户端路由）：每个页面是独立 HTML，站内跳转一律用**根绝对路径**
（`/index.html`、`/pages/recipe-make.html`、`/index.html#scenes`），不写相对路径。

服务端只分发真实存在的文件：已知页面返回 200，未知路径返回 404，**不做“未知路径回退首页”**。
dev 与 prod 遵守同一契约。

## 会话列表

会话记录由 **Java BFF 自己维护**，按应用与终端用户隔离；平台只返回 canonical `sessionId`，不提供第三方会话列表 API。BFF 端点：

| 操作 | 方法与路径 | 说明 |
|---|---|---|
| 列示 | `GET /bff/sessions?userId=demo-user` | 返回 `[{ id, title, createdAt, updatedAt }]`，按更新时间倒序 |
| 新建 / 更新 | `POST /bff/sessions`，body `{ sessionId, title, userId }` | 新建返回 201，更新返回 200 |
| 删除 | `DELETE /bff/sessions/{id}?userId=demo-user` | 成功 204，未找到 404 |

配餐页左侧侧栏列出会话，支持切换与删除。切换后调用 `yunxiChat({ sessionId, ... })` 显式携带该编号；首轮由 SDK 生成临时编号，平台流式 `session` 事件返回 canonical `sessionId`，SDK 的 `onSession(sessionId)` 回调把它登记到 BFF 并清理临时记录。`X-End-User` 头决定终端用户，缺省 `demo-user`。BFF 只保存会话目录（id/title/time），会话历史真相仍在平台 `AgentStateStore`。

## 公共前端 SDK 层

本工程**不拷贝**任何前端 SDK 透传层。它们来自平台仓的公共层
`yunxi-agent-platform/agent-web-sdk`（单一源，所有 `agent-*-web` 产品共享）：

- `src/entry.js` 通过 Vite alias `@web-sdk`（`vite.config.js`）import 公共层源码，
  dev/build 均指向同一份源文件，避免多产品各自漂移：
  - `page-agent-sdk.js` → `window.PageAgentSDK`（页面级 Agent 能力，用于首页）
  - `yunxi-chat.js` → `window.yunxiChat`（对话客户端，用于配餐工作台主流程）
- 调整透传层逻辑时，**只改 `agent-web-sdk/src/` 对应文件一处**，勿在本工程内新增副本。

## 本地启动

前置条件：平台已启动（默认 `http://localhost:40001`），本机有 JDK 17+、Maven、Node.js，且应用凭证三头已在平台管理面注册。

**前后端分开启动**（凭证注入收口在后端启动脚本，前端脚本不读任何凭证）：

```powershell
# Windows：脚本顶部已填本仓开发用凭证；自行部署时先替换为控制台签发的三头凭证
powershell -File .\start-bff.ps1              # Java BFF，端口 8081（后台）
powershell -File .\start-web.ps1              # Vite 前端，端口 5173（另开终端，后台）
# 想在当前控制台直接看日志（与 admin-web 同形态，Ctrl+C 停止）：
powershell -File .\start-bff.ps1 -Console
powershell -File .\start-web.ps1 -Console
```

```bash
# Linux / macOS
./start-bff.sh                       # Java BFF，端口 8081
./start-web.sh                       # Vite 前端，端口 5173（另开终端）
```

`start-bff.ps1` / `start-bff.sh` 顶部携带 `YUNXI_BFF_APP_ID` / `YUNXI_BFF_KEY_ID` / `YUNXI_BFF_SECRET` 三个环境变量赋值（本仓开发用值已填；自行部署须替换为管理控制台签发的真实值，空值或残留 `<...>` 占位符即 fail-fast 拒启，勿把凭证写进前端 `.env`）。凭证轮换时必须**同时**替换 keyId 与 secret——明文 secret 与 keyId 成对签发，只换一个会导致后端验签 401。平台不在默认 40001 端口时解开脚本中 `YUNXI_BFF_BASE_URL` 一行。

`start-web.ps1` / `start-web.sh` 只启动 Vite：释放 5173 端口（仅停止可识别为本仓前端的进程），把 `/api` `/v1` `/js` `/bff` 代理到 Java BFF（默认 `http://localhost:8081`）；BFF 未启动时代理路径会失败。默认后台启动，日志写入仓库根 `logs/nutritionist-web/`；`-Console` 前台启动，日志直接输出到控制台（Ctrl+C 停止）。

直接运行 `npm run dev` 等价于 `start-web`（只起前端）。

浏览器打开 `http://localhost:5173/pages/recipe-make.html`。dev 时 Vite 把 `/api`、`/v1`、`/js`、`/bff` 代理到 Java BFF（8081），BFF 再转发到平台。

## 第三方应用接入

本工程是**第三方应用接入的参考实现**：凭证只进 Java BFF，浏览器不持密。凭证身份的归属租户由平台应用注册表决定（不接受自报），管理面（`/v1/admin/**`）对应用凭证一律 403。接入步骤见 [20. 第三方应用接入](../docs/guide/20-third-party-integration.md)：先在 Vue 管理控制台 `yunxi-admin-web`（默认 `http://localhost:5174/admin/`）登记租户、注册应用、创建凭证，再把 `appId` / `keyId` / `secret` 注入 BFF 进程环境。凭证轮换在平台控制面完成后，更新 BFF 环境变量并重启 BFF；BFF 日志不记录凭证。

应用凭证三头之外，Java BFF 默认开启终端用户断言：从 `X-End-User` 读取用户标识，签发短期 `X-Yunxi-End-User`（规范串 + HMAC-SHA256，密钥为应用 secret）。若业务系统已有登录态，把真实用户 id 放进 `X-End-User`；不传时使用 `demo-user`。

## 构建与测试

```bash
npm run build                    # 前端产物输出到 dist/（公共 SDK 已打包进 assets/）
mvn -f java-bff/pom.xml test     # 独立 Spring Boot BFF 测试
```

`npm run preview` 等价于 `npm run build && vite preview`。前端工程本身没有 Node BFF 测试；历史 Node BFF 已删除，避免与 Java BFF 形成双份真相。

## 关键约束

- 方案生成**必须走 `yunxiChat`**（`/api/conversations/stream`），不得改用 `/v1/chat/completions` —— 后者是裸 LLM 透传，无记忆、意图与评分能力。
- 会话列表由 Java BFF 维护，canonical `sessionId` 来自平台流式 `session` 事件与 SDK 的 `onSession` 回调；页面不得自行伪造平台会话状态。
- 前端工程不读取、不保存、不输出任何平台凭证；BFF 缺失凭证必须启动失败。
- 营养评分数据须来自后端能力，前端不伪造数值。
- 公共 SDK 透传层只存在于 `agent-web-sdk/`，本工程通过 alias 引用，不得另存副本。
- 任务清单事件为全量替换：见 [06. 配置参考](../docs/guide/06-configuration.md#任务清单todolist配置) 与 [09. API 参考](../docs/guide/09-api-reference.md#任务清单透出机制)。
