# 14. 可观测性

yunxi 的可观测性由三部分组成：**链路追踪**（框架原生 `OtelTracingMiddleware` 产生 OpenTelemetry Span，平台侧经轨迹采集桥落入轨迹存储，供管理端查询）、**指标**（`InvocationMetricsMiddleware` 计数，经 `MetricRegistry` → Micrometer，可选 OTLP 导出）与**审计**（`AuditSink` 出口 + JEV 判定旁路）。内容安全判定另走旁路：`JevDecisionSink` 把 `jev_*` 事件额外写 MySQL `yunxi_jev_decision` 表（脱敏摘要，不含用户原文），主审计出口不变。

> **历史说明**：AgentScope-Java 2.0 起废弃了原 `Tracer` / `TracerRegistry` 接口，链路追踪由框架 `io.agentscope.core.tracing.OtelTracingMiddleware` 统一承担；yunxi 旧版自建追踪中间件与 `OpenTelemetryTracer` 已删除，不再实现任何 `Tracer` 接口。

---

## 架构

Span 的**唯一产生者**是框架 `io.agentscope.core.tracing.OtelTracingMiddleware`（挂在 `RuntimeConfiguration` 的协议无关中间件链，web / A2A / AG-UI / Chat Completions / IM 渠道统一经过）。平台侧不自建第二套追踪埋点，只做下游消费：

```
┌──────────────────────────────────────────────────────────────┐
│                    AgentScope 运行时                           │
│                                                              │
│  AgentBase.call() → Middleware 洋葱模型                       │
│  迭代循环 → onAgent / onModelCall / onActing                   │
└──────────────────────┬───────────────────────────────────────┘
                       │ 中间件链统一装配（RuntimeConfiguration）
             ┌─────────▼─────────────────────────────┐
             │ OtelTracingMiddleware（框架原生）        │
             │ invoke_agent / chat / execute_tool Span │
             └─────────┬──────────────────────────────┘
                       │ 应用自有 OpenTelemetry SDK（不注册全局单例）
             ┌─────────▼─────────────────────────────┐
             │ TraceStoreSpanProcessor（yunxi 轨迹桥） │
             │ invoke_agent 终结 → 按轮次聚合 flush    │
             └─────────┬──────────────────────────────┘
             ┌─────────▼──────────────────────────────┐
             │ TraceStore 轨迹存储                     │
             │  standalone = 内存版（容量淘汰最旧）      │
             │  cluster    = Redis（共享后端）          │
             └─────────┬──────────────────────────────┘
             ┌─────────▼──────────────────────────────┐
             │ GET /v1/admin/traces（tenantId 必填）    │
             └────────────────────────────────────────┘
```

### 与框架组件分工

| 组件 | 位置 | 机制 | 产出 |
|------|------|------|------|
| `OtelTracingMiddleware` | 框架 `io.agentscope.core.tracing` | 中间件（Span 唯一产生者） | `invoke_agent` / `chat` / `execute_tool` Span |
| `TraceStoreSpanProcessor` | `io.yunxi.app.observability` | OTel `SpanProcessor`（同步 onEnd，下游消费者） | 按轮次聚合的轨迹记录写入 `TraceStore` |
| `TenantEnrichingTraceStore` | `io.yunxi.app.observability` | 出口装饰器（BPP 包装） | 写入时补 `tenantId` 维度 |
| `InvocationMetricsMiddleware` | `io.yunxi.runtime.middleware` | 中间件 | `MetricRegistry` 调用量计数 |

> 框架追踪中间件只在应用提供了 OpenTelemetry SDK 时才真实工作；SDK 缺失时每个钩子 no-op 短路，近乎零开销。yunxi 通过应用自有 `SdkTracerProvider`（经框架 `OtelTracingMiddleware(OpenTelemetry)` 构造器注入，不替换全局实例）保证 span 有真实出口。

---

## Span 树结构

一个典型的 Agent 对话生成的 Span 树（框架 `OtelTracingMiddleware` 产出）：

```
invoke_agent <agentName>          # 包裹整轮回复（顶层，一次轮次的聚合边界）
├── chat <modelName>              # 每次模型调用
├── execute_tool <toolName>       # 每次工具执行
├── chat <modelName>
└── execute_tool <toolName>
```

### Span 属性（框架实际写入）

