# 06. 配置指南

本章讲解 yunxi Agent Platform 的配置体系。

## 配置管理理论

### 什么是配置管理

**配置管理**是将应用程序中可能变化的部分外部化的实践。

**为什么需要配置管理**：
| 问题 | 解决方案 |
|------|----------|
| 环境差异 | 不同环境不同配置 |
| 敏感信息 | 密码等不放入代码 |
| 动态调整 | 无需重启修改配置 |
| 团队协作 | 配置与代码分离 |

### 配置的来源与优先级

**配置来源**（按优先级从高到低，标准 Spring Boot 外部化配置顺序）：
```
1. 命令行参数
2. JVM 系统属性 (-D)
3. 环境变量
4. yunxi-config 的 config/*.yml（由 config/imports.yml 全量加载，统一配置中心）
5. yunxi-app 的 application.yml（bootstrap 默认值）
6. @ConfigurationProperties / @PropertySource 默认值
```

**说明**：
- yunxi **不使用** `application-{profile}.yml` 分层文件承载业务配置；所有业务配置片段（`server` / `redis` / `models` / `mcp` / `a2a` / `security` / `observability` 等）均放在 `yunxi-config/src/main/resources/config/`，由 `config/imports.yml` 一次性 `spring.config.import` 全量加载（见 [06. 配置指南 · 配置文件结构](#配置文件结构)）。
- `spring.profiles.active` 仅控制带 `@Profile` 注解的 Bean 启用（当前仅 `muse-docker` 等少数 Bean 用它切环境），**不改变**配置文件的加载范围。
- 越靠近运行时的配置优先级越高（命令行 > 环境变量 > `config/*.yml` > 默认值），高优先级覆盖低优先级。

---

## 配置体系设计

### 配置层次架构

```
┌─────────────────────────────────────────┐
│  运行时配置（最高优先级）                │
│  - 命令行参数                           │
│  - 环境变量                             │
├─────────────────────────────────────────┤
│  统一配置中心（config/*.yml）           │
│  - config/server.yml / redis.yml        │
│  - config/models.yml（模型 catalog）    │
│  - config/mcp.yml / a2a.yml             │
│  - config/security.yml / observability  │
│  - config/file-storage.yml（文件存储唯一配置） │
│  （均由 config/imports.yml 加载）       │
├─────────────────────────────────────────┤
│  bootstrap 默认配置                      │
│  - application.yml（yunxi-app）         │
└─────────────────────────────────────────┘
```

### Spring Boot 配置原理

**配置绑定机制**：
```java
// 1. 定义配置类
@ConfigurationProperties(prefix = "llm")
public class LlmProperties {
    private String defaultProvider;
    private Map<String, ProviderConfig> providers;
}

// 2. YAML 配置（密钥推荐用环境变量注入，勿硬编码）
llm:
  default-provider: dashscope
  providers:
    dashscope:
      api-key: ${DASHSCOPE_API_KEY}

// 3. 自动绑定
@Autowired
private LlmProperties llmProperties;
```

**Profile 机制**：
```java
// 根据环境加载不同配置
@Profile("dev")
@Bean
public DataSource devDataSource() { }

@Profile("prod")
@Bean
public DataSource prodDataSource() { }
```

---

## 核心配置

### 框架 Starter 开关（`config/agentscope.yml`）

> **⚠️ 这是 yunxi 平台的固定装配形态，三项开关均不要修改。** 配置文件内已逐项标注改动后果。改动前先读本节——多数改动会直接破坏装配或可观测性，且没有业务收益。

`agentscope.yml` 由 `imports.yml` 加载，控制的是 **AgentScope-Java 框架自带 starter 的装配开关**（不是 yunxi 业务配置）。三项各自的消费方与改动后果：

| 配置 | 控制的框架 starter | 我们设的值 | 为什么这么设 | 改成相反值的后果 |
|---|---|---|---|---|
| `agentscope.agent.enabled` | `agentscope-spring-boot-starter`（`AgentscopeAutoConfiguration` 的 `@ConditionalOnProperty`） | `false` | 关闭框架默认单例 `agentscopeReActAgent`。yunxi 按定义文件构建多个 `HarnessAgent`（`AgentProvisioner`），不需要全局单例 | 改成 `true` 会多出一个无业务语义的全局 Agent，污染 Agent 列表与盘点端点 |
| `agentscope.chat-completions.enabled` | `agentscope-chat-completions-web-starter`（`ChatCompletionsWebAutoConfiguration` 的 `@ConditionalOnProperty`） | `true` | 启用 Chat Completions 协议层的转换器/流式服务 Bean。Controller 由 yunxi 的 `YunxiChatCompletionsController` 覆盖（按 model 参数选 Agent），这里开的是协议基础设施，不是框架 Controller | 改成 `false` 会让该 Controller 缺少转换器 Bean，**导致启动失败** |
| `agentscope.admin.enabled` | `agentscope-admin-spring-boot-starter`（`AgentscopeAdminAutoConfiguration` 的 `@ConditionalOnProperty`） | `true` | 开启框架运维平面：`/actuator/agentscope-*` 只读盘点端点 + `/v1/admin/*` session 运维端点。`AgentProvisioner` 把每个 `HarnessAgent` 注册进框架 `AgentRegistry`。框架默认 `false`（避免仅因 classpath 有 starter 就暴露运维端点），yunxi 显式开启 | 改成 `false` 应用仍能启动（`AgentProvisioner` 经 `ObjectProvider#ifAvailable` 安全跳过），但**丢失全部运维盘点 / session 管理端点**，不可观测 |

**安全说明**：`admin.enabled=true` 暴露的端点全部经 `SecurityConfig` 要求 HTTP Basic 认证（仅 `/actuator/health` 放行）；写操作默认经框架 `WriteGuard` 门禁（`writeEnabled=false`）——读开放、写门禁。

**结论**：这三项是平台既定形态，没有需要调整的场景。若遇到"想改试试"的念头，先对照上表确认后果。

### 数据库配置

> **yunxi 平台运行时默认连接 PostgreSQL**（ConfigCenter 唯一后端 `postgres`，库 `yunxi_agent_platform`，见下方「ConfigCenter 后端配置」）；会话状态、跨实例锁等运行时数据仍走 Redis（见下节，`redis.yml` 以 `spring.data.redis` 前缀配置）；审计按部署形态装配：standalone 用内存实现（`InMemoryAuditSink`），cluster 用 Redis 实现（`RedisAuditSink`）；轨迹统一走 JDBC 落库（`JdbcTraceStore`，平台共享数据库的 `yunxi_trace` 表，表名经 `yunxi.trace.table` 配置、白名单校验，保留期 `yunxi.trace.retention-days` 默认 30 天、`<=0` 禁用清理），standalone 与 cluster 同一实现，不按模式切换。审计已在生产链路写入；轨迹由应用自有 OpenTelemetry SDK 与 `TraceStoreSpanProcessor` 采集桥写入（默认开启），管理端经 `/v1/admin/traces` 查询。`deploy/infra` 编排中的 MySQL 容器同时服务于平台 ConfigCenter（库 `yunxi_agent_platform`）与**可选的** `mcp-nutrition` MCP 服务（独立 Java 进程，库 `yunxi_nutrition`，表结构由 `deploy/infra/init/nutrition-schema.sql` 初始化）。

**连接池原理（MySQL 适用场景）**：
```
┌─────────────────────────────────────────┐
│  连接池（Connection Pool）               │
│                                         │
│  应用 ──→ 从池中获取连接 ──→ 执行 SQL    │
│            ↓                            │
│         归还连接到池                     │
│                                         │
│  优势：                                  │
│  - 避免频繁创建/销毁连接                  │
│  - 控制并发连接数                         │
│  - 提高性能                               │
└─────────────────────────────────────────┘
```

```yaml
# 仅 mcp-nutrition 等需要 MySQL 的组件使用；yunxi 平台本身无需配置数据源。
spring:
  datasource:
    url: jdbc:mysql://${MYSQL_HOST:localhost}:${MYSQL_PORT:3306}/${MYSQL_DATABASE:yunxi_nutrition}?useUnicode=true&characterEncoding=utf-8
    username: ${MYSQL_USERNAME:root}
    password: ${MYSQL_PASSWORD:}
    driver-class-name: com.mysql.cj.jdbc.Driver
    hikari:
      maximum-pool-size: 20
      minimum-idle: 5
      connection-timeout: 30000
```

### Redis 配置

**Redis 使用场景**：
| 场景 | 说明 | 本框架应用 |
|------|------|-----------|
| 缓存 | 加速数据访问 | Agent 响应缓存 |
| 会话 | 分布式会话 | 用户会话存储 |
| 队列 | 异步任务 | 消息队列 |
| 计数 | 频率限制 | 限流控制 |

```yaml
spring:
  data:
    redis:
      host: ${REDIS_HOST:127.0.0.1}
      port: ${REDIS_PORT:6379}
      password: ${REDIS_PASSWORD:}
      lettuce:
        pool:
          max-active: 8
          max-idle: 8
```

### LLM 配置

模型以「命名模型清单」形式外部化配置在 `yunxi-config/src/main/resources/config/models.yml` 的 `yunxi.models` 段，代码与 Agent 定义中均不出现具体模型名。

- `catalog`：命名模型清单，每条声明 `provider` / `model` / `api-key-env` / `base-url-env` / `type`（`llm` / `decision` / `embedding`）。`base-url-env` 声明端点来源的环境变量名（如 `OPENAI_BASE_URL`），与显式端点二选一，不声明则走框架 provider 的默认端点。
- `routing`：将 `agentId` 映射到 `catalog` 中的主模型（`primary`）+ 兜底（`fallbacks`）；未声明路由的 Agent 走**自动选型**（`AutoModelProvider` 按任务信号动态选最便宜且满足能力的模型）。
- `defaults`：各用途分类默认模型（`llm` / `decision` / `embedding`）。

```yaml
yunxi:
  models:
    catalog:
      qwen-plus:
        provider: dashscope
        model: qwen-plus
        api-key-env: DASHSCOPE_API_KEY
        type: llm
      qwen3:
        provider: dashscope
        model: qwen3.8-27b
        api-key-env: DASHSCOPE_API_KEY
        type: llm
      local-decision:
        provider: ollama
        model: tev1:0.8b
        type: decision
      local-embedding:
        provider: ollama
        model: bge-m3:latest
        type: embedding
    routing:
      example-assistant:
        primary: auto
        fallbacks: [qwen-plus]
    defaults:
      llm: qwen3
      decision: local-decision
      embedding: local-embedding
```

> 密钥经环境变量注入（`DASHSCOPE_API_KEY` / `OPENAI_API_KEY` 等），不写进 YAML。本地 Ollama 模型（decision / embedding）需本机已拉取对应模型且 `ollama` 服务在 `OLLAMA_BASE_URL`（默认 `http://localhost:11434`）可达。多模态（图文 / 视频）与多语言输入由自动选型按信号分支到 `qwen3.8-omni-flash` / `qwen-mt-uni` 等候选。
> 为某 Agent 固定模型：在 `routing` 段为该 `agentId` 显式声明 `primary`（覆盖系统默认自动选型）。

### 生成参数配置

通过 `agentscope.core.generation` 全局控制 LLM 生成参数，Agent 定义 YAML 中的配置会覆盖全局默认：

```yaml
agentscope:
  core:
    generation:
      temperature: 0.7        # 生成温度（默认 0.7）
      max-tokens: 4096        # 最大输出 token 数（默认 4096）
      top-p: 0.9              # top_p 采样参数（默认 0.9）
      cache-control: false    # 是否启用 Prompt Caching（默认关闭）
```

**Prompt Caching**（`cache-control: true`）：

| 提供商 | 机制 | 说明 |
|--------|------|------|
| OpenAI | 自动前缀缓存（>1024 token） | 框架自动添加 `cache_control: {"type": "ephemeral"}` 到 system 消息和最后一条消息 |
| Anthropic | 显式 cache_control 标记 | 通过 SDK 原生支持 |
| DashScope (Qwen) | 自动前缀缓存 | 框架自动处理 |

> **注意**：启用缓存时，确保 system prompt 中不包含时间戳、随机数等动态内容，否则会导致缓存频繁失效。

### Agent 模型配置（按 Agent 覆盖 / 多租户）

每个 Agent 定义 YAML 的 `model:` 段可独立指定模型及其参数，由 `ModelFactory.create()` 解析为框架 Model 实例。所有生成参数均可覆盖全局 `agentscope.core.generation` 默认值。

```yaml
model:
  provider: dashscope      # 提供商：openai / dashscope / anthropic / claude / deepseek / baidu / huawei / gemini / ollama
  modelName: qwen-plus     # 模型名
  temperature: 0.5         # 覆盖全局 generation.temperature
  maxTokens: 2000          # 覆盖全局 generation.max-tokens
  topP: 0.9                # 覆盖全局 generation.top-p
  cacheControl: false      # 覆盖全局 generation.cache-control
  stream: true             # 是否流式输出（默认 true）；按 Agent 显式 false 时关闭
  # ── 以下字段实现「按 Agent 覆盖 / 轻量多租户」，不填则回退全局配置 ──
  apiKey: ${AGENT_API_KEY:}    # 每 Agent 独立账号；不为空时透传给所有提供商
  baseUrl: https://...     # 自定义接入点（OpenAI 兼容网关等）
```

**多租户开关（无需额外 boolean）**：

平台的多租户在架构层是工作空间/数据隔离（`RuntimeContext(userId,sessionId)` 共享 Agent 实例），模型在 Agent 创建时构建一次、跨租户复用。因此「同一 Agent 运行时由每个终端用户带各自 LLM Key」这种重多租户不必要，但 `model.apiKey` / `model.baseUrl` 提供轻量多租户能力：

- **单租户（默认）**：不填 `apiKey`/`baseUrl` → 回退到 `models.yml` catalog 中同名模型的 `api-key-env` 环境变量，所有 Agent 共用平台账号。
- **多租户（按需）**：在 Agent 定义中显式填写 `apiKey`/`baseUrl` → 经框架 `ModelCreationContext` 透传给对应提供商工厂，实现每 Agent 独立账号。openai / dashscope / anthropic / claude / deepseek 经框架 `ModelCreationContext` 透传 apiKey/baseUrl，实现每 Agent 独立账号；gemini / ollama 无自定义工厂，由 SPI 提供商经同一 context 自动消费。

**配置优先级（统一）**：`routing.<agentId>.primary`（显式路由）> `defaults.<type>`（按用途默认：llm / decision / embedding）> 自动选型（`AutoModelProvider` 按任务信号动态选最便宜且满足能力的模型）。密钥经 `models.yml` catalog 中各模型的 `api-key-env` 环境变量注入，不写进 YAML。

> **实现要点**：`ModelFactory` 注册的是 `ModelRegistry` 的 `ContextModelFactory`（`create(modelId, context)` 两参）重载，而非仅 1 参的 `ModelFactory`；`create()` 通过 `ModelRegistry.resolve(modelId, context)` 解析，把 `apiKey`/`baseUrl`/`stream`/`GenerateOptions` 封装为 `ModelCreationContext` 传递，确保官方提供商也能消费这些覆盖值。

### 模型缓存策略（ModelRegistry CachePolicy）

`ModelFactory` 始终通过 `ModelRegistry.resolve(modelId, context)` 解析模型，并且**从不显式设置 `CachePolicy`**，因此自动套用框架的 `DEFAULT` 策略。该策略与上文「按 Agent 覆盖 / 多租户」的安全语义天然对齐：

| 场景 | `ModelCreationContext` 是否为空 | 缓存行为 |
|------|-------------------------------|---------|
| 单租户（Agent 不覆盖任何字段，走 `ModelCreationContext.empty()`） | 空 | 按 `modelId` 缓存（legacy 行为），复用同一 Model 实例，避免重复构建 |
| 多租户（Agent 填了 `apiKey` / `baseUrl` / `stream`，或带了 `GenerateOptions` 组件） | 非空 | `DEFAULT` 下**不缓存**，杜绝不同租户的 Key / BaseURL / stream 复用到同一实例 |

**`CachePolicy` 取值**（框架 `io.agentscope.core.model.CachePolicy`）：

- **`DEFAULT`**：简单解析（`resolve(String)`）保持按 `modelId` 缓存；带非空 `context` 解析（`resolve(String, context)`）默认不缓存。yunxi 当前采用此默认，无需任何额外配置。
- **`DISABLED`**：永不缓存，每次解析都新建 Model 实例。
- **`ENABLED`**：显式开启缓存；必须以 `cacheId(...)` 表达租户或配置维度的身份。若搭配 `option(...)` / `component(...)` 使用却未提供 `cacheId`，框架会抛 `IllegalArgumentException`。

**缓存策略对自定义工厂与 SPI 提供方一致生效**：`ModelRegistry` 解析顺序为 named → cache → 用户工厂（最新注册在前）→ SPI 提供方。yunxi **不注册 Provider 正则、也不自建 Provider**——`ModelFactory` 只把 `provider:model` 透传给 `ModelRegistry.resolve`，DashScope / OpenAI / Anthropic / Gemini / DeepSeek / Ollama 等由框架内置 Provider 创建；未内置的提供商由 `ServiceLoader` 从 `META-INF/services/io.agentscope.core.model.spi.ModelProvider` 自动发现并调用 `provider.create(modelId, context)`。SPI 接口为简单提供方保留了 `supports(String)` / `create(String)` 的兼容默认实现（`context` 参数在 `default` 方法中被忽略），因此只实现旧 1 参 API 的厂商也能即开即用。

> **可选优化（非必须）**：若希望「仅带生成参数、但配置完全相同的单租户 Agent」也能命中缓存，可在 `buildContext` 中改用 `.cachePolicy(ENABLED).cacheId(<配置指纹>)`，但必须为 `GenerateOptions` 组件提供显式 `cacheId`，否则会触发框架校验异常。当前保持 `DEFAULT` 是最稳妥的安全默认。

### Shell 命令安全配置

通过 `agentscope.core.shell` 控制框架 `ShellCommandTool` 的安全策略：

```yaml
agentscope:
  core:
    shell:
      allowed-commands: [ls, cat, grep, python, node]  # 白名单：自动执行的命令
      approval-enabled: false                           # 是否启用人工审批回调
      base-dir: /data/workspace                         # 工作目录限制（null=不限制）
```

**安全策略**：白名单内的命令自动执行；白名单外的命令如果启用了审批则等待人工确认，否则直接拒绝。框架还内置了多命令分隔符检测（`&`、`|`、`;`、换行符）和路径穿越检测（`../`）。

---

## 知识库（RAG）配置

> **⚠️ 实现说明**：yunxi 的 RAG 检索是**产品平面自持能力**，由自研 `@Tool` `rag_retrieve` 经 `RagToolRegistrar` SPI 挂入 Agent toolkit 的 `rag` 工具组，**不依赖**框架 `io.agentscope.core.rag` 包（`Knowledge` / `GenericRAGHook`）——该包自框架 2.0.0 起已标记为 `@Deprecated(forRemoval = true)`，官方明确“RAG 包已移除，检索应在应用层自行集成”。因此 yunxi 在框架之上自持检索抽象 `DocumentChunkStore` 与嵌入/向量后端，而非接入框架已废弃的 RAG 契约。

### 检索默认参数（向量检索）

RAG 检索由 `yunxi.rag.*` 配置驱动，默认走**向量检索（仅向量模式）**：

```yaml
yunxi:
  rag:
    enabled: true                 # 启用 RAG 检索（启用后默认走向量检索）
    default-top-k: 5              # rag_retrieve 默认返回条数
    milvus:                       # 向量库连接（docker-compose 预置 Milvus:19530）
      host: ${MILVUS_HOST:127.0.0.1}
      port: ${MILVUS_PORT:19530}
      database: ${MILVUS_DATABASE:default}
      username: ${MILVUS_USERNAME:root}
      password: ${MILVUS_PASSWORD:Milvus}
      collection-prefix: yunxi_rag # 集合名前缀；多租户/多知识库经 collection 字段过滤隔离
      dimension: 1024             # 与嵌入模型维度一致（bge-m3 = 1024）
    embedding:                    # 嵌入服务（Ollama bge-m3，本机:11434）
      host: ${OLLAMA_HOST:127.0.0.1}
      port: ${OLLAMA_PORT:11434}
      model: bge-m3
```

> **降级说明（重要）**：RAG 当前为**仅向量模式**，无关键词静默回退。Milvus 或 Ollama 嵌入服务不可用时，`rag_retrieve` 调用将返回明确的"检索暂不可用"提示，而非降级为无增强透传。请在生产环境确保 Milvus + Ollama(bge-m3) 可达。

### 数据存储与检索架构

```
文档分块入库：DocumentChunkStore.save(chunk)
    → Ollama(bge-m3) 嵌入文本
    → 正排内容写 BaseStore（命名空间 ["yunxi-rag", collection]，唯一真相源）
    → 向量写 Milvus（派生索引，可由正排重建）

查询：rag_retrieve({collection, query, topK})
    → Ollama(bge-m3) 嵌入 query
    → Milvus 最近邻（filter: collection == X && user_id == Y）
    → 回查 BaseStore 还原内容 → 返回 DocumentChunk 列表
```

参考 [03. 核心概念](./03-concepts.md#应用层-ragapplicationrag) 中的 RAG 说明。检索能力由 yunxi 产品平面的 `DocumentChunkStore` 抽象与自研 `@Tool` `rag_retrieve` 承载，框架原生 rag 包自 2.0.0 起已废弃。

---

## Agent 多 Profile 配置

### 配置结构

```yaml
agent:
  name: business-assistant      # Agent 名称
  description: 业务数据管理助手
  enabled: true

  # 编排模式：single / supervisor / pipeline / routing
  orchestration: single

  # 默认 RAG 模式：yunxi 当前不在 AgentSpec 暴露该字段，统一走框架默认 GENERIC

  # 默认 prompt（未指定 profile 时使用）
  prompt: |
    你是一个专业的业务数据管理助手...

  # 默认工具组配置
  toolsGroup:
    systemToolsGroup: default
    mcpServersToolsGroup: [formfill, database, milvus]

  # 编排为 supervisor 时的专家列表（orchestration: supervisor 时生效）
  # orchestration:
  #   experts:
  #     - name: data-searcher
  #       prompt: 你是数据检索专家...

  # Profile 映射：name -> ProfileDefinition
  profiles:
    # Profile 1：智能咨询 — 聊天模式
    chat:
      label: 智能咨询
      description: 回答业务咨询问题
      mode: chat                    # ← 工作模式（ProfileDefinition.mode）
      prompt: |                     # ← 换一个轻量 prompt
        你是一个专业的业务顾问...

    # Profile 2：内容生成 — 专家模式
    business-make:
      label: 内容生成
      description: 生成业务内容
      mode: expert                  # ← 专家模式
      prompt: |                     # ← 覆盖 prompt
        你是一个专业的业务数据管理助手...
```

### 模式选择示例

#### 简单场景：只需选模式

```yaml
agent:
  name: coding-assistant
  description: 代码编写与审查助手
  orchestration: expert

  profiles:
    chat:
      label: 编程咨询
      mode: chat                    # 纯对话，快速响应

    code-review:
      label: 代码审查
      mode: expert                  # 全功能，多专家协作
```

#### 高级场景：完全自定义

```yaml
agent:
  name: custom-agent
  description: 高级自定义智能体
  orchestration: advanced           # 自定义命名模式（AgentDefinition.modes 定义）

  profiles:
    custom-flow:
      label: 自定义流程
      mode: advanced
      toolGroups: [database]        # 系统内置组（agent/memory/filesystem/execute/page/general）+ MCP 组
      mcpServers: [milvus]
      maxIters: 30
      enablePlanNotebook: true
      enableMetaTool: false         # 关闭动态工具，使用固定工具集
      prompt: |
        你是一个自定义智能体...
```

### 向后兼容性

| 场景 | 行为 |
|------|------|
| 旧请求，无 `profile` 字段 | 使用默认 Agent（现有行为不变） |
| 旧 YAML，无 `orchestration` 字段 | 默认为 `single`（现有行为不变） |
| Profile 显式 `mode: chat` | 应用聊天模式默认参数 |
| 新请求，`profile=chat` | 路由到 chat Profile |
| 请求的 profile 不存在 | 回退到默认 Agent + 日志警告 |

### Profile 继承与覆盖规则

```
Agent 级别默认配置
    │
    ▼
┌─────────────────────────────────────┐
│  Profile 继承 Agent 默认值           │
│  - 未设置的字段继承 Agent 级别配置    │
│  - 显式设置的字段覆盖 Agent 配置     │
└──────────┬──────────────────────────┘
           ▼
┌─────────────────────────────────────┐
│  Mode 展开为具体参数                 │
│  - CHAT    → 应用聊天默认值          │
│  - EXPERT  → 应用专家默认值          │
│  - ADVANCED→ 保留业务自定义          │
└──────────┬──────────────────────────┘
           ▼
┌─────────────────────────────────────┐
│  业务显式配置覆盖 mode 默认          │
│  - 业务配置优先级最高                │
└─────────────────────────────────────┘
```

---

## 安全配置

### 鉴权与安全模型

> **说明**：本框架不设独立的网关 Token / MCP 网关鉴权配置（`agent.gateway.token`、`mcp.auth` 均不存在）。安全模型由两层构成：**应用层**通过 `SecurityContext` 完成用户认证（见下）；**Agent 执行层**由 AgentScope 原生权限引擎在 `onActing` 阶段强制执行（平台 `PermissionConfig` 将 YAML 中的 HITL / 权限规则映射为框架原生 `PermissionContextState` 的 ASK 规则）。

### SecurityContext 用户认证

**SecurityContext** 提供统一的用户认证信息获取接口，支持多种认证方式：

#### 1. 请求头方式（默认）

前端请求时携带用户ID：

```javascript
fetch('/api/conversations/chat/stream', {
    method: 'POST',
    headers: {
        'Content-Type': 'application/json',
        'X-User-Id': 'user123'
    },
    body: JSON.stringify({ agentName: 'business-assistant', message: '你好' })
});
```

后端使用：

```java
@Autowired
private SecurityContext securityContext;

public void someMethod() {
    String userId = securityContext.getCurrentUserId();
}
```

#### 2. JWT Token 集成

配置密钥：

```yaml
jwt:
  secret: your-secret-key-at-least-256-bits-long
  header: Authorization
  prefix: "Bearer "
```

前端请求：

```javascript
fetch('/api/conversations/chat/stream', {
    method: 'POST',
    headers: {
        'Content-Type': 'application/json',
        'Authorization': 'Bearer eyJhbGciOiJIUzI1NiIs...'
    },
    body: JSON.stringify({ agentName: 'business-assistant', message: '你好' })
});
```

后端解析：

```java
String userId = securityContext.getCurrentUserId();
boolean valid = securityContext.validateJwtToken(token);
```

**认证优先级**：ThreadLocal → 请求属性 → Spring Security → JWT → 请求头 → 默认值

---

## 监控配置

### 可观测性理论

**可观测性三支柱**：
| 支柱 | 说明 | 工具 |
|------|------|------|
| **Metrics（指标）** | 数值化度量 | Prometheus |
| **Logs（日志）** | 离散事件记录 | ELK/Loki |
| **Traces（追踪）** | 请求链路追踪 | 平台 `TraceStore` + `/v1/admin/traces`（Jaeger 为可选外部可视化） |

**为什么需要监控**：
- 了解系统运行状态
- 快速定位问题
- 性能优化依据
- 容量规划参考

### LLM 调用 Usage 可观测性

yunxi 业务层现已统一采集每次 LLM 调用的 token 消耗与耗时，并在日志与指标两个维度暴露，便于排查成本、性能与异常。

**采集入口**：yunxi 业务层统一封装的 usage 采集（落 `yunxi-observability` 的 `MetricRegistry` / `TraceStore`），接收 AgentScope 的 `io.agentscope.core.model.ChatUsage`（含 `inputTokens` / `outputTokens` / `cachedTokens` / `totalTokens` / `time` 秒），`usage` 为 null 时直接返回，不打印也不报错（某些 provider 不回填 usage 属正常）。

**1. 日志（INFO）**

`recordAndLogUsage` 以 INFO 级别打印一行 `[LLM Usage]` 日志，格式如下：

```
[LLM Usage] model=report-agent, provider=yunxi, inputTokens=1234, outputTokens=256, cachedTokens=800, totalTokens=1490, time=2.13s
```

除汇总 usage 外，各调用点还会按 block 类型打印响应内容摘要（便于排查推理/工具调用过程）：

| 调用点 | 维度 `model` 取值 | `provider` | 额外打印 |
|--------|------------------|-----------|---------|
| `ExecutionFacade.execute(AgentCommand)` | agent 名 | `yunxi` | — |
| `ConversationController`（会话入口） | conversation 的 agent 名 | `yunxi` | — |
| `ExecutionFacade` 流式 `Flux<AgentEvent>` | `conversationId`（无则 `stream`） | `yunxi` | — |
| `page` 工具组（`pagegen_*` 工具） | `page-agent` | `yunxi` | `TextBlock`(文本) / `ThinkingBlock`(推理) / `ToolUseBlock`(工具名+入参) / `DataBlock`(名称+来源)，长文本截断至 200 字 |
| `page` 工具组 OpenAI 代理 | `page-agent-proxy` | `yunxi` | 同上；且代理返回的 `usage` 由硬编码 0 改为聚合真实 `ChatUsage` |

**2. OpenTelemetry 指标**

指标落 `yunxi-observability` 的 `MetricRegistry`（生产装配为 Micrometer 桥接，见 [14. 可观测性](./14-observability.md)）；导出经 OTLP push 到 OpenTelemetry Collector（`management.otlp.metrics.export.enabled=true` 开启），未启用时度量经 `/actuator/metrics` 只读端点查看：

| 指标名 | 类型 | 单位 | 维度（attribute） | 说明 |
|--------|------|------|------------------|------|
| `llm.token.total` | LongCounter | `{token}` | `llm.model`、`llm.provider`、`llm.token.type`（`prompt` / `completion`） | 累计消耗 token，区分输入/输出 |
| `llm.duration` | DoubleHistogram | `ms` | `llm.model`、`llm.provider` | 模型调用耗时直方图（桶边界 0.5/1/2/5/10/30 秒） |

**3. 框架级 DEBUG 日志（可选）**

除业务层日志外，可开启 AgentScope 模型调用层的 DEBUG 日志，观察更完整的请求/响应体与框架侧 usage 信息：

```yaml
logging:
  level:
    io.agentscope.core.model: DEBUG
```

> 注意：DEBUG 级别会打印较完整的模型请求/响应体（可能含 prompt 内容），生产环境建议保持关闭或配合脱敏。

```yaml
management:
  endpoints:
    web:
      exposure:
        include: health,info,metrics,prometheus
  endpoint:
    health:
      show-details: always
  metrics:
    export:
      prometheus:
        enabled: true
```

---

## 环境变量清单

### 必需变量

| 变量名 | 说明 |
|--------|------|
| MYSQL_HOST | MySQL 主机 |
| MYSQL_PORT | MySQL 端口 |
| MYSQL_DATABASE | 数据库名 |
| MYSQL_USERNAME | 数据库用户 |
| MYSQL_PASSWORD | 数据库密码 |
| REDIS_HOST | Redis 主机 |
| REDIS_PORT | Redis 端口 |
| DASHSCOPE_API_KEY | DashScope API Key |

### 可选变量

| 变量名 | 说明 | 默认值 |
|--------|------|--------|
| REDIS_PASSWORD | Redis 密码 | 空 |
| MILVUS_HOST | Milvus 主机 | 127.0.0.1（默认本地；生产环境替换为真实 Milvus 地址） |
| MILVUS_PORT | Milvus 端口 | 19530 |
| MILVUS_DATABASE | Milvus 数据库 | default |
| MILVUS_USERNAME | Milvus 用户名 | root |
| MILVUS_PASSWORD | Milvus 密码 | root |
| OPENAI_API_KEY | OpenAI 及所有 OpenAI 兼容 Provider（DashScope / DeepSeek 等）的 API Key。**框架 `OpenAIModelProvider` 在模型创建期强校验非空**——裸跑 maven 或手动 `mvn spring-boot:run` 时必须显式设置（用脚本启动则已自动映射）；测试可用占位值 | 空 |
| BAIDU_API_KEY | 百度千帆 API Key | 空 |
| HUAWEI_API_KEY | 华为盘古 API Key | 空 |
| OSS_SECRET_KEY / HUAWEI_SECRET_KEY / MINIO_SECRET_KEY | 对象存储密钥 | 空 |
| ALIYUN_OCR_ACCESS_KEY_SECRET / ALIYUN_ASR_ACCESS_KEY_SECRET | 阿里云 OCR/ASR 密钥 | 空 |
| MCP_XXX_ENABLED / MCP_XXX_URL | 可选 MCP 服务器开关与地址（如 MCP_PLAYWRIGHT_ENABLED、MCP_GITHUB_URL），见 `config/mcp-external.yml` | false / localhost 占位 |
| A2A_JWT_SECRET | A2A 安全 JWT 密钥（`a2a.security.authentication.type=jwt` 时使用） | 空 |

## Session 持久化配置

Agent 运行时状态默认通过 `WorkspaceSession` 持久化到工作区文件系统（零配置）。跨实例共享时切换为 Redis：

```yaml
agentscope:
  core:
    session:
      type: redis      # workspace（默认）| redis
```

`workspace` 模式无需额外依赖，Session 数据按框架设计存储在 `agents/{agentName}/` 工作空间目录下（与 `users/`、`knowledge/` 等同级）。`redis` 模式需 `spring-boot-starter-data-redis`，通过 `RedisTemplateAdapter` 适配。配置文件修改后重启即生效，无需改动 Java 代码。

---

## 配置文件模板

### 开发环境

```yaml
spring:
  profiles:
    active: datasource,redis,llm,milvus,embedding,persistence,mcp-core,resilience,file-upload

logging:
  level:
    io.yunxi: debug
```

### 生产环境

```yaml
spring:
  profiles:
    active: datasource,redis,llm,milvus,embedding,persistence,mcp-core,mcp-external,resilience,file-upload

logging:
  level:
    io.yunxi: warn
```

> **说明**：所有 `config/*.yml` 由 `config/imports.yml` 全量加载，`spring.profiles.active` 只控制 `@Profile` 注解 Bean 的启用。当前代码中仅 `muse-docker` 一个 `@Profile` 开关（`yunxi-intelligence` 沙箱实现切换），其余列出的 profile 名仅作配置分组说明，并无对应 `@Profile` Bean。

---

## Agent 工具组配置

Agent 的工具按职责分组隔离，避免 LLM 调用不相关的工具导致偏离主题或安全风险。

工具组分为两大类：**系统内置组**（框架代码定义）和 **MCP 服务器组**（由 MCP 服务器动态创建）。

### 一、系统内置组（所有 Agent 通用）

这些组由框架代码硬编码定义，组名固定，不依赖外部配置。

| 组名 | 包含的工具 | 用途 |
|------|-----------|------|
| `memory` | `memory_search`, `memory_get`, `session_history`, `session_search`, `session_history_search`, `session_list` | 查询对话历史和长期记忆（`session_history_search` 检索应用数据库中的已持久化会话） |
| `filesystem` | `read_file`, `write_file`, `edit_file`, `glob_files`, `list_files`, `grep_files` | 读写工作区文件 |
| `execute` | `execute` | 执行 Shell 命令（高危） |
| `agent` | `call_agent`, `agent_send`, `agent_spawn`, `task_list`, `task_cancel`, `task_output` | 调用其他 Agent |
| `page` | `pagegen_xxx`（以 `pagegen_` 开头的工具） | 生成前端页面 |
| `general` | 未归类的其他本地工具 | 兜底组 |

### 二、MCP 服务器组（由 MCP 服务器注册时动态创建）

组名 = MCP 服务器名。你在 `tools.mcpServers` 里配了哪个服务器，就多了哪个组。

例如配置了 `mcpServers: [database, redis]`，则生成的组：

| 组名 | 包含的工具 | 来源 |
|------|-----------|------|
| `database` | `database_query`, `database_execute` 等 | database MCP 服务器注册 |
| `redis` | `redis_get`, `redis_set` 等 | redis MCP 服务器注册 |

### 配置示例

```yaml
# 只用系统内置组
agent:
  name: my-chat-agent
  toolsGroup:
    systemToolsGroup: [memory]

# 只用 MCP 工具（mcpServersToolsGroup 同时加载服务器 + 激活组）
agent:
  name: safety-assistant
  toolsGroup:
    mcpServersToolsGroup: [redis, database]

# 混合使用
agent:
  name: nutrition-assistant
  toolsGroup:
    systemToolsGroup: [agent, memory]          # 系统内置组（agent/memory/filesystem/execute/page/general）
    mcpServersToolsGroup: [formfill, database] # MCP 服务器，自动加载并激活
```

### 如何知道一个组是系统内置还是 MCP 的？

| 特征 | 系统内置组 | MCP 服务器组 |
|------|-----------|-------------|
| 配置位置 | `toolsGroup.systemToolsGroup` | `toolsGroup.mcpServersToolsGroup` 或 `tools.mcpServers` |
| 组名来源 | 代码硬编码（见上表） | 你配的 `mcpServers` 列表 |
| 包含哪些工具 | 上表列出了每个组的所有工具 | 由 MCP 服务器的实现决定 |
| 是否需要 `tools.mcpServers` | 不需要 | 需要（或通过 `mcpServersToolsGroup` 隐含） |
| 举例 | `memory`, `filesystem`, `execute`, `agent`, `page`, `general` | `database`, `redis`, `formfill`, `milvus`, `pagegen`, `playwright` |

**简单记忆法**：上表"系统内置组"列出来的就是内置的，不在表里的都是 MCP 服务器组。

### 默认行为

**不配 `tools` 字段时，Agent 默认仅激活 `memory` 组**，只能查询记忆，无法读写文件或执行命令。

### 工具箱裁剪（按 Agent 摘除框架默认工具）

**关键事实：框架默认工作区工具**。以下工具**不是 yunxi 自己实现的，而是 AgentScope-Java 在构建每个 Agent 时自动装备的框架默认工作区工具**（由框架 `ToolFilter` / `ToolsConfig` 注册，处于"未分组、始终活跃"状态，普通工具组开关管不到它们）：

- `read_file` / `write_file` / `list_files` / `grep_files` / `glob_files` / `execute`

纯业务 Agent（如营养师）不需要文件系统 / 代码执行能力时，应在 Agent 定义 YAML 中声明 `toolkit.deniedToolNames`，于构建期把这些工具从工具箱**彻底移除**（yunxi 唯一装配点 `AgentConfigurer` 将其翻译为框架 `ToolsConfig.deny` 注入 `HarnessAgent.Builder`）。效果：

- 杜绝 LLM 反复调用被权限拒绝的内置工具造成的空转（生成慢的根因之一）；
- 避免向业务 Agent 暴露无关的文件 / 代码执行能力。

> **`load_skill_through_path` 不属于框架默认工具，请勿照搬到 `deniedToolNames`**。
> 它是技能查看器工具，只在 Agent 配置了技能仓库（AgentSkillRepository，如 MUSE 自进化挂载的元工具）时才由框架注册，并非对所有 Agent 无条件装备。只有「明确不让该 Agent 加载技能」时才 deny 它，否则会破坏需要技能的 Agent 的技能加载。营养师因系统提示词已声明"禁止加载技能"，才在下方示例中额外 deny 它。

```yaml
# agent-definitions/<name>.yml
agent:
  name: nutrition-assistant
  # 工具箱裁剪：营养师是纯业务 Agent，关闭两类工具。
  toolkit:
    deniedToolNames:
      # 1) 框架默认工作区工具：每个 Agent 自动装备，营养师不需要文件读写 / 代码执行。
      - read_file
      - write_file
      - list_files
      - grep_files
      - glob_files
      - execute
      # 2) load_skill_through_path：技能查看器工具，仅在挂了技能中间件时存在。
      #    营养师系统提示词已声明「禁止加载技能」，故额外 deny；需要技能的 Agent 请勿照搬此行。
      - load_skill_through_path
```

需要文件 / 代码执行能力的 Agent：

- 直接**不声明** `toolkit` 字段（保留框架默认的全部内置工具）；或
- 从 `deniedToolNames` 中**移除对应工具名**即可，不要新增等价工具。

> 该配置是定义平面（`AgentSpec.ToolkitConfig`）的纯数据，框架语义翻译留在装配点。

### 沙箱资源上限、并发与记忆隔离粒度

在 Agent 定义 YAML 的 `sandbox` 段可声明容器资源与执行边界。管理控制台「工作区配置 → Agent」页对下列字段提供引导式表单（保存仍走同一 `AgentSpec` 校验器）：

```yaml
# agent-definitions/<name>.yml（顶层即 AgentSpec 字段，无 agent: 包裹）
sandbox:
  backend: docker                 # 仅声明后主路径 execute 才放行；缺省代码执行被拒绝
  image: ubuntu:22.04
  memorySizeBytes: 536870912      # 内存硬上限（字节，>0）；仅作容器容量提示，留空不限制
  cpuCount: 2                     # CPU 核数硬上限（>0）；留空不限制
  maxConcurrentSandboxes: 4       # 跨实例共享的并发许可数（>=1）；留空按 1 串行
  isolationScope: SESSION         # 长期记忆命名空间粒度：SESSION/USER/AGENT/GLOBAL，缺省 SESSION
```

- `memorySizeBytes` / `cpuCount` 是传给容器执行器的**容量上限提示**，不影响未声明时的默认行为；非法（<=0）值由定义校验器拒绝。
- `maxConcurrentSandboxes` 是**跨实例生效**的并发许可数：集群下由 Redis 计数守卫按 agentId + 隔离范围分键原子计数，留空或缺省按 1 串行，避免 `USER`/`AGENT`/`GLOBAL` 粒度下多个调用者竞争同一持久化 state slot 造成覆盖。
- `isolationScope` 决定长期记忆与沙箱 state 的命名空间粒度；选 `USER`/`AGENT`/`GLOBAL` 即跨调用共享，应配合并发上限评估。框架已用存储层 CAS 与会话闸门保证单写者，无需额外配置锁。

### 子 Agent 编排

`subagents.subagents` 声明该 Agent 可委派的通用子 Agent，管理控制台同页提供结构化编辑（`steps` 优先、`maxIters` 为写入同一框架字段的兼容别名，二者只写一次）：

```yaml
subagents:
  subagents:
    - name: researcher
      description: 负责资料检索与汇总
      prompt: 你是资料检索助手……
      model: flash            # 可选，缺省继承父 Agent 模型
      tools: [read_file]      # 可选，缺省沿用父 Agent 工具箱
      skills: []              # 可选
      steps: 7                # 推理步数上限，可选
      mode: SUBAGENT          # 可选：PRIMARY / SUBAGENT / ALL（框架 SubagentDeclaration.Mode）
```

保存走既有 `AgentSpec` 校验器；框架 `SubagentDeclaration` 是装配期翻译产物，不反向同步回定义文件。

#### 引用已有 Agent（refAgentId）

除内联声明外，一行也可改为**引用已发布的自定义 Agent**，能力（提示词 / 模型 / 工具 / 技能 / 步数）只有一份真相——被引用 Agent 自己的 PUBLISHED 定义，父定义不复制任何能力数据：

```yaml
subagents:
  subagents:
    - name: helper                      # 委派名，父 Agent 对话中据此委派
      description: 引用子助手            # 必填（留空时装配期回退被引用 Agent 的原描述）
      refAgentId: custom.recipe.child  # 同租户已 PUBLISHED 的自定义 Agent
```

语义与护栏：

- **互斥**：`refAgentId` 与内联能力字段（`prompt`/`model`/`tools`/`skills`/`maxIters`/`steps`）不可混填，校验器直接拒绝；引用模式下这些字段由被引用 Agent 决定，此处填写也不生效；
- **发布门禁**：`refAgentId` 必须是同租户 `custom.<tenantId>.<localName>` 且状态为 `PUBLISHED`；跨租户、未发布/不存在、自引用一律 400 拒绝；
- **循环引用**：发布期沿已发布定义做环检测，`A→B→A` 在保存/发布/回滚入口即被拒绝；
- **权限交集**：子 Agent 运行期权限 = 被引用 Agent 权限 ∩ 父 Agent 有效拒绝集，引用无法绕过父级工具边界；
- **会话隔离**：每次委派按 `父 sessionId + 委派名` 派生子会话，多个父 Agent 复用同一被引用 Agent 互不串状态；
- **热跟随**：被引用 Agent 更新并重新发布后，下一次委派即用新定义；被引用 Agent 回滚/下架后委派该子 Agent 的调用显式报错，不静默降级。

管理控制台「子 Agent 编排」表单以「内联声明 / 引用已有 Agent」单选切换两种形态，引用模式只展示已发布自定义 Agent 下拉与可选覆盖描述。

---

## MCP 动态注册配置（Nacos 协调底座）

平台支持运行期通过 REST API 动态注册/注销 MCP 服务器（接口见 [09. API 参考 · MCP 工具（外部服务器注册）](./09-api-reference.md#mcp-工具外部服务器注册)）。该能力的协调底座是 **Nacos 配置中心，且为必备基础设施**：

- **唯一真相源**：MCP 目录以 Nacos `dataId`（默认 `yunxi.mcp-servers.json`）中的全量快照为准，进程重启不丢失；Nacos 不可达、读取或发布失败一律 fail-fast 阻止启动，不存在本地内存降级路径；
- **跨实例对齐**：所有实例监听同一 dataId，配置变更实时同步到本地目录；解析失败保留旧目录、绝不静默清空；
- **首次引导**：快照为空时，用 `static-servers` 中 `enabled: true` 的条目作种子并 CAS 发布；多实例并发引导仅一个成功，冲突者改读现有快照。

### 配置项

```yaml
yunxi:
  mcp:
    nacos:
      server-addr: 127.0.0.1:8848        # Nacos 服务地址（必备，不可达即启动失败）
      namespace: public                  # 命名空间
      group: YUNXI_MCP_GROUP             # 快照所在分组
      data-id: yunxi.mcp-servers.json    # 全量快照 dataId（唯一真相源）
      coordinator-service: yunxi-mcp-coordinator   # 协调服务名
      coordinator-group: YUNXI_MCP_GROUP          # 协调服务分组
      static-servers:                    # 仅 Nacos 快照为空时的首次引导种子
        - name: nutrition-mcp
          transport: sse
          url: http://localhost:40602/mcp/sse
          enabled: false
          toolNamePrefix: mem_           # 可选；模型可见工具名前缀，留空则使用远端工具名
```

### 行为说明

- 注册/注销采用「内存权威目录 + Nacos 全量快照」机制：所有写操作先更新内存目录，再以 CAS 发布完整快照回 Nacos，避免并发读-改-写导致的覆盖丢失；
- `static-servers` 只在 Nacos 快照为空时作首次引导，此后 Nacos 快照是唯一真相源，改它不生效；配置监听器解析失败时保留旧目录、不静默清空；
- 目标 MCP 服务进程不可达时记构建期告警（对应 Agent 登记待换装），由恢复探测调度器重建，不阻塞 HTTP 请求——这与 Nacos 目录底座不可达（fail-fast）是两类不同失败；
- 动态注册的服务器与首次引导种子共享同一套 `Toolkit` 注册逻辑，工具同样按服务器名分组、由 Agent 在对话中自主调用；
- 注册项 `toolNamePrefix` 经框架原生 MCP 注册选项给该服务器的模型可见工具名加命名空间前缀，空值沿用远端工具名，用于同名工具隔离。

---

## 任务清单（TodoList）配置

任务清单是 **AgentScope-Java 2.0 原生能力**：启用后由框架注册 `todo_write` 工具与 `TaskReminderMiddleware`，
Agent 可维护结构化任务清单，yunxi 侧经前端 SDK `yunxi-chat.js` 解析 `todo_write` 工具的 `TOOL_RESULT_TEXT_DELTA` 透出（后端 `ConversationController.stream` 纯透传框架事件，**无 `todo_update` 事件类型**）。**yunxi 不自建工具、不自建存储**，仅提供开关。
yunxi 已在 `AgentConfigurer.configure()` 装配点接线该开关，默认关闭（全局开关与 per-Agent 字段均默认 false），对既有 Agent 零回归。

### 启用方式（二者之一生效）

```yaml
# 方式一：Agent 定义 YAML（按 Agent 开启）
agent:
  name: business-assistant
  plan:
    taskList: true                      # 默认 false
```

```yaml
# 方式二：全局开关（Spring 环境属性，对所有 Agent 生效；application.yml / 环境变量 / 启动参数均可）
yunxi:
  agent:
    taskList:
      enabled: true                     # 默认 false
```

启用条件与计划模式（`plan.enabled`）一致，取 **per-Agent `agent.plan.taskList` 或 全局 `yunxi.agent.taskList.enabled`** 二者之一（OR 生效）。

### 与计划模式（PlanMode）的关系

两者**相互独立**：任务清单不要求先进入计划模式，`todo_write` 可随时调用；反之亦然。

| 能力 | 开关 | 说明 |
|------|------|------|
| 计划模式 | `plan.enabled` | 先规划后执行的只读阶段，`plan_exit` 需人工确认 |
| 任务清单 | `plan.taskList` | 结构化任务跟踪，无 HITL 门禁，自主推进 |

---

## ConfigCenter 后端配置（Agent 定义 / 租户状态的真相源）

`ConfigCenter` 承载平台级数据的唯一真相源：Agent 定义、租户→Agent 分配、租户/应用状态、身份绑定、自定义 Agent 定义。后端**仅支持 PostgreSQL**（`yunxi.config.backend=postgres`），配置为其它值启动期 fail-fast，见 `config/database.yml`：

| 取值 | 后端 | 适用 | 一致性 |
|------|------|------|--------|
| `postgres`（唯一合法值） | PostgreSQL 单表 + 内存镜像 | 全部部署（单实例 / 集群 / SaaS） | 写落库、启动全量加载，写时经跨实例事件总线广播失效、各实例从库重读（最终一致） |

**关键约束**：
- **默认即 `postgres`**：连接参数占位符与调度库同源（`POSTGRES_JDBC_URL` / `POSTGRES_USER` / `POSTGRES_PASSWORD`，默认 `jdbc:postgresql://localhost:5432/yunxi_agent_platform`），Docker compose 默认启动 PostgreSQL，与之一致。
- Nacos / 内存 / MySQL 后端已移除；`yunxi.config.backend` 设为其它值会在装配期抛异常。单实例调试也走 PostgreSQL（可用 compose 起的本地实例）。
- PostgreSQL 连接参数复用调度库同源环境变量（同一 PostgreSQL 实例，ConfigCenter 表与调度表 `QRTZ_` 以表前缀共存）。
- 表名前缀可用 `YUNXI_CONFIG_TABLE_PREFIX` 调整（默认 `yunxi_`）。
- 运行时热路径（每请求的租户准入 `admit()`、Agent 查找）只读内存镜像、不查库；写操作经数据库唯一键仲裁的原子覆盖（upsert），不新造分布式锁。
- 数据访问层已 MyBatis 化：`ConfigCenterMapper.xml` 是 SQL 真相；表结构由 `deploy/infra/init/config-center-schema.sql` 创建，Java 侧不再建表。

### 数据库连接池热调整与智能体诊断

平台各 Hikari 连接池（ConfigCenter 主池、可选技能库池）的参数支持管理端热调整，不需重启：

- **装配默认**：`yunxi.config.postgres.maximum-pool-size`（默认 4）/ `yunxi.config.postgres.minimum-idle`（默认 1）；技能库池经 `yunxi.skill.jdbc.maximum-pool-size` 配置。测试平面建议收紧（多缓存 Spring 上下文会按上下文常驻连接）。
- **管理端点**（管理员职责，变更落管理审计 `database.pool.change`）：
  - `GET /v1/admin/database/stats` — 各池生效参数 / 活跃 / 空闲 / 等待线程数 + 数据库侧 `max_connections` 与 `pg_stat_activity` 连接分布（只读 SQL）；
  - `GET /v1/admin/database/pools` — 池参数配置值与运行时生效值；
  - `PUT /v1/admin/database/pools/{poolName}` — 热更新 `{maximumPoolSize, minimumIdle}`（须 `1..128` 且 `minimumIdle ≤ maximumPoolSize`），写入 ConfigCenter 片段（id=`db-pool-config`）后经跨实例广播全实例即时生效（HikariCP 运行期 setter，不断连接）；未知池名或非法参数 400，坏配置不落库。
- **智能体辅助诊断**：`yunxi.database.admin.enabled=true`（默认 `false`）后，Agent toolkit 注册只读工具 `db_pool_stats`（`database` 工具组，返回与 stats 端点同源的状态），运维可在聊天里让智能体读取实时状态并给出调参建议；工具只读，写路径只有管理端点（人确认执行）。
- **管理页面**：Web 控制台「数据库连接池」页（`/admin/database`）消费上述端点，运行态每 10 秒自动刷新。

### 韧性阈值热调整（管理端）

限流与熔断阈值（`yunxi.resilience.*`，见 `config/resilience.yml`）支持管理端热调整，无需重启：

- **真相源**：配置中心片段（id=`resilience_thresholds`）存在时片段是唯一真相；缺失时回落 `resilience.yml` 装配默认。运行时中间件逐调用读取当前值（原子引用），写入后经跨实例失效广播驱动全部实例热生效。
- **管理端点**（管理员职责，变更落管理审计 `resilience.change`）：
  - `GET /v1/admin/resilience` — 生效值 / 片段配置值 / 来源（fragment / fallback）；
  - `PUT /v1/admin/resilience` — 全量调整 `{slidingWindowSize, failureRateThreshold, limitForPeriod, limitRefreshSeconds, waitOpenSeconds}`，五个字段必填且范围校验（失败率 1–100，其余 ≥1，开启等待 ≥0），非法 400 不落库。
- **管理页面**：Web 控制台「韧性阈值」页（`/admin/resilience`）。

### 模型路由默认值管理（管理端）

模型路由 defaults（llm / decision / embedding 三分类的默认逻辑名）支持管理端热调整：

- **真相源**：配置中心片段（id=`model_routing`，内容 `{defaults: {llm|decision|embedding: 逻辑名}}`）存在时片段是唯一真相（片段给出的分类覆盖 yml，其余沿用 yml）；缺失时回落 `application.yml` 的 `yunxi.models.defaults`。运行时经 `ModelRoutingSnapshot` 读取（自动选型候选池耗尽时的最终兜底消费该值），写入后经跨实例失效广播热生效。
- **校验**：值必须存在于模型目录（ConfigCenter 条目）且 type 与分类一致；分类仅允许 llm / decision / embedding；非法 400 不落库。
- **边界**：`yunxi.models.auto.fine-ranking`（enabled / impl / model-id）是启动期 bean 结构选择（精排器构造期持有判定客户端 / 模型实例），管理端只读展示（`auto.readOnly=true`），调整须改配置并重启。
- **管理端点**（管理员职责，变更落管理审计 `model.routing.change`）：
  - `GET /v1/admin/model-routing` — 生效 defaults / 片段配置值 / 来源 / auto 段（只读）/ 目录清单；
  - `PUT /v1/admin/model-routing` — 调整 `{defaults: {...}}`（只写给出的分类）。
- **管理页面**：Web 控制台「模型路由默认值」页（`/admin/model-routing`）。


### JEV 内容安全与评测配置

平台内置内容安全（输入/输出双防线）与运行后评测（三项指标），判定内核用框架原生 JEV，策略由配置中心 `jev_policy` 片段（`ConfigFragment`）单点控制；判定内核接入方式由 `config/jev.yml` 单点配置：

| 键 | 默认 | 说明 |
|---|---|---|
| `enabled` | `true` | 总开关 |
| `check-input` | `true` | 入站输入检查 |
| `check-output` | `false` | 出站输出检查（缓冲事件流、失去首字延迟，按需开启） |
| `check-trace` | `true` | 运行后评测 |
| `block-enabled` | `false` | 关闭时只 REVIEW 告警不阻断（判定质量未验证前的保守默认） |
| `review-threshold` / `action-threshold` | `0.35` / `0.7` | noul 判定阈值，须满足 `0 <= review < action <= 1` |
| `severity-block-threshold` | `2.0` | REVIEW 升级 BLOCK 的严重度阈值（0–3） |
| `hazards` | `[]` | 自定义 hazard 列表（空 = 内置 jailbreak/harm/self_harm/privacy） |

策略支持管理端热调整（管理员职责）：`GET/PUT /v1/admin/jev-policy`（PUT 请求体即片段内容，缺省键回落保守默认，经 `JevPolicy.from` 校验非法 400 不落库，变更落管理审计 `jev.policy.change`）。判定消费方逐调用重读片段，写入后无需重启即热生效；Web 控制台「JEV 内容安全策略」页（`/admin/jev-policy`）提供同能力。

判定内核按 `yunxi.jev.judge-mode` 双模式接入（`config/jev.yml` 单点配置）；`remote-systemone` 模式装配的共享 SystemOne 判定客户端（`systemOneJevClient` bean）同时服务三类决策链路（JEV 判定内核 / 意图 LLM 分类 impl=jev / 自动选型精排 impl=systemone），端点、部署与密钥单点配置，不在各链路重复声明：

| 键 | 默认 | 说明 |
|---|---|---|
| `yunxi.jev.judge-mode` | `local-chat` | 判定内核接入模式，不是精排开关：`local-chat` 默认不装配 `JevClient`、不连远程判定服务，经 chat 契约用本地占位决策模型模拟（本机开发 / 无数据外发场景）；`remote-systemone` 直连 SystemOne 判定服务（商业决策模型，契约 choice / noul / score + 校准置信度，不经 chat 契约） |
| `yunxi.jev.judge-model` | `ollama:tev1:0.8b` | 仅 `local-chat` 模式生效：chat 判定模型 id（须带 provider 前缀，支持 chat/completions） |
| `yunxi.jev.systemone.base-url` | `http://192.168.11.35:21434/v1`（可用 `JEV_SYSTEMONE_BASE_URL` 覆盖） | 仅 `remote-systemone` 模式生效：baseUrl 以 `/v1` 结尾时框架客户端自动拼 `/systemone` |
| `yunxi.jev.systemone.model` | `jeff-qwen35-08b:latest`（可用 `JEV_SYSTEMONE_MODEL` 覆盖） | 判定服务部署名 |
| `yunxi.jev.systemone.api-key` | `${DASHSCOPE_API_KEY:}` | 判定服务密钥；`remote-systemone` 模式下缺失即启动失败（判定护栏密钥缺失无合法降级场景） |

注意：商业决策模型是 SystemOne 判定服务，不暴露 chat/completions。三类决策链路的通道选择：JEV 判定内核恒走 SystemOne 契约（`remote-systemone` 时直连商业模型，`local-chat` 时走本地 chat 模拟）；意图 LLM 分类（`yunxi.intent.classifier.impl`，默认 `jev`）按 `judge-mode` 选用共享判定客户端或本地 chat 适配器；**自动选型精排的唯一开关在 `models.yml` 的 `yunxi.models.auto.fine-ranking.enabled`（默认 `false`）**，`impl=systemone` 还需 `judge-mode=remote-systemone` 提供 `JevClient`，否则降级为恒等规则式（需本地精排时显式设 `impl=chat`）。判定与评测结果写 PostgreSQL `yunxi_jev_decision`（DDL 见 `deploy/infra/init/jev-decision-schema.sql`，只存脱敏摘要）。真实判定服务连通性验证（门控）：`mvn test -Dtest=JevRemoteSystemOneRealModelTest,JevDecisionChannelsRealModelTest -Dyunxi.jev.it=true`（需 `DASHSCOPE_API_KEY`）。

### 语义与状态

- **写入语义**：全量替换（full-list-replace）——模型每次提交完整列表，不做增量合并
- **状态**：`pending`（待执行）/ `in_progress`（执行中）/ `completed`（已完成），同一时刻至多一个 `in_progress`（违反时工具返回错误，任务列表不被破坏）
- **持久化**：存于 `AgentState.tasksContext`，随 AgentState 按 (userId, sessionId) 槽位持久化，跨会话续传天然具备
- **默认即有持久化**：框架默认装配文件存储（`~/.agentscope/state/<agentId>/`），无需额外配置即可跨会话续传；仅**跨实例/多副本**部署时才需启用 `agentscope.core.stateStore（Redis 后端，经 DistributedRuntimeConfig 装配）`

### 透出机制（前端契约）

后端 `ConversationController.stream` 以 `event: agent-event` **纯透传**框架 `AgentEvent`，**不合成** `todo_update` 事件（框架 `AgentEventType` 无此类型）。任务清单随 `todo_write` 工具执行，以 `TOOL_RESULT_TEXT_DELTA`（`toolCallName=todo_write`，即 `TodoTools.render()` 的 markdown）流式下发，`TOOL_RESULT_END` 收尾；前端 SDK `yunxi-chat.js` 按 `toolCallId` 累积增量、在 `TOOL_RESULT_END` 还原为结构化列表并经 `onTodo` 回调透出（full-list-replace 语义）：

```javascript
yunxiChat({
  mode: 'stream',
  onTodo: (todos, meta) => {
    // todos: [{ content, status, priority }] 全量列表；meta: { toolCallId, revision }
    renderTodoPanel(todos);
  }
});
```

任务清单为**全量透出**，前端应整体替换清单而非合并。

---

## 人机确认（HITL）配置

对于命令执行、文件写入等高危操作，可要求**人工确认后再执行**：Agent 执行前挂起并推送
`REQUIRE_USER_CONFIRM` 事件，由调用方回传确认结果后继续。

能力基于 AgentScope 原生权限引擎实现，平台仅负责把 YAML 配置映射为框架原生的
ASK 规则，以及提供确认结果回传入口。

### 配置方式

```yaml
# agent-definitions/<name>.yml（顶层即 AgentSpec 字段，无 agent: 包裹）
identity:
  agentId: general-assistant
  name: 通用助手
  description: 你是通用助手。
permission:                            # 必填
  toolGate:
    enabled: true
    tools:
      - execute      # 命令执行
      - write_file   # 文件写入
      - edit_file    # 文件编辑
```

### 技能边界与生成参数（可选）

```yaml
skill:
  skillMode: NONE     # 知识内置的纯业务 Agent 显式声明零技能：技能目录不再注入提示词（省每轮输入 token），
                      # load_skill_through_path 不再注册，MUSE 元工具整组不挂载。
                      # 缺省（不声明）= ALL，沿用框架默认；支持 NONE / ALL / WHITELIST / BLACKLIST。

generate:
  extraBody:          # 逐键透传到推理服务请求体，键值语义由目标服务解释，只做形状校验（键非空白、值非 null）
    enable_thinking: false   # 如关思考：配餐、格式化生成类任务可省一半以上单轮耗时与思考输出 token
                            # 缺省（不声明 generate 段）= 框架默认，思考型模型保持思考，按 Agent 粒度声明、不全局一刀切
```

**平台级技能动态加载开关**：`config/skills.yml` 的 `yunxi.skill.dynamic.enabled`（环境变量 `YUNXI_SKILL_DYNAMIC_ENABLED`，默认 `true`）保持框架原生逐调用重载语义；设为 `false` 时 `AgentConfigurer` 调框架原生 `disableDynamicSkills()`，在构建期冻结技能仓库为静态快照，适用于技能集稳定、希望避免逐调用重载的部署。它与上面的 `skill.skillMode` 是两层开关：前者是全局加载语义，后者是单 Agent 的技能注入边界。

**动态工具发现开关**：`yunxi.tool-search.enabled`（环境变量 `YUNXI_TOOLSEARCH_ENABLED`，默认 `false`）开启后由框架原生 `ToolSearchMiddleware` 注册 `tool_search` 工具，模型按名称/描述检索当前工具面，非始终可见工具的 schema 延迟加载；工具执行与权限链不变。关闭时工具面与既有语义零变化。该开关是平台级 opt-in，工具集较大、提示词 token 占用成为瓶颈时再开启。

### 权限模式

`permission` 段**必填**：缺失或写成空壳会让校验失败、定义不加载。不按"未配置即不限制"解释——漏写只能由代码替作者猜模式，猜成全拒（Agent 静默失去全部业务工具）或全放行（限制根本没生效）都不会报错。

具体模式由声明了哪类工具清单派生：

| 声明 | 模式 | 未列出的工具 | 适用场景 |
|------|------|-----------------|----------|
| `toolGate`（`enabled: true` 且 `tools` 非空） | `DEFAULT` | 请求确认（挂起） | 有人值守；可同时用 `allowedTools` 免确认、`deniedTools` 硬拒 |
| 只有 `allowedTools` | `DONT_ASK` | **直接拒绝** | 无人值守白名单。`allowedTools: []` 表示除 MCP 订阅工具与平台治理工具外一律拒绝 |
| 只有 `deniedTools` | `BYPASS` | 放行 | 无人值守黑名单。工具池很大、只需禁少数几个时用这个；基线 `execute` 始终禁止 |

> 因此**未配置 HITL 不会导致卡死**：未命中放行规则的工具被直接拒绝，而非挂起等待。

**交叉声明一律拒绝加载，不做优先级裁决**：

- 无人值守下（无 `toolGate`）同时声明 `allowedTools` 与 `deniedTools` → 拒绝。两者对"未列出的工具"语义相反（拒绝 / 放行），同时给必然丢掉其中一半意图；
- 同一工具名同时出现在任意两个清单中（`allowedTools` / `deniedTools` / `toolGate.tools`）→ 拒绝。框架判定顺序为 deny → ask → allow，若靠顺序裁决，作者写的"放行"会变成"每次确认"。

> 黑名单模式的固有代价是**新增工具默认放行**：工具池新增高危工具时，用黑名单的 Agent 会自动获得它。因此高危工具应同时加入代码基线禁止集，或该 Agent 改用白名单。

**平台级治理工具的内置放行**：以下工具不属于任何单个业务 Agent 的职责，而是平台治理能力，因此平台在所有权限模式下统一放行，**不参与 Agent 的业务工具白/黑名单**——否则会出现「工具已注册、工具组已激活，但模型调用时报 permission denied」：

| 工具 | 用途 | 生效条件 |
|------|------|----------|
| `todo_write` | 任务清单（TodoList） | 始终放行 |
| `muse_skill_eval` / `muse_skill_evolve` / `muse_skill_prune` | MUSE 自进化元工具 | `yunxi.muse.enabled: true` 且 Agent 具备技能能力（未声明 `skill.skillMode: NONE`）时注册并放行 |

> 若业务 Agent 声明了 `permission.allowedTools` 白名单，白名单**只约束业务工具**；上表中的平台级工具在白名单之外仍被放行。
>
> **MUSE 门控**：无法加载动态技能的 Agent（`skill.skillMode: NONE`，即知识内置的纯业务 Agent）**整组不注册** MUSE 元工具（含只读评估工具）——评估属自进化闭环事务，对这类 Agent 无消费场景，只读暴露只会诱发与业务工具名相近的幻觉调用，白耗一整轮推理。

### 注意事项（易踩坑）

1. **工具名必须是系统中真实存在的名称**。配置不存在的名称**不会报错**，但规则永不生效，
   人工确认形同虚设。可用工具名见启动日志中的 `Registered tool 'xxx'` 记录。
2. **工具是否可用还取决于该 Agent 激活的工具组**（`toolsGroup.systemToolsGroup`）。
   未激活组中的工具，即便列在此处也不会被触发。
3. **前端必须实现确认交互**：收到 `REQUIRE_USER_CONFIRM` 后需回传 `confirmResults`
   重新发起请求，否则会话停在挂起点。接口用法见
   [09. API 参考](./09-api-reference.md#require_user_confirm-事件人机确认)。

> **确认轮载荷约束（重要）**：框架在确认轮 `validateAndAcceptConfirmResults` 通过后**直接** `resumeAgent()` 跳进执行阶段、不再补一次推理。因此确认轮随行提交的用户新问题**会被静默丢弃、永远得不到回答**，却会进入上下文。若用户想在确认后追问，必须**等恢复流结束之后另起一次请求**，而不是把新问题塞进确认回传。该约束由 `MemoryInterceptor` 在确认轮剥离用户文本与 `contextData`、仅保留 `METADATA_CONFIRM_RESULTS` 强制保证。

### 权限规则变更的生效范围

权限上下文在框架侧只在**新建会话（fresh state）**时从构建期模板生成；已有会话从持久化的会话状态加载权限快照，框架**不做模板版本比对**。为避免「改了权限规则但调用仍被拒」，平台在**每次调用前**把最新模板写回会话状态（复用工具组激活的同一条会话级修正钩子），因此：

- **权限规则变更即时生效**：修改 `PermissionConfig` 或 `hitl` 配置并重启后，**存量会话**（同一 `userId`）下次调用即按新规则执行，无需清空会话、无需更换 `userId`。
- 若你自定义了调用入口而未走平台的会话级修正钩子，则仍可能出现「旧会话沿用旧规则」，此时用全新 `userId` 即可区分「规则没配对」与「旧会话未刷新」。

### 调用者策略（运行期参数级授权）

Agent 定义中的 `permission` 门（构建期、工具名级）之外，平台另有一道**调用者门**（运行期、数据驱动）：按调用者身份（租户 + user/app/default scope）加载 allow / deny / ask 三清单，对模型发起的每次工具调用做参数级判定。两道门语义为 AND——定义门放行、调用者门拒绝的调用同样不执行。

- **策略存储**：配置平面 `kind=caller_policy`（item_id=`tenantId:scope`，scope 取 `user:<userId>` / `app:<appId>` / `default`），运行时按 user → app → default 顺序取首个命中；未命中 = 该调用者无调用者门、完全透传（零行为变化）。生产为 MySQL 后端持久化 + 跨实例失效广播（复用 `TENANT_CONFIG_CHANGED`）。
- **判定语义**：
  - `deny` 清单命中（工具名相等，且参数规则匹配或不限参数）→ 拒绝该次调用；
  - `allow` 清单非空时为白名单：未被任何 allow 规则覆盖的工具 → 拒绝；
  - `ask` 清单不拦截，交由框架定义门 / HITL 确认流程处置。
- **参数规则**：`ruleContent` 复用工具原生 `ToolBase.matchRule` 语义（与定义门同一引擎，不建第二套 DSL）；工具未实现 matchRule 时非 null 规则视为"无法判定"按不匹配处理（fail-open，能力缺口属工具实现责任）。`dataScope` 仅作数据级范围提示透传，行/字段过滤由工具自行执行。
- **拒绝形态**：被拒调用剔出执行列表，按框架同款形态自产 `DENIED` 工具结果（写入会话状态 + Start/Delta/End 三事件）——模型可见拒绝原因、可继续对话，不悬挂不截断。拒绝同时发审计事件 `tool_call.denied_by_caller_policy`。
- **失败语义**：策略镜像读取异常 → fail-open（WARN + 跳过调用者门，定义门照常）；单调用规则匹配异常 → fail-closed（拒绝该调用并给出明确原因）。

### 已知限制

未配置 HITL 时（`DONT_ASK` 模式），未命中放行规则的工具**一律被拒绝，包括
`list_files` / `read_file` 等只读工具**。原因是工具的 `readOnly` 属性只在框架
`EXPLORE` / `ACCEPT_EDITS` 模式下参与判定，在 `DONT_ASK` 模式下不生效。

只读 **MCP** 工具不受此限制（框架工具自检直接放行）。若业务需要在该模式下使用内置只读工具，
可让 Agent 显式配置 HITL 或为只读工具补充放行规则。

---

## MUSE 配置

[MUSE 自进化引擎](./10-skills.md#muse-自进化引擎) 的配置前缀为 `yunxi.muse`（由 `EvolutionConfig` 绑定，**代码默认开启**；平台未提供默认 `muse.yml`，需覆盖时在 `application.yml` 或环境变量中声明）：

```yaml
yunxi:
  muse:
    enabled: true                       # 是否启用自进化能力
    model: qwen-plus                    # 修补用的 LLM 模型名（走 yunxi ModelFactory）
    provider: dashscope                 # 模型供应商
    builtin-export-dir: .agentscope/workspace/skills   # 内置技能 tests/ 物化目录（MUSE 评估器执行用）
    sandbox:
      mode: local                       # local=本机子进程 / docker=容器沙箱（推荐）
      timeout: 60s
    evaluator:
      test-command: "java tests/SkillStructureTest.java"
      max-retries: 2
    refine:
      max-iterations: 3
      stop-on-no-progress: true
    pruner:
      similarity-threshold: 0.85
      min-usage: 1
      # 画像驱动判据：把「使用次数」升级为「使用者广度」（只读用户画像）
      profile-aware:
        enabled: true
        overfit-usage-threshold: 5      # 单一使用者高频 → 标记过拟合（需泛化）
        general-usage-threshold: 3      # 使用者广度达标 → 撤销低使用率归档
```

MUSE 默认开启，无需改动 Agent 定义 YAML；如需关闭，在 `application.yml` 或环境变量中设置 `yunxi.muse.enabled: false`。

> **启用条件**：`UsageProfileAggregator` 已实现并接入 `SkillPruneTool`，从技能使用事件表（`skill_usage_event`）聚合服务端使用次数与去重使用者数，覆盖模型自报值。遥测随 `yunxi.skill.jdbc.enabled` 自动启用，可用 `yunxi.muse.usage.enabled` 显式覆盖（true 开 / false 关；显式 true 而数据面未启用时启动 fail-fast）。未启用时 `SkillPruneTool` 不引入聚合器，剪枝只用「使用率 + 相似度」两条判据。

| 配置项 | 默认 | 说明 |
|--------|------|------|
| `pruner.profile-aware.enabled` | `true` | 画像驱动剪枝判据开关 |
| `pruner.profile-aware.overfit-usage-threshold` | `5` | 去重使用者数为 1 且调用次数达到该值 → 标记 `OVERFIT`（需泛化） |
| `pruner.profile-aware.general-usage-threshold` | `3` | 去重使用者数达到该值 → 视为有通用价值，撤销低使用率归档 |

> **数据来源与降级**：画像驱动判据只**读**事件存储，绝不回写。遥测未启用或事件缺失时，剪枝退化为原有两条规则。详见 [10. 技能系统 - 画像驱动的剪枝判据](./10-skills.md#画像驱动的剪枝判据)。

## 意图引擎配置

[意图引擎](./15-intent-engine.md) 位于 `yunxi-intelligence` 模块（包 `io.yunxi.intelligence`），已接入 `IngressGateway` 主链路：请求未显式指定 `agentId` 时按「文本归一化与槽位抽取 → 候选收窄（Agent 目录 ∩ 租户允许集合）→ 闭集分类（本地决策模型或可选 JEV）→ 决策融合」四段管线解析目标 Agent，关键词规则与默认 Agent 为兜底。配置由 `yunxi.intent.*`（`IntentProperties`）与 `config/intent.yml` 提供，策略 `keyword` / `llm` / `auto`（默认 `auto`），`strategy=keyword` 可一键回滚为纯关键词路由，分类通道可选 `classifier.impl=jev`（默认 `local`，无数据外发）。

> 详细配置项、判定语义与可选能力见 [15. 意图引擎](./15-intent-engine.md)；扩展分类能力可实现 `IntentResolver` 并在 `IntentEngineConfiguration` 唯一装配点接线。

---

## 分片实例 baseUrl 配置

分片实例注册到 Nacos 时对外公布的基址由 `yunxi.shard.base-url` 指定；未配置时按 `http://{host}:{port}` 自动推导（与实例身份解析同源）。该基址供其他实例按 `consistentHash(agentId)` 选中 owner 后做 HTTP 转发，包括 AG-UI SSE 的原字节透传；仅在 `yunxi.cluster.mode=cluster` 时生效。旧配置键 `yunxi.aistio.base-url` 已废弃，不再被读取。

```yaml
yunxi:
  shard:
    base-url: http://192.168.1.10:40001   # 可选；留空则按 http://{host}:{port} 推导
```

> **框架基线说明**：AgentScope-Java 2.1.0-beta2 已移除旧 AgentScope Service 控制面模块，本平台不再提供 aistio 集成（`yunxi.aistio.*` 配置与相关部署编排均已删除）。A2A 已适配协议 1.0（SDK 1.5.1.Final），MCP SDK 2.0 已重新编译通过。Durable 持久执行层已接入，默认由 `yunxi.durable.enabled=false` 关闭；启用后可通过 `yunxi.durable.cutover-all` 或 `yunxi.durable.cutover-tenants` 按租户切换。

---

## 工作区规则与部署配置（管理端）

管理控制台「工作区配置」页维护租户级规则、租户技能与自定义 Agent，接口见 [09. API 参考](./09-api-reference.md)。

- **工作区规则**：真相源为配置中心 `agent_rule` kind；仅 `ALWAYS` 且启用的规则在请求期注入系统提示词，不缓存正文，下一次请求即生效。
- **租户技能**：真相源为框架原生租户技能仓库；内置技能只读展示，`yunxi.skill.jdbc.enabled=true` 时可写。
- **自定义 Agent**：独立 `custom.<tenantId>.<localName>` 命名空间，只有 `PUBLISHED` 进入装配，与发布包定义物理隔离。
- **部署配置**：管理控制台「部署配置」页调用 `GET /v1/admin/bootstrap-config` 只读展示数据库连接、Redis 连接、身份模式与集群形态的当前生效值及来源；口令 / 密钥类字段掩码，不支持管理端热改，修改须落在环境变量或 `config/*.yml` 并重启。`GET /v1/admin/workspace-config/capabilities` 返回当前部署是否具备可写租户技能后端。

---

## 调用方身份鉴权（yunxi.identity.mode）

四协议入口的调用方身份由 `yunxi.identity.mode` 单点切换，配置见 `config/identity.yml`：

| mode | 身份来源 | 适用 | 配置要求 |
|------|----------|------|----------|
| `dev`（默认） | 裸头 `X-Tenant-Id` / `X-Yunxi-User` | 本地开发（非 `prod` / `production` profile） | 无；行为等同历史版本 |
| `jwt` | `Authorization: Bearer <token>`（IdP 签发） | 生产/SaaS | `jwt-issuer` / `jwt-audience` / `jwt-jwks-url` 必须全配，否则拒绝启动 |

**关键说明**：
- 验签结果由入口过滤器落到请求属性，`UserIdCaptureFilter`（请求线程）复用该结果，覆写 `tenant` / `user` / `app` / `org` / `site` 五类入站裸头并绑定完整 `InvocationContext`；异步协议（AG-UI / A2A）经请求属性或服务端快照跨线程读取同一份身份事实。已通过平台认证的请求若验签失败直接 401，不回退裸头（IM 渠道回调无平台认证上下文，真实性由框架回调验签保证，不受此闸门影响）。
- 平台认证方式随模式变化：`dev` 模式由 HTTP Basic 提供平台认证；`jwt` 模式下验签通过的 Bearer JWT 同时构成平台认证，并可按管理员白名单授予管理面角色，Basic 在该模式被拒绝。配置凭据时须按实际身份模式选择。
- **管理员口令存数据库**：真相源是配置中心 `admin_credential` kind 行（BCrypt 哈希，明文不落库）；`yunxi.security.user-password` 只作首启播种种子，库中已有凭证后该配置不再参与认证，管理端修改的口令重启后依然有效。库中无凭证且配置口令缺失时拒绝启动（fail-closed）。`yunxi.security.reset-admin-credential=true` 且配置口令齐备时，启动期覆盖库中凭证（口令找回通道）。
- 凭据隔离：JWT 验签公钥从 IdP 的 JWKS URL 加载，不入库、不进源码。按 JWT 头部的 `kid` 动态选取公钥，IdP 密钥轮换后自动刷新（无需重启应用）。
- 生产/SaaS 切勿用 `dev` 模式（裸头可伪造）；设 `YUNXI_IDENTITY_MODE=jwt` 并配齐 IdP 参数。
- 启动期守卫：`dev` 模式在集群形态，或激活 profile 含 `prod` / `production`（大小写不敏感、逗号分隔）时直接拒绝启动并给出改法；裸头身份只允许本地开发形态。生产部署必须显式激活 `prod` 或 `production` profile，否则该守卫不触发。

---

**上一页**: [05. 模块说明](./05-modules.md)  
**下一页**: [07. 开发指南 →](./07-development.md)
