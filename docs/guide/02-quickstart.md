# 02. 快速开始

本指南帮助你在 30 分钟内启动并运行 yunxi Agent Platform。

> **完整启动路径速览**（Windows）：① 装 a2ui4j + 克隆主仓（[下载与构建](#下载与构建)）→ ② `docker compose -f deploy/infra/docker-compose.yml up -d` → ③ `.\start-yunxi.ps1`（打包、启动后端 `40001`）与 `yunxi-nutritionist-web\start-web.ps1`（前端 Vite `5180`，不含 Java BFF `8081`）→ ④ 浏览器打开 `http://localhost:5180/pages/recipe-make.html`。
> 脚本会自动注入模型端点 / 管理员口令 / 编码变量；裸跑 `mvn spring-boot:run` 缺这些变量会导致对话 401 或模型调用失败，详见 [启动服务](#启动服务)。

## 你将学到

- 理解 yunxi Agent Platform 与底层框架的关系
- 快速搭建开发环境
- 用统一脚本一键启动后端与前端，并发送第一个请求

## 技术栈关系

### 分层架构理论

**分层与职责**：yunxi 的分层边界、各平面职责与运行时关系见 [04. 架构总览](./04-architecture.md) 与 [05. 模块说明](./05-modules.md)；下方仅列出本平台实际依赖的技术栈层次。

### 本框架的技术栈层次

```
┌─────────────────────────────────────────────────────────────┐
│  基础设施层: Spring Boot / Redis /（可选）MySQL                 │
│  - Web 容器、缓存、数据库                                      │
├─────────────────────────────────────────────────────────────┤
│  模型层: DashScope / OpenAI / OLLAMA (本地)                   │
│  - 大语言模型 API                                             │
├─────────────────────────────────────────────────────────────┤
│  Harness 内置记忆: MEMORY.md + memory_search                  │
│  - 文件系统双层记忆                                            │
└─────────────────────────────────────────────────────────────┘
```

**关键理解**：
- yunxi Agent Platform 构建在 AgentScope-Java 之上，基线版本为 2.1.0-beta2：A2A 已适配协议 1.0（SDK 1.5.1.Final），MCP SDK 2.0 已重新编译通过；beta2 移除旧 AgentScope Service 控制面后平台不再提供 aistio 集成；Durable 持久执行层已接入，默认关闭，可按租户灰度切换
- 你编写的业务 Agent 最终由 yunxi 的 ChatAppService 编排执行
- 你不需要直接调用 AgentScope-Java 的 API，而是通过 yunxi 的领域模型和 SPI 机制扩展

---

## 环境准备

### 系统要求

- **JDK**: 21（不支持低于 21）
- **Maven**: 3.8 或更高版本
- **Docker Desktop**：用于一键启动数据库、缓存、向量库等基础设施（推荐）
- **数据库（可选）**: 仅当运行 `mcp-nutrition` MCP 服务时需要 MySQL 8.0+（平台运行时数据走 Redis，无需数据库）
- **缓存**: Redis 6.0+
- **向量数据库**: Milvus Standalone v2.3.3（知识库/语义检索）
- **操作系统**: Windows / Linux / macOS

### 为什么需要这些组件

| 组件 | 作用 | 替代方案 |
|------|------|----------|
| JDK 21 | Java 运行环境 | 不支持低于 21 |
| Maven | 项目构建 | Gradle |
| MySQL | 数据持久化 | PostgreSQL |
| Redis | 缓存、会话 | 内存模式（开发） |
| Milvus | 向量检索（知识库/语义匹配） | Qdrant |
| Ollama | 本地向量嵌入模型 | 云端 Embedding API |

### 一键启动基础设施

基础设施编排位于 `deploy/infra/docker-compose.yml`，一键拉起所有依赖服务。在 Windows PowerShell 中执行：

```powershell
# 进入项目根目录
cd yunxi-agent-platform

# 启动所有基础设施（MySQL + Redis + etcd + MinIO + Milvus + Nacos + OTel Collector + Jaeger + Attu，共 9 个）
docker compose -f deploy/infra/docker-compose.yml up -d

# 确认所有容器就绪
docker compose -f deploy/infra/docker-compose.yml ps
```

启动的容器清单（共 9 个）：

| 容器名 | 镜像 | 端口 | 说明 |
|--------|------|------|------|
| yunxi-mysql | mysql:8.0 | 3306 | 主数据库 |
| yunxi-redis | redis:7-alpine | 6379 | 缓存与分布式状态 |
| yunxi-milvus | milvusdb/milvus:v2.3.3 | 19530 | 向量数据库 |
| yunxi-milvus-etcd | quay.io/coreos/etcd:v3.5.5 | 2379（内部） | Milvus 元数据协调 |
| yunxi-milvus-minio | minio/minio | 9000 | Milvus 对象存储 |
| yunxi-nacos | nacos/nacos-server:v3.2.4 | 8848 / 8080 / 9848 | MCP 注册中心 + 配置热更新 + AI Registry |
| yunxi-otel-collector | otel/opentelemetry-collector-contrib | 4318 | 链路追踪接收器 |
| yunxi-jaeger | jaegertracing/all-in-one | 16686（WebUI）/ 4317（gRPC） | 链路追踪可视化 |
| yunxi-attu | zilliz/attu:v2.3.3 | 8000 | Milvus Web 管理界面 |

首次启动约 30-60 秒。Ollama 向量嵌入需在宿主机单独安装：

```powershell
# 安装 Ollama 并拉取嵌入模型
ollama pull bge-m3
```

关闭所有服务：

```powershell
docker compose -f deploy/infra/docker-compose.yml down          # 停止但保留数据
docker compose -f deploy/infra/docker-compose.yml down -v       # 停止并清除所有数据（彻底重置）
```

> **`docker compose up -d` 不含 MCP 服务**：它们来自配套项目 [`yunxi-mcp-servers`](https://gitcode.com/chenyao813/yunxi-mcp-servers)，是独立 Java 进程。平台在 `yunxi-config/src/main/resources/config/mcp.yml` 按名声明，当前仅声明两个且均默认关闭：`nutrition-mcp`（端口 40602）与 `text2sql-mcp`（端口 40110）。需要对应工具时，先按 [yunxi-mcp-servers 仓库说明](https://gitcode.com/chenyao813/yunxi-mcp-servers) 拉起 Java 进程，再把该条目改为 `enabled: true`（详见 [仓库 README · MCP 服务（可选）](../../README.md)）；不启用时平台正常启动，仅相关工具不可用。
>
> **关闭这些服务**：MCP 为独立 Java 进程，按需停止对应进程即可。详见 [仓库 README · MCP 服务（可选）](../../README.md)。

### 检查环境

```bash
# 检查 JDK
java -version

# 检查 Maven
mvn -version

# 检查 Docker 容器状态
docker compose ps
```

---

## 下载与构建

### 1. 克隆项目

```bash
# 1) a2ui4j：构建必需（io.a2ui4j:*:1.0.0-SNAPSHOT 不在任何公共 Maven 仓库，
#    yunxi-app 经 yunxi-a2ui 传递依赖它；不先装则 yunxi-a2ui 模块依赖解析失败）
git clone https://gitcode.com/chenyao813/a2ui4j.git
cd a2ui4j && mvn clean install -DskipTests && cd ..

# 2) yunxi 主仓库
git clone https://gitcode.com/chenyao813/yunxi-agent-platform.git
cd yunxi-agent-platform
```

### 2. 编译项目

```bash
# 编译所有模块（前置：上一步已 install a2ui4j 到本地仓库）
mvn clean install -DskipTests
```

编译完成后，各模块的 jar 包会生成在 `target/` 目录下。

**编译过程说明**：
```
源代码 → 编译 → 测试 → 打包 → 安装到本地仓库
   ↓       ↓      ↓      ↓          ↓
 .java   .class  JUnit  .jar    ~/.m2/repository
```

---

## 配置环境

### 1. 设置环境变量

> **用启动脚本时只需配置模型密钥（可选）**：`start-yunxi.ps1` 会在进程内自动注入模型兼容端点
> （`OPENAI_BASE_URL` / `OPENAI_API_KEY`）、管理员初始口令种子（`YUNXI_SECURITY_USER_PASSWORD=yunxi-dev-pass`，
> 首启播种进数据库；库中已有凭证后该配置不再参与认证）及 UTF-8 编码变量，**不读取**系统/用户作用域中
> 残留的旧值（避免旧口令导致前后端口令不一致 401）。
> 因此下面除 `DASHSCOPE_API_KEY` 外的变量，仅在你**不用脚本、手动 `mvn spring-boot:run`** 时才需要自己设置。
> 密钥可经脚本参数 `-DashscopeKey "sk-..."` 传入（进程内、不落地），或在仓库根创建 `local-dev-secrets.ps1`
> （gitignored，不入库）写入 `$DevDashscopeKey = '<your-dashscope-api-key>'`——`start-yunxi.ps1` 与
> `scripts/run-tests.ps1` 都以该文件为密钥单一来源；两者均缺失时脚本拒绝启动并给出创建指引。

```powershell
# 模型密钥：仅在手动 spring-boot:run 时需要自己设置（用启动脚本时见上面的两种脚本级填法；
# 缺失时脚本拒绝启动——判定护栏密钥无合法降级场景，缺 key 后端必然启动失败）
$env:DASHSCOPE_API_KEY = "sk-你的真实Key"

# 以下变量仅在手动 spring-boot:run 时需要（脚本会自行注入）：
# $env:OPENAI_BASE_URL = "https://dashscope.aliyuncs.com/compatible-mode/v1"
# $env:OPENAI_API_KEY = $env:DASHSCOPE_API_KEY
# $env:YUNXI_SECURITY_USER_PASSWORD = "yunxi-dev-pass"   # 管理员初始口令（首启播种种子；BFF 未配应用凭证时回退同一口令）

# Redis（docker compose 已按 redis.yml 默认值拉起，无需改）
# $env:REDIS_HOST = "localhost"; $env:REDIS_PORT = 6379; $env:REDIS_PASSWORD = "redispass"

# 可选：向量数据库（Milvus）与嵌入模型（启用知识库/RAG 时）
# $env:MILVUS_HOST = "localhost"; $env:MILVUS_PORT = 19530
# $env:EMBEDDING_PROVIDER = "ollama"
# $env:OLLAMA_BASE_URL = "http://localhost:11434"; $env:OLLAMA_EMBEDDING_MODEL = "bge-m3"
```

**为什么使用环境变量**：敏感信息不写入代码、不同环境不同配置、便于容器化部署。
Redis 连接参数以 `yunxi-config/src/main/resources/config/redis.yml` 为唯一权威来源，其他文件不重复声明。

### 2. 初始化数据库（仅可选 MCP 服务需要）

> **yunxi 平台默认连接 MySQL**：ConfigCenter 的唯一真相源在 MySQL（`yunxi.config.backend=mysql`，库 `yunxi_agent_platform`）；会话状态、跨实例锁等运行时数据走 Redis（`yunxi-config/src/main/resources/config/redis.yml` 以 `spring.data.redis` 前缀配置）。轨迹由平台采集桥写入 `TraceStore` 的 JDBC 实现（平台共享数据库的 `yunxi_trace` 表，由 `deploy/infra/init/trace-schema.sql` 初始化，standalone 与 cluster 同一实现），管理端经 `/v1/admin/traces` 查询，见 [14. 可观测](./14-observability.md)。
> `deploy/infra` 编排中的 MySQL 容器同时服务于平台 ConfigCenter（库 `yunxi_agent_platform`）与**可选的** `mcp-nutrition` MCP 服务（配套项目 `yunxi-mcp-servers` 的独立 Java 进程，库 `yunxi_nutrition`）。

- **平台必需**：MySQL 容器须就绪，`yunxi_agent_platform` 库与 ConfigCenter 表由 `deploy/infra/init/config-center-schema.sql` 初始化；数据库不可达时应用启动 fail-fast。
- **仅当启用 mcp-nutrition 时**：准备 `deploy/infra/init/nutrition-schema.sql`（建 `yunxi_nutrition` 库及菜品 / 食材 / 营养素表，服务于可选的独立 MCP 进程）；MySQL 容器已在 `docker compose up -d` 时自动挂载该脚本完成初始化。
- **不运行 mcp-nutrition 时**：忽略营养库脚本即可，平台仍依赖 ConfigCenter 的 MySQL 库。

---

## 启动服务

yunxi Agent Platform 已整合为单体服务（yunxi-app，端口 40001）。**Windows 请用统一启动脚本**——它会先把模型兼容端点 / dev 口令 / 编码变量注入进程，再打包、启动并轮询健康检查；裸跑 `mvn spring-boot:run` 因缺这些变量会出现「后端起来了但对话 401 / 模型调用失败」。

### 方式一：统一启动脚本（Windows PowerShell，推荐）

```powershell
# 首次启动：自动 mvn 打包安装 → 启动后端（后台模式）→ 轮询 /actuator/health
.\start-yunxi.ps1

# 常用参数（可组合）：
.\start-yunxi.ps1 -Fast                       # 已打包过则跳过 mvn 打包，直接启动
.\start-yunxi.ps1 -Web                        # 后端就绪后一并拉起前端 dev server（备用入口 http://localhost:5173）
.\start-yunxi.ps1 -Console                    # 前台启动，日志直出控制台（Ctrl+C 停止）
.\start-yunxi.ps1 -Port 8080                  # 自定义后端端口
.\start-yunxi.ps1 -DashscopeKey "sk-你的Key"  # 临时传入模型密钥（进程内，不落地）
```

> 不想每次传参：在仓库根创建 `local-dev-secrets.ps1`（gitignored，不入库），写入 `$DevDashscopeKey = '<your-dashscope-api-key>'`，此后 `.\start-yunxi.ps1` 与 `scripts/run-tests.ps1` 都自动读取它。

脚本行为要点：
- 启动前**强制释放目标端口**（含前端 5173，`-Web` 时），避免旧实例占用导致 vite 静默跳到相邻端口；
- 后台模式日志写入 `tmp/app<Port>.log`（默认 `tmp/app40001.log`），实时跟踪：`Get-Content -Encoding UTF8 -Wait -Tail 50 tmp/app40001.log`；
- 启动完成打印后端地址与管理员口令（默认 dev 口令 `yunxi-dev-pass` 仅作首启播种种子，写入数据库后可在管理控制台「账号安全」页修改；忘记口令时设 `YUNXI_SECURITY_RESET_ADMIN_CREDENTIAL=true` 重启覆盖库中凭证）；
- 停止后端：`Get-NetTCPConnection -LocalPort 40001 | ForEach-Object { Stop-Process -Id $_.OwningProcess -Force }`。

**本地端口分工（默认）**：

| 端口 | 进程 | 启动入口 | 说明 |
|------|------|----------|------|
| `40001` | `yunxi-app` 平台后端 | `.\start-yunxi.ps1`（`-Port` 可改） | 四协议 / 管理 API / `/actuator/health` |
| `5180` | 营养师前端 Vite（主入口） | `yunxi-nutritionist-web\start-web.ps1` / `start-web.sh`（`--strictPort`） | 智能配餐工作台 `http://localhost:5180/pages/recipe-make.html`（落地页 `http://localhost:5180/`）；仅页面与模块转译，`/api` `/v1` `/js` `/bff` 代理到 `8081` |
| `8081` | 营养师 Java BFF | `yunxi-nutritionist-web\start-bff.ps1` / `start-bff.sh` | 注入应用凭证、签发终端用户断言、转发到 `40001`；`YUNXI_BFF_PORT` 可改 |
| `5174` | 管理控制台 Vite | `yunxi-admin-web\start-web.ps1` / `start-web.sh` | `http://localhost:5174/admin/`；`/v1` `/api` `/actuator` 代理到 `40001` |

> 营养师前端统一以 `5180` 为主入口；`start-yunxi.ps1 -Web` 或 `npm run dev` 可用 Vite 默认端口 `5173` 拉起同一前端作备用入口，两者不是两个服务。浏览器始终访问 Vite 端口，请求经其代理到 Java BFF（8081），再由 BFF 转发到平台后端（40001）。`-Web` 不会启动 BFF，未单独启动 BFF 时页面能打开但代理路径会失败。管理控制台固定 5174，与前端不共用端口。

### 方式二：手动 Maven 启动（Linux / macOS / 不依赖脚本时）

```bash
# 先自行注入环境变量（见「配置环境 · 设置环境变量」），再启动：
mvn clean install -DskipTests          # 或 mvn -pl yunxi-app -am install -DskipTests
mvn spring-boot:run -pl yunxi-app      # 默认端口 40001；自定义加 -Dspring-boot.run.arguments=--server.port=8080
```

> Linux/macOS 下若需一并起前端，进入 `yunxi-nutritionist-web` 目录执行 `npm install && npm run dev`（见下节）。

### 体验前端（yunxi-nutritionist-web，可选）

前端是 **独立 Vite 工程 + 独立 Java BFF**（后端 JAR 不含页面），对应平台侧 `resident-nutrition-assistant` Agent。端口取决于启动入口：

1. **单独启动（推荐，主入口）**：
   ```powershell
   # 1) 先启动 Java BFF（端口 8081，需配置应用凭证，详见 yunxi-nutritionist-web/start-bff.ps1）
   cd yunxi-nutritionist-web
   powershell -File .\start-bff.ps1

   # 2) 再启动 Vite（端口 5180，固定 strictPort）
   powershell -File .\start-web.ps1
   ```
   浏览器打开 `http://localhost:5180/pages/recipe-make.html`。
2. **随后端一并拉起 Vite（备用入口，Windows）**：`.\start-yunxi.ps1 -Web` —— 自动 `npm install` 并在默认 `5173` 启动 Vite；**不会启动 Java BFF**。

**前置条件**：浏览器只访问 Vite 端口（主入口 `5180`，备用入口 `5173`），由 Vite 将 `/api` `/v1` `/js` `/bff` 代理到 Java BFF（默认 `localhost:8081`），BFF 注入应用凭证后转发到平台后端（默认 `localhost:40001`），**后端与 BFF 必须先启动**；凭证不下发浏览器。BFF 缺少 `YUNXI_BFF_APP_ID` / `YUNXI_BFF_KEY_ID` / `YUNXI_BFF_SECRET` 时直接启动失败，不存在 dev Basic 回退。可用 `YUNXI_BFF_BASE_URL` 覆盖上游后端地址。用 `http`（不是 `https`）访问 `http://localhost:5180/pages/recipe-make.html`；未启动 `-Web` 或 `npm run dev` 时 5173 连不上是预期，不是后端故障。详见 [`yunxi-nutritionist-web/README.md`](../../yunxi-nutritionist-web/README.md)。

---

## 验证启动

### 1. 健康检查

```powershell
# 脚本启动完成时已自动轮询过；手动验证用 curl.exe（Windows 下 curl 是 Invoke-WebRequest 别名）
curl.exe -u admin:yunxi-dev-pass http://localhost:40001/actuator/health
# 期望 {"status":"UP"}
```

### 2. 查看指标

```powershell
curl.exe -u admin:yunxi-dev-pass http://localhost:40001/actuator/prometheus
```

---

## 第一个请求

### 通过 Web API 发送消息

> **Windows 必读**：PowerShell 会把 `-d '{...}'` 中开头的 `{` 当脚本块解析并剥离，导致服务端报 400 `JSON parse error`；且 `curl` 是 `Invoke-WebRequest` 的别名。因此**一律先把请求体写入文件，再用 `curl.exe -d @文件` 引用**，并带上管理员口令（脚本启动的 dev 口令见启动完成输出，默认 `yunxi-dev-pass`）。该写法在 Linux/macOS 同样有效（续行符改用 `\`）。

```powershell
# 先把请求体写入文件（here-string 原样写入，不受花括号影响）
@'
{"protocol":"web","agentId":"example-assistant","userId":"u-001","sessionId":"s-001","text":"你好"}
'@ | Set-Content -Encoding utf8 request.json

# 同步模式：POST /api/conversations，一次性返回完整回复
curl.exe -X POST http://localhost:40001/api/conversations `
  -H "Content-Type: application/json" -u admin:yunxi-dev-pass -d @request.json

# 流式模式（SSE）：POST /api/conversations/stream
curl.exe -N -X POST http://localhost:40001/api/conversations/stream `
  -H "Content-Type: application/json" -H "Accept: text/event-stream" `
  -u admin:yunxi-dev-pass -d @request.json
```

> 请求体为 `ConversationRequest`：`agentId` 与 `text` 为必填字段（`agentId` 可换成 `yunxi-config/src/main/resources/agent-definitions/` 下任一已加载 Agent 的 `identity.agentId`，如 `example-assistant` / `resident-nutrition-assistant`）；`userId` / `sessionId` 建议填写以打通身份与多轮会话；`protocol` 默认 `web`。同步用 `/api/conversations`，流式用 `/api/conversations/stream`，由端点而非 `mode` 字段决定。若返回 `status:"EXECUTION_ERROR"`，多半是模型密钥无效（见「配置环境」）。四协议完整验证命令见 [仓库 README · 验证四协议](../../README.md#验证四协议逐步)。

### 请求处理流程

```
你的请求
    │
    ▼
┌─────────────────────────────────────────┐
│ yunxi-app (端口 40001)                    │  ← yunxi 统一入口进程
│  web / A2A / AG-UI / Chat Completions：ConversationController + IngressGateway │
│  IM 渠道（钉钉/企微/飞书/GitHub/GitLab/微信 iLink/ChatUi）：GatewayBootstrap→框架 HarnessGateway │
└─────────────────────────────────────────┘
    │
    ▼  （两条入口路径最终都收敛到框架 HarnessAgent）
┌─────────────────────────────────────────┐
│ HarnessAgent（AgentScope-Java 运行时）     │  ← 协议终结后经 AgentConfigurer 装配的推理型 Agent
│  · AgentScope-Java 负责 LLM 交互与工具调用  │
│  · MCP 工具经框架 McpClientBuilder 注册进 Toolkit（如 mcp-nutrition 端口 40602） │
└─────────────────────────────────────────┘
```

**关键点**：
- 你的 Agent 业务逻辑通过 `yunxi-config/src/main/resources/agent-definitions/` 下的 YAML 配置文件定义（角色提示词、工具、MCP 服务器等），由 `AgentProvisioner` 在启动期经 `AgentConfigurer.configure(AgentSpec)` 装配为 HarnessAgent 并注册进框架协议层
- yunxi 负责协议路由与编排：web 协议经 `IngressGateway` 翻译为协议无关的 `ConversationRequest` 并路由到运行时；IM 渠道（钉钉/企微/飞书/GitHub/GitLab/微信 iLink）/ 编程式 ChatUi 则经 `GatewayBootstrap` 接入框架 `HarnessGateway`（详见 [16.8 IM 渠道网关](./16-ingress-gateway.md)）；两条路径最终都收敛到框架 `HarnessAgent`。身份、鉴权、追踪等横切关切由运行时协议无关 Middleware 链统一承载，对所有协议生效
- AgentScope-Java 负责实际的 LLM 交互和工具调用

---

## 下一步

- 了解 [核心概念](./03-concepts.md)
- 查看 [模块说明](./05-modules.md)
- 阅读 [配置指南](./06-configuration.md)
- 想看一个完整落地示例？跳到 [07. 开发指南 - 实战示例：食谱生成智能体](./07-development.md#实战示例食谱生成智能体)，了解如何把多个模块组合成可运行的 Agent 应用

## 常见问题

**Q: 启动失败，提示端口被占用？**

A: 用脚本启动会**自动结束**占用目标端口的旧实例，无需手动处理；脚本加 `-Port 8080` 可换端口。手动启动时改 `yunxi-config/src/main/resources/config/server.yml` 的 `server.port`（统一配置中心，非各模块 `application.yml`）。前端 5173/5180 占用由 `yunxi-nutritionist-web/start-web.ps1` 或 `start-yunxi.ps1 -Web` 自动清理。

**Q: 后端起来了，但页面能打开、对话报 401？**

A: 在管理控制台注册应用、创建凭证，然后把 `appId` / `keyId` / `secret` 注入 **Java BFF 进程环境**：`YUNXI_BFF_APP_ID` / `YUNXI_BFF_KEY_ID` / `YUNXI_BFF_SECRET`。BFF 注入凭证三头，浏览器不持密；三项缺一时 BFF 启动失败，不存在 dev Basic 回退。前端工程没有 `.env` 凭证配置。请求示例里的 `-u admin:yunxi-dev-pass` 仅用于平台管理端点，与第三方数据面调用无关。

**Q: 后端起来了，但对话报模型错误 / `EXECUTION_ERROR`？**

A: 密钥问题。在仓库根创建 `local-dev-secrets.ps1`（gitignored，不入库）写入 `$DevDashscopeKey = '<your-dashscope-api-key>'`——`start-yunxi.ps1` 与 `scripts/run-tests.ps1` 都读取它；或用 `-DashscopeKey "sk-..."` 临时传入。裸跑 Maven 时需自行设置 `DASHSCOPE_API_KEY` / `OPENAI_BASE_URL` / `OPENAI_API_KEY`（见「配置环境」）。

**Q: 数据库连接失败？**

A: 平台默认连接 MySQL（ConfigCenter 库 `yunxi_agent_platform`），先确认 MySQL 容器就绪；可选的 mcp-nutrition 另用 `yunxi_nutrition` 库。

**Q: Redis 连接失败？**

A: 检查 Redis 容器是否启动，密码与 `yunxi-config/src/main/resources/config/redis.yml` 是否一致（Spring Boot 4.x 前缀 `spring.data.redis`）。

**Q: 日志出现 `SystemOne 精排调用失败，回退规则式` 和 `Operator called default onErrorDropped`，是不是启动失败？**

A: 不是，这是打开远程 SystemOne 精排后的设计内降级。配置职责分开：**精排唯一开关**在 `yunxi-config/src/main/resources/config/models.yml` 的 `fine-ranking.enabled`（默认 `false`，沿用规则式候选顺序）；`jev.yml` 的 `judge-mode`（默认 `local-chat`，不装配 `JevClient`）是 JEV 判定内核的接入模式，供护栏 / 意图判定 / 精排共用，不是精排开关。启用 `impl=systemone` 精排时，把 `fine-ranking.enabled` 改为 `true`（或 `YUNXI_MODELS_AUTO_FINE_RANKING_ENABLED=true`），并把 `judge-mode` 改为 `remote-systemone`（或 `YUNXI_JEV_JUDGE_MODE=remote-systemone` 提供 `JevClient`，否则精排降级为恒等规则式，需本地精排时应显式设 `impl=chat`）；端点与超时见 `jev.yml`（`JEV_SYSTEMONE_BASE_URL` / `JEV_SYSTEMONE_MODEL`，`yunxi.jev.systemone.timeout-ms` 默认 5000ms）。打开后判定服务不可达或超时会打印 `WARN SystemOne 精排调用失败，回退规则式（agent=...）：... JevException: System One request timed out after 5000ms`；`SystemOneFineRankingScorer` 捕获异常后返回空重排结果，自动选型沿用规则式候选顺序，不影响启动与对话。同一异步判定链路上无下游承接的异常会触发 Reactor 默认丢弃钩子，打印 `ERROR reactor.core.publisher.Operators: Operator called default onErrorDropped`，与上述超时同源，同样不是启动失败；此时应检查 JEV 端点可达性或调大超时。

**Q: 前端到底该访问 5173、5180 还是 8081？**

A: 浏览器只访问 Vite 端口，主入口是 `yunxi-nutritionist-web/start-web.ps1` 对应的 `5180`，打开 `http://localhost:5180/pages/recipe-make.html`；`start-yunxi.ps1 -Web` 或 `npm run dev` 对应的 `5173` 是同一前端的备用入口；`8081` 是 Java BFF 的内部端口，由 Vite 代理 `/api` `/v1` `/js` `/bff` 到它，再由 BFF 转发到后端 `40001`，不直接给浏览器访问。管理控制台 `yunxi-admin-web` 固定 `5174`，访问 `/admin/`。

---

**上一页**: [01. 介绍](./01-introduction.md)  
**下一页**: [03. 核心概念 →](./03-concepts.md)