| Span 名称 | 属性 | 说明 |
|-----------|------|------|
| `invoke_agent <name>` | `gen_ai.agent.name` / `gen_ai.agent.id` | Agent 名称与标识 |
| | `gen_ai.request.messages.count` | 入站消息数 |
| `chat <model>` | `gen_ai.request.model` | 调用的模型名称 |
| | `gen_ai.usage.input_tokens` / `output_tokens` | Token 用量（调用结束时补写） |
| `execute_tool <tool>` | `gen_ai.tool.name` / `gen_ai.tool.call.count` | 工具名与调用数 |

属性遵循 GenAI 语义约定（`gen_ai.*` 前缀）；输入输出只记数量，不记文本内容。

### 轨迹聚合语义

一次 Agent 轮次对应一个顶层 `invoke_agent` span：其开始时建立聚合缓冲，子 span（chat / execute_tool）结束时追加，顶层终结时把整轮 span 聚合为一条轨迹记录写入 `TraceStore`。无顶层缓冲的孤儿子 span 丢弃，顶层 flush 后迟到的子 span 不复活轨迹；活跃 trace 缓冲有界（256），防止未终结 trace 驻留内存。

### 轨迹查询

管理端只读入口（红线：tenantId 必填，不提供跨租户无过滤全量查询）：

```bash
GET /v1/admin/traces?tenantId=<tenant>&userId=&sessionId=&from=&to=&offset=0&limit=50
GET /v1/admin/traces/<traceId>?tenantId=<tenant>   # 归属不匹配返回 404（防越权枚举）
GET /v1/admin/traces/<traceId>/replay?tenantId=<tenant>   # 只读 SSE 回放
```

回放端点使用 `TraceReplayProjector` 把已落库 span 按 `startEpochNanos` 稳定排序，输出 `event: span`（含序号、相对偏移与原始 span 字段）与末尾 `event: done`。它只读取 `TraceStore`，不重新执行 Agent、模型或工具，也不产生新的轨迹记录。

入站未解析到租户时，写入侧把轨迹归属归一到 `yunxi.tenant.default-tenant`（默认 `default`）。管理端轨迹页从只读部署配置读取该默认租户，即使它未在租户注册表登记也会补入下拉并作为默认查询上下文，避免未登记调用产生的轨迹不可查。

轨迹统一落平台共享数据库的 `yunxi_trace` 表（`JdbcTraceStore`，standalone 与 cluster 同一实现）：数据库是共享真相源，任意实例写入后其它实例与管理端可查。写入走有界异步队列（容量 1024）：`record` 只做 spans 序列化并入队即返回，由单条守护线程逐条落库，数据库变慢不反压业务调用链；队列满或落库失败只 WARN 丢弃（观测旁路 fail-observable），因此「刚写入」的轨迹是最终一致的——写线程排干前查询可能暂时看不到。列表查询只返回概要投影（不含 spans 正文，携带 `spanCount` 计数），spans 正文经单条详情按 traceId 获取。保留期默认 30 天（`yunxi.trace.retention-days`，`<=0` 禁用），由定时清理器按天分批删除过期行（每批 500 行，避免大表长事务与长锁）。

---

## 指标（经 `MetricRegistry`）

`InvocationMetricsMiddleware` 通过 `yunxi-observability` 的 `MetricRegistry` 递增计数。生产装配（`RuntimeConfiguration.metricRegistry`）为 `MicrometerMetricRegistry`——桥接到进程内 Micrometer registry，由导出器决定去向。计数器为进程内累计值，服务重启归零，首次 Agent 调用后才产生；管理端运行指标页每 10 秒自动刷新：

| 计数器 | 递增时机 |
|--------|----------|
| `agent.invocations` | 每次 Agent 调用进入 |
| `model.calls` | 每次模型调用进入 |
| `tool.calls` | 每次工具执行进入 |

---

## 启用与配置

### 轨迹采集桥

`yunxi-config/src/main/resources/config/observability.yml`：

```yaml
yunxi:
  trace:
    ingest:
      # true（默认）：构建应用自有 OpenTelemetry SDK，框架中间件产生的 span 落入轨迹存储。
      # false：不装配 SDK，框架中间件回退 no-op（零采集，近乎零开销）。
      enabled: ${YUNXI_TRACE_INGEST_ENABLED:true}
```

