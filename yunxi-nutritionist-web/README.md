# 云曦营养师前端（agent-nutritionist-web）

机构级 AI 营养管家网页应用，是云曦营养师（旗舰产品）的独立前端工程。
后端由 `yunxi-agent-platform` 的 `yunxi-runtime` 提供 Agent 编排与营养评分能力，
底层营养工具来自 `yunxi-mcp-servers/mcp-nutrition`。

## 与后端的边界

- 本仓库只包含**用户交互入口**（页面 + 前端 SDK 透传层）与第三方应用自己的**服务端 BFF**。
- AI 能力、systemPrompt、工具定义、API Key 全部在平台侧；浏览器不持有平台凭证：
  - 页面配置：`GET /v1/agent/config?pageType=nutritionist`（`yunxi-runtime` 的 `OpenAIProxyController`）
  - **主流程对话**：`POST /api/conversations/chat/stream`（`ChatController`，经统一执行引擎，
    含记忆、意图识别、评分与结构化输出），由公共层 `window.yunxiChat` 封装
  - 轻量问答：`POST /v1/chat/completions`（`OpenAIProxyController`，裸 LLM 透传，**无评分能力**），
    仅用于侧边栏即时问答与自动填表
- dev/prod 统一由 `server/bff.js` 提供同源入口：浏览器只访问本服务，`/api`、`/v1`、`/js`
  由 BFF 注入应用凭证后转发到平台（默认 `localhost:40001`），剥离浏览器自带的认证头；
  SSE 响应禁用缓冲，保证流式输出逐块转发。`server/bff.js` 同时托管生产 `dist/` 静态产物。

## 页面

- `index.html` —— 产品首页（Hero + 核心能力 + 应用场景 + 工作流程 + CTA），
  通过 `PageAgentSDK.init()` 接入页面级 Agent 能力
- `pages/recipe-make.html` —— 智能配餐工作台（左栏目标表单 + 右栏 AI 助手）：
  - **主流程**（方案生成）走 `yunxiChat({ mode: 'stream' })` → `/api/conversations/chat/stream`，
    具备记忆、意图识别与评分能力；Agent 启用任务清单时，生成过程会实时渲染步骤进度（见下）
  - **侧边栏**（即时问答 / 自动填表）走 `/v1/chat/completions` 轻量透传

> 已剔除：定价/方案页、客户案例/数据背书（无真实数据，不杜撰）。

### 多页站托管契约

本工程是**多页站**（没有客户端路由）：每个页面是独立 HTML，站内跳转一律用**根绝对路径**
（`/index.html`、`/pages/recipe-make.html`、`/index.html#scenes`），不写相对路径。

服务端只分发真实存在的文件：已知页面返回 200，未知路径返回 404，**不做"未知路径回退首页"**。
若回退首页，错误的基路径会被静默"首页化"，页面内的相对链接再按当前路径逐级叠加目录，
表现为导航点击后跳到多级错误路径。dev 与 prod 遵守同一契约（dev 由 Vite `appType: 'mpa'` 表达，
prod 由 BFF 静态托管实现），契约由 `npm test` 的多页托管契约用例锁定。

## 任务清单展示

后端 Agent 若启用任务清单（`plan.taskList: true`），执行过程中 `todo_write` 工具的结果经
`agent-event`（`TOOL_RESULT_TEXT_DELTA`）透出，页面右上角实时渲染任务卡片（待办 / 进行中 / 已完成 + x/y 进度）。

- 渲染容器：`#todo-panel`（位于 `#result-area` **之外**，避免被方案内容的 `innerHTML` 覆盖）
- 事件接入：`yunxiChat({ onTodo: (todos, meta) => renderTodoCard(todos) })`（`meta` 含 `toolCallId` / `revision`）
- 事件为**全量透出**，页面整体替换渲染，不做增量合并

