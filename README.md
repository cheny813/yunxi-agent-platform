# yunxi Agent Platform

[![Java](https://img.shields.io/badge/Java-21%2B-orange)](https://openjdk.org/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.2-brightgreen)](https://spring.io/projects/spring-boot)
[![AgentScope-Java](https://img.shields.io/badge/AgentScope--Java-2.1.0--beta2-blueviolet)](https://github.com/agentscope-ai/agentscope-java)
[![Maven](https://img.shields.io/badge/Maven-3.8%2B-red)](https://maven.apache.org/)
[![License](https://img.shields.io/badge/License-MIT-blue)](LICENSE)

**yunxi（云曦）—— 让多智能体像晨曦一样自然涌现、协同共生。**

yunxi Agent Platform 是基于 [AgentScope-Java](https://github.com/agentscope-ai/agentscope-java) 2.1.0-beta2 打造的**企业级多智能体协作平台**——以**意图引擎（智能大脑中枢）**为决策核心，开箱即用地提供多 Agent 编排、MCP 协议集成、长期记忆与技能自进化（MUSE）等能力，帮助开发者用最少的代码构建可落地、可演进的生产级智能体应用。

面向企业落地，平台内置**多租户隔离与第三方应用安全接入**：应用注册、凭证签发与轮换、租户启停治理在管理控制台一站式完成；限流熔断、操作审计与 OpenTelemetry 全链路追踪即开即用，为企业补齐「编排 · 路由 · 治理 · 可观测」四大能力。

> **框架基线**：AgentScope-Java 2.1.0-beta2。A2A 已适配协议 1.0（SDK 1.5.1.Final），MCP SDK 2.0 已重新编译通过；beta2 移除了旧 AgentScope Service 控制面模块，本平台自该版本起不再提供 aistio 集成；Durable 持久执行层已接入（默认关闭）：`yunxi.durable.enabled=true` 开启，cluster 形态用框架 PostgresBackend（独立连接池）、standalone 用本地目录后端，支持按租户灰度切流（`cutover-all` / `cutover-tenants`）、会话恢复与管理面查询（`/v1/admin/durable`），HITL 交互超时由平台定时清扫。

**为什么选择 yunxi**

- **开箱即用**：一条命令启动，预置示例 Agent，数分钟内打通端到端对话；MCP 服务可选接入。
- **管理控制台**：Web 端一站式完成租户治理、第三方应用注册与凭证签发/轮换/吊销、运行时 Agent 管理与审计轨迹查询，第三方应用安全接入开箱即用。
- **意图路由**：请求未显式指定 `agentId` 时，意图引擎以候选 Agent 卡片为闭集做**语义多域分类**（本地决策模型 + 结构化输出；可选 `classifier.impl=jev` 云端判定增强，默认 local 无数据外发），并做实体槽位抽取与改写；Agent 作者可用 `AgentSpec.intent.hint` 显式声明分类卡片（缺省从 description 自动派生）。关键词规则保留为兜底与回滚路径，三级 fail-open（模型 → 关键词 → 默认 Agent）保证入口永不中断。装配点为 `IntentEngineConfiguration`，判定器与解析器均为 SPI。
- **协议无关**：同一套运行时原生贯通 web / A2A / AG-UI / Chat Completions 四大协议，并支持钉钉、企业微信、飞书等 IM 渠道接入。
- **生产级底座**：代码沙箱 fail-closed 隔离、OpenTelemetry 全链路追踪、细粒度权限治理，直接满足企业落地要求。
- **技能自进化（MUSE）**：沙箱评估 → 修补 → 剪枝合并闭环，让技能资产持续进化而无需人工维护。

## 目录

- [核心特性](#核心特性)
- [快速开始](#快速开始)
- [管理控制台（yunxi-admin-web）](#管理控制台yunxi-admin-web可选)
- [架构概览](#架构概览)
- [模块概览](#模块概览)
- [工作空间目录结构](#工作空间目录结构)
- [详细文档](#详细文档)
- [运维平面（admin）](#运维平面admin)
- [许可证](#许可证)
- [致谢](#致谢)

## 核心特性

| 特性 | 说明 |
|------|------|
| **意图路由（缺省 agentId 时）** | 四段式意图管线：归一化/槽位抽取 → 候选收窄（`ConfigCenter` 目录 ∩ 租户允许集合，单候选短路）→ 本地决策模型闭集分类（`temperature=0` + jsonSchema 结构化输出 + 超时容错）→ 决策融合（越权拒绝 / 置信度阈值 / 三级降级）。解析结果（标签 / 实体 / 改写文本）以 `yunxi.intent.*` 上下文随命令透传执行链路；分类卡片支持 `AgentSpec.intent.hint` 显式声明（缺省自动派生），判定器可选 `classifier.impl=jev` 云端增强（默认 `local`，无数据外发）；`strategy=keyword` 可一键回滚为纯关键词路由。详见 [15. 意图引擎](docs/guide/15-intent-engine.md) |
| **多 Agent 编排** | 多 Agent 编排（supervisor / pipeline / routing 等）由 AgentScope-Java 原生 SubAgent 能力支持，在框架层按官方用法组合；yunxi 不在 AgentSpec 中封装编排字段，也不自建编排运行时 |
| **统一执行引擎** | `yunxi-runtime` 的统一执行门面（`ExecutionFacade`）负责 web / A2A 自有协议的调用编排（意图识别、RAG、记忆构建、权限快照、实体注入、指标、阶段状态、审计），经框架 `Agent.streamEvents` 接缝衔接；协议无关的横切（内容安全 / 画像 / 追踪 / 记忆压缩）实现为 AgentScope-Java Middleware 对所有协议统一生效，详见 [17. 统一执行引擎](docs/guide/17-execution-engine.md) |
| **可观测与轨迹模型** | 链路追踪用 AgentScope-Java **框架原生** `OtelTracingMiddleware` 产生 span；平台以自有 OpenTelemetry SDK + `TraceStoreSpanProcessor` 把 `invoke_agent` / `chat` / `execute_tool` span 聚合落入 `TraceRecord`/`TraceStore`，经 `GET /v1/admin/traces`（tenantId 必填）查询。平台计数指标独立为 `InvocationMetricsMiddleware` 经 `MetricRegistry` 汇出，可选 OTLP 指标导出；详见 [14. 可观测](docs/guide/14-observability.md) |
| **集群与多租户** | 生产按集群部署（`yunxi.cluster.mode=cluster`）：限流/熔断计数经 Redis 跨实例累加、租户配额与会话闸门走 Redis、审计与轨迹走 Redis；应用凭证经 PostgreSQL + Redis 版本栅栏实现跨实例即时生效（撤销后其他实例下次验签即拒绝，不等广播）；MCP 恢复经跨实例事件总线广播让所有实例同步重建 Agent；RAG 分块 namespace 含 tenant 做物理隔离。Redis 与 Nacos 为必备基础设施：凭证版本栅栏强制 Redis、MCP 目录强制 Nacos，standalone 与 cluster 同一条路径。
| **水平扩展（分片路由）** | `yunxi.cluster.mode=cluster` 时自动开启分片，按 `consistentHash(agentId)` 在 Nacos 实例环上选出 owner 实例：哈希环只纳入健康、启用且权重大于 0 的实例，并按实例权重分配虚拟节点（异构实例按能力分担负载）；每实例只布建 owned Agent，其余请求经 HTTP 转发至 owner；AG-UI SSE 由 HTTP 边界过滤器原字节透传转发（不破坏流式语义），归属表缺失或 owner 不可达时 fail-open 本地兜底；standalone 形态全量布建，无独立 shard 开关 |
| **持久执行（Durable，默认关闭）** | `yunxi.durable.enabled=true` 开启统一执行内核：Turn 状态、工具执行与 HITL 交互全部持久化，实例重启或切换后可断点恢复续跑；cluster 用框架 `PostgresBackend`（独立连接池），standalone 用本地目录后端；支持按租户灰度切流（`yunxi.durable.cutover-all` / `cutover-tenants`），未切流租户保持原有执行路径；工具执行结果不可确认（UNKNOWN）时经证据对账恢复，HITL 交互超时由平台定时清扫；管理面 `/v1/admin/durable` 提供会话/线程/Turn/事件查询与 HITL 应答、对账接口，详见 [09. API 参考](docs/guide/09-api-reference.md#durable-执行内核管理端点管理端) |
| **AgentScope 深度集成** | 复用 AgentScope-Java 的 `Model`/`Toolkit`/`Middleware`/`DistributedStore` 体系（[官方文档](https://java.agentscope.io/v2/zh/docs)） |
| **MCP 协议** | 完整支持 Model Context Protocol；MCP 服务定义位于独立的 [`yunxi-mcp-servers`](https://gitcode.com/chenyao813/yunxi-mcp-servers) 仓库（30+ 个服务模块，按需选用），由平台 `yunxi-config/src/main/resources/config/mcp.yml` 按名声明接入——当前仅声明 `nutrition-mcp` 与 `text2sql-mcp`，且两者均 `enabled: false`（不启用时平台仍可正常启动对话）；**MCP 目录以 Nacos 全量快照为唯一真相源，Nacos 不可达即启动失败**，`static-servers` 仅在快照为空时作首次引导种子；支持运行期动态注册（Nacos 快照持久化、CAS 发布避免并发覆盖、目标不可达自动重连） |
| **文件存储（集群统一）** | 所有文件类共享功能（Agent 工作区 / MEMORY.md / RAG 分块 / MUSE 技能正文）由**唯一配置** `yunxi.file-storage.backend=local\|s3\|cos` 决定后端，共用**一个** `BaseStore` bean：local=进程内（仅开发），s3=华为 OBS/RustFS/MinIO，cos=腾讯 COS（S3 兼容端点）。会话状态/锁/计数仍走 Redis，与文件存储职责分离 |
| **技能系统** | 技能由框架原生 `AgentSkillRepository` 托管（yunxi 不自建技能仓库）；内置技能经 `AgentConfigurer` 用 `ClasspathSkillRepository("builtin-skills")` 从 jar **零复制**加载（框架 Layer2）；`BuiltinSkillLoader` 在启动时（`yunxi.muse.builtin-copy-on-start`，默认 `true`）仅把内置技能的 `tests/` 物化到 `.agentscope/workspace/skills/` 供 MUSE 评估器执行；MUSE 自进化正文经统一 `BaseStore`（`yunxi.file-storage.backend`）读写——cluster 下走 S3/OBS/COS 共享，local 仅开发，详见 [10. 技能系统](docs/guide/10-skills.md) |
| **技能自进化（MUSE）** | 沙箱评估 → LLM 修补 → 剪枝合并闭环；剪枝判据含**使用者广度**维度（只读用户画像，区分「多人各用一次」与「单人高频」，避免误杀小众领域核心技能） |
| **流式事件** | `Model.stream()` 与 `Agent.streamEvents()` 双通道，均按 `AgentEventType` 过滤 |
| **任务清单（TodoList）** | Agent 维护结构化步骤清单（复用框架原生 `todo_write` 工具），状态随会话持久化、可断点续跑；进度经 `agent-event` 透传框架事件、由前端从 `TOOL_RESULT_TEXT_DELTA` 解析 `{content, status, priority}` 实时渲染，详见 [09. API 参考](docs/guide/09-api-reference.md#任务清单透出机制) |
| **人机确认（HITL）** | 危险工具执行前经 `REQUIRE_USER_CONFIRM` 事件请求确认，未配置 HITL 的 Agent 则直接降级为拒绝 |
| **安全与可观测** | 代码执行 fail-closed（启动期断言：未绑定真实沙箱后端则禁止放行 `execute`）+ AgentScope-Java 原生沙箱（Docker）隔离执行、OpenTelemetry span + 平台轨迹桥接与查询、标准 Actuator 健康检查 |
| **多通道** | web / A2A / AG-UI / Chat Completions 四协议；IM 渠道：钉钉、企业微信、飞书、GitHub、GitLab、微信 iLink；外加编程式 ChatUi（双网关接入：四协议经 IngressGateway，IM 经 GatewayBootstrap→框架 HarnessGateway） |
| **Text2SQL / A2A** | 自然语言查询数据库（经 `mcp-text2sql` MCP 服务，按需启用）；跨服务 Agent 协作与分布式编排，agent-ingress 统一聚合 A2A 入口 |
| **Spring Boot 原生** | `SmartLifecycle` 有序启停，`prototype` 作用域，`@ConditionalOnClass` 按需加载，SPI 插件化扩展 |

## 快速开始

有两项来自独立仓库，其中 a2ui4j 是**构建必需项**（`yunxi-app` 经 `yunxi-a2ui` 传递依赖它，且 `1.0.0-SNAPSHOT` 未发布到任何公共 Maven 仓库——Central / 阿里云 public 均 404；不克隆并 install 则 `mvn clean install` 在 `yunxi-a2ui` 模块解析依赖失败）。

> **为什么不发布 a2ui4j**：该库由独立仓库维护、当前为 `1.0.0-SNAPSHOT`；发布到 Maven Central 需先解决 GroupId `io.a2ui4j` 的域名权属（或改用 `io.github.*`）、补全 POM 的 `url` / `licenses` / `developers` / `scm` / `distributionManagement` 与 source / javadoc / GPG 签名配置，再将版本改为正式版并同步至公共镜像。在此之前，构建前置流程固定为「克隆 a2ui4j → 本地 `mvn install` → 再构建本仓库」，Docker 镜像构建同样需先把该 SNAPSHOT 装进构建环境的本地 Maven 仓库。

- [`a2ui4j`](https://gitcode.com/chenyao813/a2ui4j) — **必选**，A2UI v1.0 协议库（`io.a2ui4j:a2ui4j-core` / `a2ui4j-catalog`，`1.0.0-SNAPSHOT`），克隆到任意目录后先执行 `mvn clean install -DskipTests` 安装到本地 Maven 仓库
- [`yunxi-mcp-servers`](https://gitcode.com/chenyao813/yunxi-mcp-servers) — 可选，30+ 个 MCP 服务模块（Java 进程），需与本项目放在**同级目录**（脚本默认从此推导路径）；不启用时平台仍可正常启动与对话

### 环境要求

JDK 21 · Maven 3.8+ · Docker Desktop（基础设施，基础对话验证可省略）· Ollama / OpenAI API（LLM 后端，可选一种）· Node 18+（仅前端，可选）

### 第一步：获取 yunxi

```bash
# 1) 先装 a2ui4j（构建必需，SNAPSHOT 不在公共仓库）
git clone https://gitcode.com/chenyao813/a2ui4j.git
cd a2ui4j && mvn clean install -DskipTests && cd ..

# 2) 再装 yunxi
git clone https://gitcode.com/chenyao813/yunxi-agent-platform.git
cd yunxi-agent-platform

# 3) MCP 服务（可选）
git clone https://gitcode.com/chenyao813/yunxi-mcp-servers.git ../yunxi-mcp-servers
```

### 第二步：启动基础设施

```powershell
docker compose -f deploy/infra/docker-compose.yml up -d
```

拉起 10 个容器：PostgreSQL 19（5432，平台自有持久化主库）、MySQL 8.0（3306，仅 `mcp-nutrition` 业务库）、Redis 7（6379）、Milvus Standalone（19530）、MinIO（9000/9001）、etcd（2379）、Nacos 3.2.4（8848/8080/9848）、OTel Collector（4317/4318，可选指标接收）、Jaeger UI（16686，历史可视化组件）、Attu UI（8000）。首次启动约需 30–60 秒，用 `docker compose -f deploy/infra/docker-compose.yml ps` 确认状态。

> 若 `up -d` 报容器名冲突（如 `Conflict. The container name "/yunxi-milvus-etcd" is already in use`），说明本机已存在同名容器。本平台基础设施容器统一以 `yunxi-` 前缀命名，冲突通常来自先前启动、尚未清理的实例。先用下方命令移除这些同名容器（仅删容器、不删数据卷），再重新 `up -d`：
> ```powershell
> docker ps -aq --filter label=com.docker.compose.project=yunxi-agent-platform | ForEach-Object { docker rm -f $_ }
> ```

### 第三步：启动 MCP 服务（可选）

MCP 服务来自独立的 [`yunxi-mcp-servers`](https://gitcode.com/chenyao813/yunxi-mcp-servers) 仓库，由 `yunxi-config/src/main/resources/config/mcp.yml` 统一配置。**MCP 目录以 Nacos 全量快照为唯一真相源，Nacos 不可达即启动失败**（第二步的基础设施已包含 Nacos）；`mcp.yml` 的 `static-servers` 只在快照为空时作首次引导种子，之后再改它不生效。不启用具体 MCP 服务（保持 `enabled: false`）时平台仍可正常启动与对话，仅在聊天中实际调用到对应工具时会不可用。若需启用，将 `mcp.yml` 中对应服务 `enabled` 改为 `true`（首次引导场景）或经 `POST /api/mcp/servers` 动态注册，并按该仓库说明拉起对应 Java 进程。

> **MCP 服务与 Nacos 目录底座的失败语义不同**：若启动 yunxi 时具体 MCP 服务进程尚未就绪，平台记构建期告警（对应 Agent 登记待换装）但不会崩溃，工具暂时不可用；服务拉起后由恢复探测调度器触发重建，无需重启。Nacos 不可达则会让 MCP 目录初始化失败并阻止启动。

### 第四步：配置大模型（DashScope 密钥）

平台默认对话模型为 `yunxi-config/src/main/resources/config/models.yml` 中 `catalog.qwen3`（当前指向的具体模型与端点以该文件 `catalog` 段为准，经 DashScope OpenAI 兼容端点调用），`defaults.llm` 与 Agent 定义的 `primary` 均指向该键；模型清单与路由在 `yunxi.models` 段调整。密钥通过环境变量 `DASHSCOPE_API_KEY` 注入（仓库不含任何密钥；`start-yunxi.ps1` 同时把它映射为 `OPENAI_API_KEY` 并设定 `OPENAI_BASE_URL` 指向兼容端点）。

> **注意 `OPENAI_API_KEY` 的隐性契约**：框架 `OpenAIModelProvider` 在创建 `openai:` 前缀模型时**硬编码要求 `OPENAI_API_KEY` 非空**（取调用方传入 key 或该环境变量，不读 `models.yml` 的 `api-key-env`）。因此：
> - 经 `start-yunxi.ps1` 启动时，脚本已做 `DASHSCOPE_API_KEY → OPENAI_API_KEY` 映射，无需额外操作；
> - **手动 `mvn spring-boot:run` 或裸跑 Maven 测试时，必须自行设置 `OPENAI_API_KEY`**（见下方代码块），否则启动时 `AgentProvisioner` 创建模型即抛异常，导致上下文加载失败、agent 注册失败——不只是"对话时失败"。测试环境可用占位值（仅验证装配，不发起真实调用）。

启动时密钥按以下优先级取第一个命中的：

- **脚本参数传入**：`.\start-yunxi.ps1 -DashscopeKey "sk-你的真实Key"`。脚本仅在当前进程内注入，不落地、不持久化。
- **本地密钥文件（推荐日常使用）**：在仓库根创建 `local-dev-secrets.ps1`（已被 `.gitignore` 忽略，不进任何提交与发布包），写入一行：

  ```powershell
  $DevDashscopeKey = '<your-dashscope-api-key>'
  ```

  `start-yunxi.ps1`（启动后端）与 `scripts/run-tests.ps1`（跑 Maven 测试）都以该文件为密钥单一来源，只在本进程内注入环境变量、不持久化。
- 以上均缺失时脚本**直接拒绝启动**并给出明确的创建指引（判定护栏密钥缺失无合法降级场景，缺 key 后端必然启动失败）。脚本始终以进程级变量覆盖密钥，不读取系统/用户作用域中预置的旧值，避免残留旧值劫持请求。

> 该文件只存在于你本机。不要把真实 Key 提交进任何仓库或写进随包发布的文件；泄露请立即在 DashScope 控制台吊销并更换。

> 若**不用脚本**、手动 `mvn spring-boot:run`，则需自行设置环境变量：

```powershell
$env:DASHSCOPE_API_KEY = "sk-你的真实Key"
$env:OPENAI_BASE_URL = "https://dashscope.aliyuncs.com/compatible-mode/v1"
$env:OPENAI_API_KEY = $env:DASHSCOPE_API_KEY
mvn spring-boot:run -pl yunxi-app
```

切换其它厂商（OpenAI / 百度 / 华为）：在 `yunxi.models.catalog` 新增对应 `provider` 条目并把 `defaults.llm` 指向它；各 Provider 的 `*_API_KEY` 仍经环境变量注入。

本地模型只承担专项节点，不承载对话生成：`yunxi.models.catalog` 中 `type=decision` 的条目用于意图分类等本地决策，`type=embedding` 的条目用于向量检索；两者均**不能**作为对话 / 推理主模型，对话与推理一律走远程（见 `defaults.llm`）。若需离线专用，只可在专项决策 / 检索节点按名引用这些本地模型，不可设为 agent 的 `primary`。模型标签按实际部署环境拉取的镜像填写，无需与示例一致。

> **SystemOne 精排与判定内核配置（默认关闭，本机开箱即用）**：精排的唯一开关在 `yunxi-config/src/main/resources/config/models.yml` 的 `yunxi.models.auto.fine-ranking.enabled`（默认 `false`，自动选型沿用规则式候选顺序）；`jev.yml` 的 `yunxi.jev.judge-mode` 是**判定内核接入模式**（默认 `local-chat`，不装配 `JevClient`、不连远程判定服务，供 JEV 护栏 / 意图判定 / 精排共用，不是精排开关）。需要 `impl=systemone` 的商业决策模型精排时，把 `fine-ranking.enabled` 改为 `true`（或设 `YUNXI_MODELS_AUTO_FINE_RANKING_ENABLED=true`）并把 `judge-mode` 改为 `remote-systemone`（或设 `YUNXI_JEV_JUDGE_MODE=remote-systemone`，为精排提供 `JevClient`；否则精排降级为恒等规则式，需本地精排时应显式设 `impl=chat`）；端点与超时在 `jev.yml` 配置（`JEV_SYSTEMONE_BASE_URL` / `JEV_SYSTEMONE_MODEL` / `yunxi.jev.systemone.timeout-ms`，默认 5000ms）。打开后若判定服务不可达或超时，会打印 `WARN SystemOne 精排调用失败，回退规则式（agent=...）：... JevException: System One request timed out after 5000ms`，可能伴随 `ERROR reactor.core.publisher.Operators: Operator called default onErrorDropped`（Reactor 对异步判定链路上无下游承接的异常信号调用的默认丢弃钩子）；此时 `SystemOneFineRankingScorer` 返回空重排结果，自动选型沿用规则式候选顺序，不影响启动与对话。

### 第五步：启动 yunxi 应用

```powershell
.\start-yunxi.ps1            # 推荐：首次自动 mvn 编译并启动（端口 40001）
# .\start-yunxi.ps1 -Fast     # 已编译过则跳过打包直接启动
# .\start-yunxi.ps1 -Web      # 同时拉起前端 dev server（http://localhost:5173/）
# .\start-yunxi.ps1 -Port 8080 # 自定义后端端口
# .\start-yunxi.ps1 -Console  # 前台启动，日志直接输出到控制台（Ctrl+C 停止）
```

启动成功日志末行打印 `Started YunxiApplication`；健康检查 `http://localhost:40001/actuator/health` 返回 `{"status":"UP"}`。如需 Web 界面，按下文「体验前端示例」启动 `yunxi-nutritionist-web`。

**本地端口一览（默认）**：

| 端口 | 进程 | 启动方式 | 职责与访问地址 |
|------|------|----------|----------------|
| `40001` | `yunxi-app` 平台后端 | `.\start-yunxi.ps1`（`-Port` 可改） | 四协议 / 管理 API / 健康检查，`http://localhost:40001/actuator/health` |
| `5180` | 营养师前端 Vite（主入口） | `yunxi-nutritionist-web\start-web.ps1` / `start-web.sh`（`--strictPort`） | 智能配餐工作台 `http://localhost:5180/pages/recipe-make.html`（落地页 `http://localhost:5180/`）；仅服务页面，`/api` `/v1` `/js` `/bff` 代理到 Java BFF `8081` |
| `8081` | 营养师 Java BFF | `yunxi-nutritionist-web\start-bff.ps1` / `start-bff.sh` | 注入应用凭证并转发到后端 `40001`；`YUNXI_BFF_PORT` 可改 |
| `5174` | 管理控制台 Vite | `yunxi-admin-web\start-web.ps1` / `start-web.sh` | `http://localhost:5174/admin/`；`/v1` `/api` `/actuator` 代理到后端 `40001` |

> 营养师前端统一以 `5180` 为主入口；`start-yunxi.ps1 -Web` 或 `npm run dev` 仍可用 Vite 默认端口 `5173` 拉起同一前端作备用入口，两者不是两个服务。浏览器只访问 Vite 端口，请求经 Vite 代理到 `8081` 的 Java BFF，再由 BFF 转发到 `40001` 后端；代理路径在 BFF 未启动时会失败，因此单独使用前端前需先启动 BFF 并配置应用凭证。

> **后端日志位置**：默认后台模式把运行日志写入 `tmp/app40001.log`（控制台只显示启动包装信息，不含应用运行日志）。实时跟踪：
> ```powershell
> Get-Content -Encoding UTF8 -Wait -Tail 50 tmp/app40001.log
> ```
> 想在控制台直接看日志，改用 `.\start-yunxi.ps1 -Console`（前台运行，Ctrl+C 停止）。

### 管理控制台（yunxi-admin-web，第三方接入前置）

`yunxi-admin-web` 是平台**控制面 UI**（Vue 3 + Composition API + TypeScript + Vite + Element Plus）：应用注册 / 启停、第三方应用凭证创建 / 轮换 / 撤销、租户 / 身份 / 审计 / 轨迹 / 指标 / 系统状态。页面数据全部经 `/v1/admin/**` 认证 API，管理员角色校验在服务端（后端不托管页面，也不放行 `/admin/**`）。

**方式一：模块脚本（安装依赖 → 类型检查 → 构建 → 本地预览，推荐）**

```bash
# Windows
powershell -File yunxi-admin-web\start-web.ps1            # http://localhost:5174/admin/
powershell -File yunxi-admin-web\start-web.ps1 -Port 5175 # 指定端口

# Linux / macOS
./yunxi-admin-web/start-web.sh             # http://localhost:5174/admin/
./yunxi-admin-web/start-web.sh 5175        # 指定端口
```

构建产物在 `yunxi-admin-web/dist/`。生产用任意静态服务器 / 反向代理托管该目录（保持 `/admin/` 前缀），并把 `/v1`、`/actuator` 同源反代到后端（默认 `http://localhost:40001`）。

**方式二：开发模式（Vite dev server，API 代理到后端）**

```bash
npm --prefix yunxi-admin-web install
npm --prefix yunxi-admin-web run dev   # http://localhost:5174/admin/
```

**默认管理员凭据**：本地开发为 `admin` / `yunxi-dev-pass`（由 `start-yunxi.ps1` 注入到进程环境）。在页面登录框输入即可，凭据只保存在当前页面内存，刷新或退出即失效；生产必须替换该口令并通过 HTTPS 访问。管理员身份用 HTTP Basic（平台用户）或管理员 JWT；JWT 模式下若 `identity.admin-users` 为空，管理面完全不可达（fail-closed，这是设计不是故障）。凭证明文只在创建 / 轮换响应的对话框展示一次，前端不缓存不落日志；忘记 secret 走轮换（GRACE 窗口不中断服务）。页面清单与组件边界见 [`yunxi-admin-web/README.md`](yunxi-admin-web/README.md)。

### 体验前端示例（yunxi-nutritionist-web，可选）

`yunxi-nutritionist-web` 是基于 Vite 的**纯前端工程**，`yunxi-nutritionist-web/java-bff/` 是**独立 Spring Boot 工程**（独立 pom，不进平台 Maven reactor），两者职责分离。主入口是模块脚本 `yunxi-nutritionist-web/start-web.ps1`（固定 `5180`，浏览器打开 `http://localhost:5180/pages/recipe-make.html`）；`start-yunxi.ps1 -Web` 或 `npm run dev` 可用 Vite 默认 `5173` 作备用入口；Java BFF 默认 `http://localhost:8081`；对应平台侧已定义的 `resident-nutrition-assistant` 业务 Agent。

1. **独立启动（推荐）**：分别在 `java-bff/` 执行 `start-bff.ps1`（端口 `8081`，需先配 `YUNXI_BFF_APP_ID` / `YUNXI_BFF_KEY_ID` / `YUNXI_BFF_SECRET`），在 `yunxi-nutritionist-web/` 执行 `start-web.ps1`（固定 `5180`，`--strictPort`）或 `start-web.sh`。`start-web` **只启动 Vite**，代理路径需要 BFF 已就绪。
2. **随后端一并拉起 Vite（备用入口）**：执行 `start-yunxi.ps1 -Web`，脚本在 `5173` 拉起前端 Vite（不会启动 Java BFF）；需另行启动并配置 BFF，页面代理才能通。

**前置条件**：后端（`yunxi-app`，端口 40001）必须先启动；应用凭证在平台管理控制台创建，凭证身份归属租户由平台注册表决定。凭证只注入 Java BFF 进程环境，前端仓库不再提供 `.env` / `.env.example`，也不存在 Basic 回退；BFF 缺少凭证立即启动失败。可用 `YUNXI_BFF_BASE_URL` 覆盖上游地址。

生产形态：`npm run build` 产出 `dist/`，由 Nginx/CDN 等静态层托管并把 `/api`、`/v1`、`/js`、`/bff` 路由到 Java BFF；BFF 不托管静态页面。用 `http`（不是 `https`）本地访问 `http://localhost:5180/pages/recipe-make.html`（备用入口为 `http://localhost:5173/`）。页面说明见 [`yunxi-nutritionist-web/README.md`](yunxi-nutritionist-web/README.md)，BFF 独立运行说明见 [`java-bff/README.md`](yunxi-nutritionist-web/java-bff/README.md)，接入细节见 [20. 第三方应用接入](docs/guide/20-third-party-integration.md)。

### 发送第一条消息（Web 协议，非流式）

> **Windows 必读**：PowerShell 会把 `-d '{...}'` 里开头的 `{` 当作脚本块解析并剥离，导致服务端收到 `protocol...` 而非 `{...}`、报 400 `JSON parse error`。因此**不要内联 JSON**，一律先把请求体写进文件再用 `-d @文件` 引用（该写法在 Linux/macOS 的 `curl` 上同样有效）。此外 PowerShell 里 `curl` 是 `Invoke-WebRequest` 别名，请改用 `curl.exe`；行尾续行用反引号 `` ` ``，Linux/macOS 改为反斜杠 `\`。

```powershell
# 先把请求体写入文件（here-string 原样写入，不受花括号影响）
@'
{"protocol":"web","agentId":"example-assistant","userId":"u1","text":"你好，请介绍一下自己"}
'@ | Set-Content -Encoding utf8 request.json

curl.exe -X POST http://localhost:40001/api/conversations `
  -H "Content-Type: application/json" -u admin:你的口令 -d @request.json
```

> 若返回 `status:"EXECUTION_ERROR"`：请求已正确解析，仅因未配置真实 `DASHSCOPE_API_KEY`（模型调用失败）。请见第四步填入有效密钥后重启再试。

平台默认加载四个 Agent 定义：`example-assistant`（通用示例）、`example-coder`（示例编码助手，演示容器沙箱代码执行）、`resident-nutrition-assistant`（营养师业务，对应 `yunxi-nutritionist-web` 前端）与 `text2sql-assistant`（Text2SQL 业务，见 [18. Text2SQL 业务 Agent](docs/guide/18-text2sql-assistant.md)）。`agentId` 即在 `yunxi-config/src/main/resources/agent-definitions/*.yml` 中声明的 `identity.agentId`。其中 `resident-nutrition-assistant` 是纯业务 Agent，已在定义中通过 `toolkit.deniedToolNames` 关掉了 AgentScope-Java 默认工作区工具（见 [06. 配置指南 · 工具箱裁剪](docs/guide/06-configuration.md#工具箱裁剪按-agent-摘除框架默认工具)）——该行为是有意设计，并非功能缺失。

> 非流式端点返回 `status:"OK"` 与本次对话的 Agent 回复文本；流式（SSE）对话请使用 `yunxi-nutritionist-web` 前端。

### 验证四协议（逐步）

平台统一入口网关聚合 web / A2A / AG-UI / Chat Completions 四协议。完成上面的简单对话后，再用以下命令逐步验证其余协议（将 `你的口令` 替换为启动日志打印的 `YUNXI_SECURITY_USER_PASSWORD`）。

> **Windows 必读**：同上文，POST 带 JSON 的请求体一律先写文件再用 `-d @文件`，不要内联花括号（否则 PowerShell 剥离 `{` 报 400）。PowerShell 中 `curl` 是 `Invoke-WebRequest` 别名，改用 `curl.exe`；行尾续行用反引号 `` ` ``，Linux/macOS 改为反斜杠 `\`。

```powershell
# 0) 健康检查（无请求体，直接发）
curl.exe -u admin:你的口令 http://localhost:40001/actuator/health

# 1) Web 对话：见上文「发送第一条消息」

# 2) Chat Completions（非流式，返回模型真实回复）
@'
{"model":"example-assistant","messages":[{"role":"user","content":"用一句话介绍你自己"}]}
'@ | Set-Content -Encoding utf8 cc.json
curl.exe -X POST http://localhost:40001/v1/chat/completions `
  -H "Content-Type: application/json" -u admin:你的口令 -d @cc.json

# 3) A2A 能力卡片（GET，无请求体）
curl.exe -u admin:你的口令 http://localhost:40001/a2a/example-assistant/.well-known/agent-card.json

# 4) AG-UI（SSE 流式；需 Accept: text/event-stream）
@'
{"threadId":"t1","runId":"r1","messages":[{"id":"m1","role":"user","content":"用一句话介绍你自己"}]}
'@ | Set-Content -Encoding utf8 agui.json
curl.exe -N -X POST http://localhost:40001/agui/run/example-assistant `
  -H "Accept: text/event-stream" -H "Content-Type: application/json" -u admin:你的口令 -d @agui.json
```

四条协议均返回 Agent 真实回复即代表端到端打通。

## 架构概览

```
┌──────────────────────────────────────────────────────────────┐
│                       接入层 (Gateway)                       │
│      WebSocket · SSE · 飞书 · 钉钉 · 企业微信 · Web API      │
└───────────────────────────────▼──────────────────────────────┘

┌──────────────────────────────────────────────────────────────┐
│               编排层 (yunxi-runtime + agentscope-harness)        │
│Agent 编排 · 会话管理 · 路由 · 意图引擎 · 技能治理 · 工作空间   │
│统一执行引擎 · 能力装配 (Capability)                          │
└───────────────────────────────▼──────────────────────────────┘

┌──────────────────────────────────────────────────────────────┐
│                执行与事件 (Execution & Events)                │
│  统一执行引擎 · 会话闸门 · 中断/恢复 · agent-event 透传       │
│  框架 Agent 事件流 → SSE（web）/ AG-UI（框架适配器）输出      │
└───────────────────────────────▼──────────────────────────────┘

┌──────────────────────────────────────────────────────────────┐
│                    可观测 (Observability)                    │
│  OTel Span → TraceStoreSpanProcessor → TraceStore → admin    │
│  MetricRegistry · 结构化日志 · /v1/admin/traces              │
└───────────────────────────────▼──────────────────────────────┘

┌────────────────────────────────┐   ┌──────────────────────────────┐
│            MCP 协议            │   │   AgentScope-Java 2.1.0-beta2  │
│30+ 工具 · SPI 扩展             │   │   Model / Toolkit / Memory   │
│运行期动态注册 (Nacos)          │   │   Middleware / State         │
└────────────────────────────────┘   └──────────────────────────────┘

┌──────────────────────────────────────────────────────────────┐
│                    基础设施 (Spring Boot)                    │
│SmartLifecycle · Actuator · Micrometer · OTel · Redis ·       │
│PostgreSQL · Milvus · Nacos · RocketMQ (可选，国产化环境)    │
└──────────────────────────────────────────────────────────────┘
```

## 模块概览

| 模块 | 说明 | 核心技术 |
|------|------|----------|
| **yunxi-definition** | 唯一契约平面：AgentSpec 记录、校验与编解码（YAML/JSON） | Jackson, Spring |
| **yunxi-config** | 唯一配置中心：model / state / routing / observability，解析 AgentSpec → ResolvedConfig | Spring Cloud |
| **yunxi-observability** | 轨迹 / 审计 / 度量存储接口 + standalone 内存实现（cluster Redis 后端在 `yunxi-app`） | OpenTelemetry, Redis |
| **yunxi-capability** | 唯一 MCP 注册路径（McpDirectory）、技能注册表、模型路由策略 | AgentScope-Java |
| **yunxi-runtime** | 唯一装配点（AgentConfigurer）、统一执行门面（ExecutionFacade）、运行时上下文富化、主备模型提供器 | Spring Boot, agentscope-harness |
| **yunxi-ingress** | 统一接入网关：聚合 web / A2A / AG-UI / Chat Completions 四协议 | Spring Boot Web, AgentScope-Java 协议 Starter |
| **yunxi-fabric** | 分布式运行时后端：跨实例事件总线、会话轮次闸门、分布式状态与沙箱守卫的内存/Redis 实现 | Spring Data Redis |
| **yunxi-intelligence** | 智能意图识别（四段式管线：归一化/槽位 → 候选收窄 → 本地决策模型闭集分类 → 决策融合降级）+ MUSE 自进化引擎 | agentscope, Java 子进程沙箱 |
| **yunxi-a2ui** | A2UI 生成式 UI 协议适配层：把 a2ui4j catalog prompt 经框架原生扩展点注入 Agent，解析并校验模型响应中的 A2UI 块后分发给宿主；默认关闭、显式启用 | a2ui4j, agentscope-core |
| **yunxi-app** | 启动入口：整合所有平面（端口 40001） | Spring Boot |
| **yunxi-integration-test** | 集成测试 | JUnit, Testcontainers |
| **yunxi-nutritionist-web** | 非 Maven 独立工程：参考业务前端（Vite，主入口 5180 / 备用 5173）+ 独立 Java BFF（8081），对应平台 `resident-nutrition-assistant` Agent，演示浏览器不持密的第三方接入 | Vite, Java BFF |
| **yunxi-admin-web** | 管理控制台（控制面 UI）：应用注册 / 凭证管理 / 系统状态，独立前端部署（前后端分离，不随后端 jar 分发） | Vue 3, Vite, Element Plus |

## 详细文档

完整的用户指南位于 [`docs/guide/`](docs/guide/)，按学习路径组织：

| 章节 | 适合人群 |
|------|----------|
| [01. 介绍](docs/guide/01-introduction.md) | 所有读者 |
| [02. 快速开始](docs/guide/02-quickstart.md) | 开发者 |
| [03. 核心概念](docs/guide/03-concepts.md) | 所有读者 |
| [04. 架构设计](docs/guide/04-architecture.md) | 架构师、开发者 |
| [05. 模块说明](docs/guide/05-modules.md) | 架构师、开发者 |
| [06. 配置指南](docs/guide/06-configuration.md) | 运维工程师、开发者 |
| [07. 开发指南](docs/guide/07-development.md) | 开发者 |
| [08. 部署指南](docs/guide/08-deployment.md) | 运维工程师 |
| [09. API 参考](docs/guide/09-api-reference.md) | 开发者 |
| [10. 技能系统](docs/guide/10-skills.md) | 开发者 |
| [11. 最佳实践](docs/guide/11-best-practices.md) | 架构师、开发者 |
| [12. 智能系统](docs/guide/12-intelligent-system.md) | 架构师、开发者 |
| [13. A2A 协议](docs/guide/13-a2a-protocol.md) | 架构师 |
| [14. 可观测性](docs/guide/14-observability.md) | 运维工程师 |
| [15. 意图引擎](docs/guide/15-intent-engine.md) | 架构师、开发者 |
| [16. 统一入口网关](docs/guide/16-ingress-gateway.md) | 架构师、开发者 |
| [17. 统一执行引擎](docs/guide/17-execution-engine.md) | 架构师、开发者 |
| [18. Text2SQL 业务 Agent](docs/guide/18-text2sql-assistant.md) | 开发者 |
| [19. 端口规划](docs/guide/19-端口规划.md) | 运维工程师、开发者 |
| [20. 第三方应用接入](docs/guide/20-third-party-integration.md) | 第三方应用开发者、平台管理员 |
| [常见问题](docs/guide/faq.md) | 所有读者 |

[📖 查看完整文档](docs/guide/README.md)

## 工作空间目录结构

yunxi 采用 **Agent 优先** 的目录布局，遵循 AgentScope-Java 框架约定。以下为平台**运行时**在进程工作目录自动生成与使用的目录（位于 `.agentscope/workspace/`，已被 `.gitignore` 忽略，**不属于源码仓库**）：

```
.agentscope/workspace/
├── agents/                   # Agent 工作空间统一目录（框架官方约定）
│   ├── dish-searcher/        # 菜品搜索助手
│   │   ├── agents/           # 子智能体定义
│   │   ├── AGENTS.md         # Agent 身份定义与场景规则
│   │   └── user-001/         # 用户运行时数据（按 userId 隔离）
│   ├── resident-nutrition-assistant/
│   ├── nutrition-evaluator/
│   ├── pagegen-assistant/
│   ├── recipe-composer/
│   └── safety-assistant/
└── skills/                   # 全局共享技能目录（运行时由内置技能 tests/ 物化 + MUSE 演进写回生成）
```

用户运行时数据按 `{userId}/` 子目录隔离（由 `HarnessAgent.workspaceFor(userId, sessionId)` 路由，无需自建扫描器）；`skills/` 为框架 Layer3 共享技能目录：内置技能 `SKILL.md` 已由 `ClasspathSkillRepository` 从 jar 零复制加载（Layer2），此处仅物化其 `tests/`（供 MUSE 评估器执行），MUSE 演进技能写回于此并覆盖内置（Layer3 > Layer2）。

## 运维平面（admin）

- **admin 运维平面已接入**：yunxi 已集成 `agentscope-admin-spring-boot-starter`（2.1.0-beta2 基线）。`AgentProvisioner` 在布建期把 HarnessAgent 注册进框架 `AgentRegistry`（沿用单一真相源），经 `config/agentscope.yml` 的 `agentscope.admin.enabled=true` 开启，`observability.yml` 暴露 `agentscope-agents` 等只读盘点端点，`SecurityConfig` 对所有非 health 端点要求认证。注意：框架 admin inventory 为全局视角（yunxi agent 定义为 tenant-agnostic）；yunxi 在产品平面额外提供 per-tenant 列示端点 `GET /v1/admin/tenants/{tenantId}/agents`（受全局认证保护），仅返回该租户被授权的 Agent，可与框架全局盘点并存。写操作默认经框架 WriteGuard 门禁（`writeEnabled=false`）。四协议（web / A2A / AG-UI / Chat Completions）不受影响。
- **控制面 UI**：应用注册 / 第三方应用凭证 / 租户 / 身份 / 审计 / 轨迹 / 指标 / 系统状态的可视化管理入口为 `yunxi-admin-web` 管理控制台（构建与启动见上文「管理控制台」章节）。

## 许可证

本项目基于 [MIT License](LICENSE) 开源。

## 致谢

- [AgentScope-Java](https://github.com/agentscope-ai/agentscope-java) — 多 Agent 框架（yunxi 的底层运行时）；[官方文档](https://java.agentscope.io/v2/zh/docs)
- [Spring AI](https://spring.io/projects/spring-ai) — 大模型接入抽象（经 AgentScope-Java 模型扩展传递引入）
