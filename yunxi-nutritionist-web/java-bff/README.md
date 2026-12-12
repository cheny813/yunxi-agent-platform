# 云曦营养师 Java BFF（nutritionist-bff）

这是 `yunxi-nutritionist-web` 的**独立 Spring Boot 示例后端**。它有独立的 `pom.xml`，不进入云曦平台的 Maven reactor；可以单独构建、单独运行、单独部署。前端工程只负责页面与同源代理，不持有任何平台凭证。

## 职责边界

- 浏览器只访问同源路径：`/api`、`/v1`、`/js`、`/bff`。
- BFF 剥离浏览器自带的 `Authorization`、`Cookie`、`X-Yunxi-App-Id`、`X-Yunxi-Key-Id`、`X-Yunxi-Secret` 等头，再注入经服务端保管的应用凭证。
- BFF 从 `X-End-User` 读取终端用户标识（缺省 `demo-user`），签发短期 `X-Yunxi-End-User` HMAC-SHA256 断言，使平台能按真实终端用户做配额与会话隔离。
- 会话目录的读写也只按该可信头归属；请求体或查询参数中的 `userId` 不参与身份判定。
- BFF 逐帧透传 SSE，不重组事件、不剥离正文哨兵块。
- BFF 只保存会话目录（id/title/time）；会话历史真相在平台 `AgentStateStore`。
- 平台应用注册表是应用身份、租户归属与凭证状态的真相源；本工程的环境变量只是运行时注入通道，不是第二份凭证库。

## 环境要求

- JDK 17+
- Maven 3.9+（离线可用 `mvn -o`）
- 已启动的云曦平台数据面，默认 `http://localhost:40001`

## 配置

Spring Boot 通过宽松绑定读取环境变量。本工程不读取 `.env`，也不从前端工程继承任何配置。

| 环境变量 | 对应属性 | 默认值 | 说明 |
|---|---|---|---|
| `YUNXI_BFF_APP_ID` | `yunxi.bff.app-id` | 无 | 应用 id，必填 |
| `YUNXI_BFF_KEY_ID` | `yunxi.bff.key-id` | 无 | 凭证 keyId，必填 |
| `YUNXI_BFF_SECRET` | `yunxi.bff.secret` | 无 | 凭证 secret，必填；生产环境由密钥管理系统注入 |
| `YUNXI_BFF_BASE_URL` | `yunxi.bff.base-url` | `http://localhost:40001` | 上游平台地址 |
| `YUNXI_BFF_PORT` | `yunxi.bff.port` / `server.port` | `8081` | 监听端口 |
| `YUNXI_BFF_END_USER_ASSERTION_ENABLED` | `yunxi.bff.end-user-assertion-enabled` | `true` | 是否签发终端用户断言 |
| `YUNXI_BFF_ALLOWED_USER_HEADER` | `yunxi.bff.allowed-user-header` | `X-End-User` | 读取终端用户标识的请求头 |
| `YUNXI_BFF_SESSION_STORE_PATH` | `yunxi.bff.session-store-path` | 空 | 会话目录 JSON 文件；不配置时仅保存在内存 |

`appId` / `keyId` / `secret` 三项缺一即启动失败，不存在 dev Basic 回退，也不会用应用 id 冒充终端用户。

## 本地运行

```bash
# Linux / macOS
export YUNXI_BFF_APP_ID="<appId>"
export YUNXI_BFF_KEY_ID="<keyId>"
export YUNXI_BFF_SECRET="<secret>"
mvn -o spring-boot:run
```

```powershell
# Windows PowerShell
$env:YUNXI_BFF_APP_ID = "<appId>"
$env:YUNXI_BFF_KEY_ID = "<keyId>"
$env:YUNXI_BFF_SECRET = "<secret>"
mvn -o spring-boot:run
```

从仓库根执行时：

```bash
mvn -f yunxi-nutritionist-web/java-bff/pom.xml spring-boot:run
```

若前端使用 `start-web.ps1` / `start-web.sh`，请先在同一终端导出上述三个环境变量，脚本会同时拉起本 BFF 与 Vite。

## 构建与测试

```bash
mvn -o test
mvn -o package
java -jar target/nutritionist-bff-1.0.0.jar
```

测试覆盖：凭证校验、头剥离与断言签发、SSE 透传、会话目录 CRUD 与 JSON 持久化。

## HTTP 端点

| 路径 | 说明 |
|---|---|
| `/api/conversations` | 同步对话，代理到平台 |
| `/api/conversations/stream` | SSE 流式对话，透传 `session` / `agent-event` / `error` / `a2ui-message` / `macro-dsl` |
| `/v1/chat/completions` | OpenAI 兼容轻量入口代理 |
| `/js/**` | 平台 JS 资源代理 |
| `GET /bff/sessions?userId=<id>` | 列示会话目录 |
| `POST /bff/sessions` | 新建或更新会话目录 |
| `DELETE /bff/sessions/{id}?userId=<id>` | 删除会话目录项 |

## 生产部署注意

- 用密钥管理系统注入 `YUNXI_BFF_SECRET`，不要写入镜像、源码、前端 `.env` 或日志。
- 前端 `dist/` 由静态服务器或 CDN 托管，同源网关把 `/api`、`/v1`、`/js`、`/bff` 路由到本 BFF；本 BFF 不托管静态页面。
- 凭证轮换在平台管理面完成后，更新 BFF 环境变量并重启进程；平台保留 GRACE 窗口给旧凭证，切换完成后可结束旧密钥。
- 浏览器自带的 `X-End-User` 只用于寻址终端用户，不用于证明应用身份；应用身份始终由服务端凭证三头证明。