启用与事件契约见平台文档
[06. 配置参考](../docs/guide/06-configuration.md#任务清单todolist配置) 与
[09. API 参考](../docs/guide/09-api-reference.md#任务清单透出机制)。

## 公共前端 SDK 层（重要）

本工程**不拷贝**任何前端 SDK 透传层。它们来自平台仓的公共层
`yunxi-agent-platform/agent-web-sdk`（单一源，所有 `agent-*-web` 产品共享）：

- `src/entry.js` 通过 Vite alias `@web-sdk`（`vite.config.js`）import 公共层源码，
  dev/build 均指向同一份源文件，避免多产品各自漂移：
  - `page-agent-sdk.js` → `window.PageAgentSDK`（页面级 Agent 能力，用于首页）
  - `yunxi-chat.js` → `window.yunxiChat`（对话客户端，用于配餐工作台主流程）
- 调整透传层逻辑时，**只改 `agent-web-sdk/src/` 对应文件一处**，勿在本工程内新增副本。

## 本地开发

前置：先启动 `yunxi-agent-platform`（yunxi-runtime，默认端口 40001）。

```bash
npm install
npm run dev          # BFF + Vite middleware，http://localhost:5173
```

也可使用模块启动脚本：Windows 执行 `powershell -File .\start-web.ps1`（后台运行，日志写入 `logs/nutritionist-web/`）；Linux / macOS 执行 `./start-web.sh`（前台运行，日志同时写入 `logs/nutritionist-web/dev.log`）。两脚本不含任何凭证：凭证与上游配置统一从模块根 `.env`（模板见 `.env.example`，随版本库提交）或环境变量读取，`start-web.ps1` 支持 `-Port`，`start-web.sh` 支持首个位置参数，默认均为 `5173`。两脚本启动前都会检查端口：仅停止可识别为本仓营养师前端的占用进程，否则报错退出。

`npm run dev` 启动的是 BFF，而不是裸 Vite：dev 用 Vite middleware 转译前端源码，
API 仍走 BFF 注入凭证链路，与生产行为一致。未配置应用凭证时 dev 回退到平台用户 Basic
（仅本地演示，见下文）；配置应用凭证后走真实第三方 M2M 身份。

如需指定后端端口或完整上游地址：

```bash
BACKEND_PORT=40001 npm run dev
YUNXI_BACKEND_URL=http://127.0.0.1:40001 npm run dev
```

## 第三方应用接入（真实 M2M 形态）

本工程同时是**第三方应用接入的参考实现**：`server/bff.js` 是第三方应用自己的服务端持密方，
以应用凭证三头（`X-Yunxi-App-Id` / `X-Yunxi-Key-Id` / `X-Yunxi-Secret`）调用平台数据面 API。
浏览器只访问同源 BFF，凭证不下发浏览器；BFF 会剥离客户端自带的 `Authorization` / `Cookie`
与三个应用凭证头，防止伪装。凭证身份的归属租户由平台应用注册表决定（不接受自报），
管理面（`/v1/admin/**`）对应用凭证一律 403。

接入步骤（完整说明见平台文档 [20. 第三方应用接入](../docs/guide/20-third-party-integration.md)）：

1. **打开管理控制台**：`yunxi-admin-web` 启动后访问 `http://localhost:5174/admin/`
   （启动方式见 `yunxi-admin-web/README.md`）。首次访问需管理员登录
   （HTTP Basic 用户名 / 口令，开发默认 `admin` / `yunxi-dev-pass`），登录态仅保存在
   浏览器内存，刷新页面需重新登录。

2. **在「应用管理」页注册应用**（归属租户须为已激活租户）：点「注册应用」，
   填 App ID（`yunxi-nutritionist-web`）、租户 ID 与选填显示名。等价命令：

   ```bash
   curl -u admin:<管理员口令> -X PUT http://localhost:40001/v1/admin/applications \
     -H 'Content-Type: application/json' \
     -d '{"appId":"yunxi-nutritionist-web","tenantId":"<归属租户>"}'
   ```

3. **在该应用行的「凭证管理」页创建凭证**：点「创建凭证」填 Key ID（如 `primary`）；
   明文 secret 仅弹窗展示一次，复制保存后点「我已保存」（遗忘只能轮换、无法找回）。
   同页可执行轮换（旧密钥进入 GRACE 宽限期仍可用）与撤销（立即失效）。等价命令：

   ```bash
   curl -u admin:<管理员口令> -X POST http://localhost:40001/v1/admin/application-credentials \
     -H 'Content-Type: application/json' \
     -d '{"appId":"yunxi-nutritionist-web","keyId":"primary"}'
   ```

4. **把凭证写入服务端配置并启动**：

   本仓 `.env` 随版本库提交（开发期凭证与上游配置），需要变更时直接改 `.env`；
   生产部署在部署环境注入 `YUNXI_APP_ID` / `YUNXI_APP_KEY_ID` / `YUNXI_APP_SECRET`
   环境变量覆盖（优先级高于 `.env`）。取值优先级为「环境变量 > `.env` > 内置默认值」，解析
   逻辑统一在 `server/config.js`。dev 模式缺省三头时回退平台用户 Basic（仅本地演示），
   `npm start` 缺三头会 fail-fast。

   ```bash
   # Windows（PowerShell）
   .\start-web.ps1

   # Linux / macOS
   ./start-web.sh
   ```

   直接运行 npm 脚本时仍可显式传环境变量：

   ```bash
   YUNXI_APP_ID=<appId> YUNXI_APP_KEY_ID=<keyId> YUNXI_APP_SECRET=<secret> npm run dev
   ```

dev 未配置凭证三头时回退注入平台用户 HTTP Basic（`YUNXI_UI_USER` / `YUNXI_UI_PASSWORD`，
默认 `admin` / `yunxi-dev-pass`），仅供本地零配置演示；生产模式（`npm start`）缺少凭证会
fail-fast。凭证轮换在平台控制面完成后，更新 `.env` 或部署环境变量并重启 BFF；
BFF 日志只记录方法、路径与状态码，不记录凭证。

## 构建

```bash
npm run build        # 输出到 dist/（公共 SDK 已打包进 assets/entry-*.js）
npm start            # BFF 托管 dist/ 并注入平台凭证，需先配置 YUNXI_APP_* 三头
npm test             # BFF 契约用例：凭证注入 / 伪造头剥离 / prod fail-fast / 路径穿越 / 多页托管契约（页面 200、未知路径 404）
```

`npm run preview` 等价于 `npm run build && npm start`。BFF 的公开面只有 `/api`、`/v1`、`/js`
与静态产物；它不实现 Agent 编排、不做租户裁决，也不保存任何平台状态。

## 关键约束（AI 验证点）

- 前端不得硬编码 systemPrompt / 工具定义 —— 必须从 `/v1/agent/config` 获取。
- 首页 `index.html` 必须调用 `PageAgentSDK.init({ apiBase: window.location.origin, pageType: 'nutritionist', ... })`。
- `recipe-make.html` 的方案生成**必须走 `yunxiChat`**（`/api/conversations/chat/stream`），
  不得改用 `/v1/chat/completions` —— 后者是裸 LLM 透传，无记忆、意图与评分能力。
- 营养评分数据须来自后端 `mcp-nutrition`，前端不伪造数值。
- 公共 SDK 透传层只存在于 `agent-web-sdk/`，本工程通过 alias 引用，不得另存副本。