> 说明：本仓未引入 OpenTelemetry 自动配置模块，`-Dotel.*` 系统属性不会被处理；span 的去向只有轨迹存储一条（可选 OTLP 导出属后续按需扩展）。修改开关后需重启应用生效。

### actuator 端点暴露

`observability.yml` 同时集中管理 `management.*`（红线：禁止在其它片段重复声明 `management` 顶层键）：

```yaml
management:
  endpoints:
    web:
      exposure:
        include: health,info,metrics,agentscope-agents,agentscope-status,agentscope-tools,agentscope-models,agentscope-usage
  endpoint:
    health:
      show-details: when-authorized
  otlp:
    metrics:
      export:
        enabled: ${YUNXI_OTLP_METRICS_ENABLED:false}
        url: ${YUNXI_OTLP_METRICS_URL:http://127.0.0.1:4318/v1/metrics}
```

### 指标导出（OTLP push，默认关闭）

度量经 Micrometer 的 OTLP registry 上报。默认 `enabled=false`：未部署 OpenTelemetry Collector 时不产生外发流量；此时度量仍可经 `/actuator/metrics/<name>` 读取。

```bash
# 启用导出（指向实际 Collector 的 OTLP/HTTP 端点）
YUNXI_OTLP_METRICS_ENABLED=true
YUNXI_OTLP_METRICS_URL=http://127.0.0.1:4318/v1/metrics
```

> 说明：`MetricRegistry` 目前不携带维度标签（name-only），带租户 / 模型维度的度量属后续按需扩展，不在当前范围。

---

## 代码结构

```
yunxi-observability/.../observability/        # 审计 / 指标 / 存储 / 调度执行记录契约
├── MetricRegistry.java          # 指标注册接口（平台唯一度量记录入口）
├── MicrometerMetricRegistry.java # 生产实现：桥接到 Micrometer，经 OTLP 导出
├── InMemoryMetricRegistry.java  # 内存实现（测试 / 演示替身）
├── AuditEvent.java / AuditSink.java / InMemoryAuditSink.java
├── TraceStore.java              # 轨迹存储接口（record / read / recentTraceIds / query / purgeOlderThan）
├── TraceRecord.java / TraceQuery.java
├── TraceReplayEvent.java / TraceReplayProjector.java  # 只读回放投影（稳定排序 + 相对偏移）
├── InMemoryTraceStore.java      # 内存实现（测试替身，不进生产装配）
├── ScheduledRunStore.java       # 调度执行记录契约（record / query / purgeOlderThan）
└── ScheduledRunRecord.java / ScheduledRunQuery.java / InMemoryScheduledRunStore.java

yunxi-app/.../observability/              # 轨迹落库实现 / 出口装饰 / 轨迹桥
├── RedisAuditSink.java          # 审计 Redis 落点（cluster）
├── JdbcTraceStore.java          # 轨迹 JDBC 落库（生产唯一实现，yunxi_trace 表）
├── TraceRetentionCleaner.java   # 轨迹保留期清理（默认 30 天，<=0 禁用）
├── TenantEnrichingTraceStore.java       # 轨迹出口装饰器（补租户维度）
└── TraceStoreSpanProcessor.java         # 轨迹采集桥（OTel SpanProcessor → TraceStore）

yunxi-app/.../schedule/
└── JdbcScheduledRunStore.java   # 调度执行记录落库（append-only + 保留期清理）

yunxi-app/.../admin/
├── TraceQueryController.java    # GET /v1/admin/traces 与单条 SSE 回放（tenantId 必填红线）
└── ScheduledRunQueryController.java
```

---

## 注意事项

1. 轨迹采集桥默认开启；`yunxi.trace.ingest.enabled=false` 后框架中间件 no-op，`/v1/admin/traces` 与回放端点均无数据
2. 指标经 `MicrometerMetricRegistry` 桥接到 Micrometer；未启用 OTLP 导出时仅进程内可读（`/actuator/metrics`），启用后外发 Collector
3. 轨迹 span 只记 GenAI 语义约定的计数 / 用量属性，不落用户原文；审计敏感内容脱敏由 `AuditSink` 出口负责

---

**上一页**: [13. A2A 协议](./13-a2a-protocol.md)  
**下一页**: [15. 意图引擎 →](./15-intent-engine.md)
