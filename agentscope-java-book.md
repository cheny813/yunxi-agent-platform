# AgentScope-Java：从入门到精通智能体框架

> 基于 AgentScope-Java **2.1.0-beta2** 源码逐文件核实。目标：从入门走到精通智能体框架。

---

## 目录

- 前言
- 本书地图：三级学习路径
- **第1篇 入门 · 跑得起来**
  - 第 1 章 先有一张地图：三层架构
  - 第 2 章 五分钟跑通第1个 Agent
- **第2篇 基础 · 看得懂内核**
  - 第 3 章 Agent 契约与生命周期
  - 第 4 章 工具系统
  - 第 5 章 事件体系
  - 第 6 章 模型与记忆
- **第3篇 进阶 · 用得对、扩得动**
  - 第 7 章 中间件
  - 第 8 章 技能系统
  - 第 9 章 权限与人在回路（HITL）
  - 第 10 章 HarnessAgent 与运行时装配
  - 第 11 章 会话状态、并发与一致性
  - 第 12 章 沙箱与文件系统
  - 第 13 章 工作区
  - 第 14 章 子代理与任务
- **第4篇 集成 · 接得上**
  - 第 15 章 Web 协议：AG-UI 与 Chat Completions
  - 第 16 章 A2A 协议
  - 第 17 章 控制面集成
  - 第 18 章 即时通讯渠道
  - 第 19 章 Spring Boot Starters
- **第5篇 精通 · 设计得出**
  - 第 20 章 配置与持久化后端
  - 第 21 章 可观测性
  - 第 22 章 安全与身份
  - 第 23 章 可靠性陷阱与最佳实践
  - 第 24 章 精通：从使用者到框架设计者
  - 第 25 章 Durable：被持久化的不是 Agent，是工作（beta2 新增）
- 附录
  - 附录 A 32 个 AgentEvent 速查
  - 附录 B 配置项速查
  - 附录 C 版本迁移与核实口径
- 结语

> 全书贯穿一个「技术文档助手」项目：每篇导语写明本阶段给它加什么，每篇末尾有项目进度自测；终点是 24.6 的结业设计题。

---

## 前言

AgentScope-Java 是一个用来写"生产级 LLM Agent"的 Java 框架。它把推理循环、工具调用、状态管理、多协议接入、可观测性这些每个 Agent 应用都要重复造的轮子收进框架内部，让你只关心"这个 Agent 到底该干什么"。

这本书只有一个目标：**把一个没用过框架的工程师，带到能读源码、能裁决能力归属、能独立设计生产级 Agent 应用**。所以全书不是按"框架有哪些模块"编排（那样读起来像 API 手册），而是按"你要跨过哪道坎"编排，先跑通，再懂原理，然后管好生产，最终具备设计能力。

官方文档能教会你"怎么用"，却很少讲清楚"为什么会这样"。而框架里藏着不少反直觉的设计：一个 Agent 实例为什么能被多个会话并发调用、`maxIters` 触顶为什么不会报错、为什么默认配置下的跨实例会话并发其实并不安全。这些点不翻源码发现不了，等线上出问题再回头找，代价就大了。所以全书顺着"一个请求从进入框架到吐出结果"这一条主线，逐层剖开三层结构：

- **core（内核）**：推理主循环、工具、事件、模型契约。
- **harness（运行时）**：把内核包成生产可用的 Agent，管网关、记忆、分布式状态。
- **extensions（扩展）**：协议接入、模型提供方、沙箱、RAG、持久化后端。

### 本书地图：五阶段能力阶梯

全书按「你现在能做什么」分成五段，一段对应一篇。每段都有验收标准与贯穿项目进度；**不要跳段**，后面的每个判断都建立在前一段的心智模型上。

| 阶段 | 篇 / 章节 | 这一阶段在做什么 | 学完应能（验收） | 贯穿项目：技术文档助手 |
|---|---|---|---|---|
| ① 入门 | 第1篇 · 1–2 | 跑通第1个 Agent，建立三层地图与请求主线 | 独立配好依赖与模型凭据；对着「一个请求的旅程」说出每一步由谁负责 | 能回答一句话 |
| ② 基础 | 第2篇 · 3–6 | 读透内核四件套：契约 / 工具 / 事件 / 模型 | 能写一个工具、换一个模型、把事件流关联成一回合；解释 `call()` 与 `streamEvents()` 为何同核心 | 装上查文档工具，支持流式输出 |
| ③ 进阶 | 第3篇 · 7–14 | 掌握运行时与原生扩展点，理解默认行为 | 能用 `MiddlewareBase` 实现横切能力；配好跨实例互斥与版本化状态；说清哪些默认不安全 | 有审计中间件、多轮记忆、不丢状态 |
| ④ 集成 | 第4篇 · 15–19 | 把 Agent 接到协议、渠道与控制面 | 选对协议并实现身份注入；指出默认配置里必须补掉的洞 | 能被 Web 与 IM 调用 |
| ⑤ 精通 | 第5篇 · 20–25 | 选后端、补治理、裁决归属、设计整套应用 | 从源码核实一条默认行为；裁决新能力归属；独立完成 24.6 的结业设计题 | 可上线，且有完整设计说明 |

贯穿全书的是一个「技术文档助手」：从能回答一句话开始，逐段给它加工具、事件、记忆、扩展、入口与治理。**每篇导语写明这一段给它加什么**，每篇末尾的「项目进度」用来对照自己是否真的把这一篇的能力用上了。读到任何一章觉得抽象，就回到这个项目上问一句：这一段能让助手多做什么？

### 怎么用这张表定位自己

- 已会写 Agent、但说不清一次调用内部经过哪些关卡 → 从 ② 开始，重点第 3 章。
- 能跑通但线上出过并发或丢状态问题 → 直接看 ③ 的第 11 章与 ⑤ 的第 20 章。
- 只想做架构选型 → 读 ① 建立地图后跳到 ⑤；但 24.1 的归属二分必须补上，否则选型会反复摇摆。
- 读完 ③ 想自检一遍 → 翻到 23.6 的「十大反直觉事实速记」，那一节本质是「用得对」阶段的验收清单。

### 关于版本与核实口径

书里每一条结论都对照 AgentScope-Java **2.1.0-beta2** 源码逐文件核实过，不是抽样看看。当你看到"默认""必须""不生效"这类断言时，背后是源码级别的证据，不是经验之谈。版本差异、迁移检查与核实方法统一收在附录 C，正文不再反复插入版本提示。全书使用框架正式名称 **AgentScope-Java**。

### 怎么读这本书

按目录顺序读即可：第1篇跑通，第2篇读透内核，第3篇掌握运行时与扩展，第4篇接上协议与集成体系，第5篇落到生产与设计。每章开头的「本章目标」与结尾的「小结」构成自检回路；附录 A/B 是速查表，写代码时再翻。

---

# 第1篇 入门 · 跑得起来

> **本篇定位** · 阶段 ① 入门（第 1–2 章）
> **前置**：JDK 17+ 与 Maven，一个模型提供方的凭据。
> **学完你能**：独立跑通一个 Agent；说出 core / harness / extensions 各自负责什么；把一次请求拆成七个环节。
> **难度**：低。这两章刻意不谈源码细节，目的只是建立地图，后面的每一章都会回到第 2 章那条请求主线。
> **贯穿项目**：让「技术文档助手」先能回答一句话。

## 第 1 章 先有一张地图：三层架构

> **本章目标**：建立全书地图：知道 core / harness / extensions 三层各管什么，任何框架能力都能在这张图上定位，并理解一个能力「该落在哪一层」的判断路径。

### 本章心智模型：一栋楼与物业登记处

把框架想成一栋楼：**core 是地基与承重结构**。Agent 契约、ReAct 主循环、工具与事件的骨架，改不动也不该改；**harness 是精装修**。把裸 Agent 装配成能交付的整车（工具箱、记忆压缩、技能、沙箱、网关）；**extensions 是可插拔的家电**。具体模型厂商、协议适配、渠道、沙箱后端，坏了可以整件换。
**物业登记处是 SPI 与自动装配**：你新装的设备（一个 ModelProvider、一个 AgentStateStore 实现）只要在登记处备了案（`ServiceLoader` 注册或 starter 引入），整栋楼就都认识它。理解了这条通道，「我写个中间件框架怎么就认得」这类问题就有了统一答案。
**怎么验证**：拿任意一个框架类名，看它的包路径。`io.agentscope.core` 下是地基，`io.agentscope.harness` 下是装修，`extensions` 模块里是家电。答不出某类属于哪层，就还没建立这张地图。

读完整本书再回头看这一章，你最初对"框架长什么样"的想象多半是错的。多数人脑子里是一棵继承树：`AgentBase` 是根，其他都是它的子类。AgentScope-Java 不是这样长的，它更像一家公司，三层各有岗位、靠职责边界而非继承层级划分；而且真正对外服务的 `HarnessAgent`，恰恰不是任何人的子类，而是一个包裹 `ReActAgent` 的装饰器。

最容易被这套三层模型误导的一点是：你以为"扩展框架 = 继承 `AgentBase` 写个子类"。框架真正预留的插座是 `MiddlewareBase` / `Tool` / `ModelProvider` / `AgentStateStore` / `Formatter`，绝大多数需求都该落在这些扩展点上；而按抽象父类做静态扫描，会漏掉 `HarnessAgent` 这个尤为关键的对外入口（它在第 10 章展开）。

把框架想成一家公司，三层职责就清楚了：

- **core 是决策层**：只管"下一步该想什么、该调哪个工具"，不关心客户是谁、状态存在哪儿。
- **harness 是运营层**：把决策层包成能对外服务的产品，会话、记忆、状态落库、沙箱、子代理都在这里装配。
- **extensions 是对外接口层**：接哪个模型、哪种协议、哪个数据库、哪种沙箱，都是可替换的插件。

三层之间靠职责边界划分，判断一个新能力该落在哪层，仅有的尺子是"它是否携带推理语义"：携带推理语义的放在 core/harness，纯传输与协议适配放在 extensions 且不携带推理语义。

```
┌──────────────────────────────────────────────────────────┐
│  extensions（扩展层）                                      │
│  协议接入(A2A/AG-UI/Chat Completions/控制面/渠道)          │
│  模型提供方(DashScope/OpenAI/Anthropic/Gemini/Ollama…)     │
│  沙箱后端(K8s/E2B/AgentRun/Daytona)                       │
│  RAG 后端、调度、持久化后端(Redissen/Postgres/OSS…)        │
├──────────────────────────────────────────────────────────┤
│  harness（运行时层）                                       │
│  HarnessAgent 装饰器、网关(HarnessGateway)                 │
│  记忆压缩/刷新、技能策展、沙箱生命周期                       │
│  分布式存储契约(DistributedStore)、跨节点会话闸门            │
├──────────────────────────────────────────────────────────┤
│  core（内核层）                                            │
│  ReActAgent 推理循环、工具系统、事件体系                     │
│  Agent 契约、模型调用契约、权限引擎                          │
└──────────────────────────────────────────────────────────┘
```

### 1.1 三层各自的职责边界

| 层 | 包根 | 负责 | 不负责 |
|---|---|---|---|
| core | `io.agentscope.core` | 推理主循环、工具执行、事件流、模型调用契约、权限引擎、状态 CAS 写入 | 跨进程协调、身份注入、协议层、业务级记忆/压缩 |
| harness | `io.agentscope.harness` | `HarnessAgent` 装配、网关入站调度、记忆压缩/刷新中间件、技能自进化、分布式存储契约、跨节点闸门 | 内核推理语义、具体模型/协议实现 |
| extensions | `io.agentscope.extensions.*` | 具体协议接入、模型提供方、沙箱后端、RAG 后端、调度器、持久化后端 | 通用横切语义（交给 middleware） |

设计纪律：同一种横切关切，全仓只允许有一个实现位置。落在内核内的必须是 `Middleware`/`Tool`/`ModelProvider`/`Store`/`Formatter` 这类原生扩展件；落在内核外的必须是 HTTP/传输层，且不得携带推理语义。想新增一个横切能力时，先问它属于哪一层，大多数答案都是"实现一个 `MiddlewareBase`，挂在 `ReActAgent` 上"。

### 1.2 为什么是 ReActAgent + 装饰器

框架的核心推理实现是 `ReActAgent`（位于 `io.agentscope.core`，`extends AgentBase implements AutoCloseable`）。它承载完整的 ReAct 推理循环、工具执行、状态持久化与中间件链。

生产环境不会直接拿一个裸 `ReActAgent` 用，而是把它交给 `HarnessAgent` 包装。这里有个关键事实：`HarnessAgent` **是一个装饰器，而不是子类**，它 `implements Agent, AutoCloseable`，内部持有 `private final ReActAgent delegate`。这意味着三件事：

1. 它的事件序列骨架与 `ReActAgent` 整体一致（沙箱生命周期走 `close()` 回调，不 emit 任何额外事件），上层事件解析逻辑**无需为 `HarnessAgent` 分叉**；
2. 中间件链经由 delegate 的 `ReActAgent` 生效；
3. 因为它不是 `AgentBase` 的子类，按 `extends AgentBase` 做静态扫描会漏掉它，请始终按具体类型（`ReActAgent` / `HarnessAgent` / …）枚举，不要按抽象父类推断。

`HarnessAgent` 的构造顺序、`close()` 回调与装配入口在第 10 章展开。

### 1.3 core 的真实边界：从包结构看三层

三层不是文档里的比喻，而是源码里可以逐包核对的依赖方向。打开 `agentscope-core/src/main/java/io/agentscope/core/`，能看到这些一级子包：`agent`、`message`、`event`、`tool`、`model`、`state`、`permission`、`tracing`、`observation`、`workspace`、`memory`、`rag`、`a2a`。它们共同的特征是：**只定义"Agent 该怎么推理"这件事本身**，不假设运行环境、不认识 HTTP、不认识 Spring。

`ReActAgent` 就在这里。它的 `doCall` 只做一件事：跑推理循环。问模型、解析工具调用、执行工具、把结果塞回去、再问模型，直到模型不再要求工具或触及上限。它不知道请求是从 AG-UI 还是命令行来的，不知道状态存在 Redis 还是内存里，也不知道沙箱是 Docker 还是远程平台。这些"不知道"正是它能被复用的原因。

`agentscope-harness` 则把这些外部关切接回来：`HarnessAgent` 把工作区、长期记忆、会话持久化、子代理打包成生产可用的外壳；压缩、沙箱生命周期、消息总线等中间件也在这里。第 3 层 `agentscope-extensions` 才是具体协议与后端：AG-UI、Chat Completions、A2A、钉钉/企微、各类模型与向量库。

依赖方向严格单向：**extensions → harness → core**。core 里找不到任何对 harness 或 Spring 的引用。当你打算在 core 里加一个"读配置文件"的功能时，先停一下。那属于装配层，放进去就破坏了这条单向边，之后 core 的每次复用都会被环境绑住。

### 1.4 harness 如何包装内核：装饰器模式的源码证据

`HarnessAgent` 的声明是 `public class HarnessAgent implements Agent, AutoCloseable`，内部持有 `private final ReActAgent delegate`。注意两个细节：它**实现同一个接口**，并且**持有内核实例**。这正是装饰器模式的两个要件，而不是继承。

这个选择带来三个可推导的行为。其一，事件序列骨架与内核一致：`close()` 依次释放工作区索引、MCP 客户端与 delegate，全程不 emit 额外事件，因此上层的事件解析不需要为"沙箱关闭"分叉。其二，中间件链经 delegate 生效：给内核挂的 `MiddlewareBase` 同样覆盖 HarnessAgent 的调用。其三，需要时可以用 `getDelegate()` 穿透到内核实例做细粒度操作。

为什么不用继承？因为按继承关系做静态扫描会漏掉它。任何"找出所有 Agent 实现"的逻辑，如果写成 `clazz extends AgentBase`，就看不见 `HarnessAgent`。它没有继承 `AgentBase`。框架在后面的接口断代里让这件事更加突出：**凡涉及"找所有实现"，按具体类型枚举，不按抽象父类推断**。

### 1.5 extensions 的装配方式：SPI 与条件装配

同样是"扩展"，框架用了两种截然不同的发现机制，理解差异能省掉大量排障时间。

**模型走 SPI**。`ModelProvider` 是全仓仅有一处使用 `ServiceLoader` / `META-INF/services` 发现的类型。你引入模型扩展 jar 后，服务描述文件会在运行时被扫描到，于是字符串 id `dashscope:qwen-plus` 能解析成一个真正的模型实例。忘记引扩展时，报错是"provider 找不到"，而不是"类找不到"。因为框架根本没扫描到任何服务实现。为什么唯独模型走 SPI？看两种机制的前提就明白：SPI 只需要 classpath，条件装配需要 IoC 容器。`ModelProvider` 的解析发生在 core 的 Builder 里，而 core 不依赖 Spring（其 pom 无任何 spring 依赖），那里没有条件装配可用；协议、渠道、存储本来就活在 Spring 上下文里，自然走条件装配。

**其余走条件装配**。协议、渠道、沙箱、存储等能力通过自动配置类进入上下文，典型写法是 `@ConditionalOnMissingBean`：你声明了自己的 Bean，默认实现就让位；没声明，就用框架的。这也是为什么"引了 jar 却没生效"在模型场景是 classpath 问题，在协议场景往往是 Bean 条件没满足。

渠道是一个需要单独记住的例外：7 个正式 `Channel` 实现都没有 autoconfiguration starter，`GatewayBootstrap` 必须自己声明并控制启动时机（第 18 章）。把这条例外记在心里，能避免把"渠道没起来"误判成"依赖没引对"。

### 1.6 一个能力从需求到落层的决策路径

把"加一个能力"写成一个可复用的决策，比记住某个具体 API 有用得多：

| 问题 | 答案指向 |
|---|---|
| 框架里有没有同名词或同义能力？ | 有 → 直接用框架的，删掉上层任何平行实现 |
| 这个能力"任何 Agent 应用都需要"吗？ | 是 → 走原生扩展点；框架确实没有时先在上层用适配层兜住 |
| 只有本产品需要吗？ | 是 → 留在产品平面，表现为 `MiddlewareBase` / `Tool` / `ModelProvider` / `Store` |
| 需要改协议格式或传输？ | 是 → 落在 extensions 的传输层，且不得携带推理语义 |

一个具体对照：审计是"任何生产 Agent 都需要"的横切关切，正确落点是 `MiddlewareBase`（运行时内，单一实现位置）；而"公司内部的审批流程"只有本产品需要，应落在产品平面的业务层。把后者塞进中间件，会让框架层被迫理解你的审批规则，后续每次升级都要重新适配。

衡量这套纪律是否生效，看两个数：**胶水指数**（新增一个横切关切要改几处，目标 1）与**装配集中度**（新增能力是否必须动统一装配入口）。如果加一个能力要同时改 Agent、Controller、配置和若干业务类，说明职责边界已经漏了。

本章出现的类型：`ReActAgent`（ReAct 主实现）、`AgentBase`（生命周期/钩子/订阅/中断基础设施）、`Agent`（完整 Agent 契约）、`RuntimeContext`（每调用元数据）、`AgentStateStore`（KV 状态存储 SPI：save / get / getVersioned / saveIfVersion(CAS) / list / delete）、`Toolkit`（工具注册/检索/执行门面，委派 5 个 manager）。完整类索引见附录。

---

### 本章关键类型速查

| 类型 | 职责 |
|---|---|
| `Agent` | 完整 Agent 契约：可调用、可流式、可观测三合一的顶层接口 |
| `AgentBase` | 生命周期、钩子、订阅与中断的基础设施基类 |
| `ReActAgent` | ReAct 主循环实现，仅有的中间件挂载点 |
| `HarnessAgent` | 在 ReActAgent 外做生产级装配的装饰器 |
| `RuntimeContext` | 每次调用的元数据载体：session / user / 类型化属性 |
| `AgentEvent` | 细粒度事件基类，32 个子类共享 id / type 判别 |
| `Msg` | 消息单元：role + 内容块 + metadata |

### 本章小结

本章建立了三层地图与扩展发现机制两个母概念。后续所有章节都在这张地图上展开：讲内核机制时标明它在 core，讲运行时装配时标明它在 harness，讲具体实现时标明它在 extensions。读完任何一章感到迷路时，回到 1.1 的职责边界表重新定位。


## 第 2 章 五分钟跑通第1个 Agent

> **本章目标**：独立搭好依赖与模型凭据，跑通第 1 个 Agent；理解模型字符串如何解析成实例、一次调用在框架内部走了哪 7 步。

### 本章心智模型：可换的引擎与加油卡

**ModelProvider 是引擎接口**：车只认「能输出动力」，不关心引擎是汽油还是电动。换成 DeepSeek、通义、Ollama，上层代码一行不改。各家 provider 是不同品牌的引擎，2.1.0 还给协议兼容的厂商（DeepSeek / GLM / Kimi / MiniMax）做了统一的 compat 适配层。
**`dashscope:qwen-plus` 这样的模型字符串是加油卡号**：`call(String)` 收到它后走固定五步。SPI 扫描 provider → 按 provider 前缀过滤 → 反射实例化 → 注册进 ModelRegistry → 返回模型实例。卡号写错（缺前缀、拼错名）就加不上油，这就是第 2 章排错地图的起点。
**怎么验证**：把模型字符串故意写错一个字母，观察异常信息落在五步的哪一步。能对上号，说明你掌握了这条解析链。

这一章只有一个目标：让一个 Agent 真的在你机器上跑起来、吐出一句回答。后面所有章节都在这条链路上做加法，所以先把地基打实，**先跑通，再问为什么**。

最容易在第1步栽的坑，是以为"流式输出"比"一次性返回"更重、要单独搭一条链路。其实两者跑的是同一个推理核心，差别只在怎么把事件流取出来。

**跑之前：三件前置条件**

1. **JDK 17+ 与 Maven 3.9+**。
2. **依赖**：推理内核与模型提供方是分开的，用哪个 provider 就引哪个扩展：

```xml
<dependency>
    <groupId>io.agentscope</groupId>
    <artifactId>agentscope-core</artifactId>
    <version>${agentscope.version}</version>
</dependency>
<dependency>
    <groupId>io.agentscope</groupId>
    <artifactId>agentscope-extensions-model-dashscope</artifactId>
    <version>${agentscope.version}</version>
</dependency>
```

3. **模型凭据**：DashScope 扩展自动读取 `DASHSCOPE_API_KEY`，不必在代码里写密钥：

```bash
export DASHSCOPE_API_KEY=your_api_key
# Windows PowerShell: $env:DASHSCOPE_API_KEY="your_api_key"
```

> 换厂商时只改两处：引对应的 `agentscope-extensions-model-*`，把字符串 id 换成 `openai:...` / `anthropic:...` / `ollama:...`，并设置该厂商的环境变量。模型发现走 Java SPI，第 6 章展开。

**最小可运行示例**

依赖与凭据齐备后，下面这段可以直接编译运行：

```java
import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.Msg;

public class QuickStart {
    public static void main(String[] args) {
        // 字符串 id 由 ModelRegistry 按 provider:model 解析，自动读取上面的环境变量
        ReActAgent agent = ReActAgent.builder()
                .name("demo-assistant")
                .model("dashscope:qwen-plus")
                .build();

        // 身份与会话是每次调用的作用域，不属于 Agent 实例（第 3 章展开）
        RuntimeContext ctx = RuntimeContext.builder()
                .userId("alice")
                .sessionId("demo-session")
                .build();

        // call 返回 Mono<Msg>；命令行示例用 block() 等待结果
        Msg reply = agent.call("用一句话解释什么是 Agent", ctx).block();
        System.out.println(reply.getTextContent());
    }
}
```

要点：

- `.model(String)` 是 `ReActAgent.Builder` 的真实重载，内部就是 `ModelRegistry.resolve(modelId)`。**框架里没有 `resolveModel(...)` 这种辅助方法**，也不需要自己先构造一个 `Model` 对象。
- `call(...)` 返回 Reactor 的 `Mono<Msg>`，框架全程基于 Project Reactor。`RuntimeContext` 携带的 `userId` / `sessionId` 是同会话串行与状态加载的键（第 3、11 章），这也是"Agent 实例可被多个会话并发调用"的前提。
- 想边生成边显示，用 `agent.streamEvents("...", ctx)`，它返回 `Flux<AgentEvent>` 并与 `call()` 收敛到**同一条核心路径**（第 3 章）。但同一次输入先 `call` 再 `streamEvents` 会**再执行一次请求**，不是重放。
- `Toolkit` 用 `new Toolkit()` 加 `registerTool(...)` 注册工具，**没有** `Toolkit.builder().register(...)` 这种写法；工具系统整体留到第 4 章。

若启动时报"无法解析模型"，按上面三件前置条件依次排查：模型扩展是否在 classpath、环境变量是否注入了当前 JVM、provider 前缀与所引扩展是否一致。这是入门阶段最容易卡住的地方，也是第1次体会"框架靠 SPI 装配、不靠硬编码"的机会。

> **别把这段示例带进生产**：它是刻意最小的裸 `ReActAgent`。官方推荐入口是 `HarnessAgent`（把工作区、长期记忆、会话持久化、子代理打包进一个 builder，第 10 章），Spring Boot 应用则直接消费 Starter（第 19 章）。

---

### 2.1 一个请求的旅程（全书反复出现的主线）

在钻进各层细节之前，先用一条主线把所有概念串起来。设想你发了一句"帮我把这段 Java 代码改成线程安全的"，框架内部大致是这样流动的：

1. **入口**：请求进入某个协议层（AG-UI、Chat Completions、A2A 或控制面）。协议层把请求翻译成对 `Agent` 的调用，并构造 `RuntimeContext`（里面带着 userId、sessionId 等）。
2. **串行闸门**：`ReActAgent` 用 `(userId, sessionId)` 作为 key，确保同一会话同一时刻只跑一个调用（第 11 章）。这一步框架自动兜底。
3. **中间件链**：调用穿过 `onAgent` 中间件链，追踪、记忆刷新、技能注入、沙箱生命周期等先后生效（第 7 章）。
4. **加载状态**：从 `AgentStateStore` 按 `(userId, sessionId)` 重新加载上一轮会话状态（第 11 章）。
5. **推理循环**：进入 ReAct 主循环。模型返回文本或工具调用；若是工具调用，框架执行工具、把结果回灌模型，再进入下一轮，直到模型产出终态（第 3 章）。
6. **事件流**：整个过程以 32 类 `AgentEvent` 流式吐出，上层用它做追踪、UI 渲染、协议转换（第 5 章）。
7. **落库**：整轮结束，状态以 CAS 方式写回 `AgentStateStore`；若配置了版本化后端与 `conflictPolicy=FAIL`，并发冲突会被拦下而不是静默覆盖（第 3、11 章）。

这条链路会在后续章节反复出现。等你看完再回头看这张图，应该每个环节都能说出"为什么这么设计、坑在哪"。

### 2.2 三级练习：跑通 → 改造 → 设计

第 1 章给了地图，这一节给一条可以自己走的台阶。每级只加一件事，做完再往上走：

1. **跑通**（入门）：照本章开头的最小示例跑起一个 `ReActAgent`，把 `call()` 换成 `streamEvents()`，观察两者走的是同一条核心路径；再把一个 `@Tool` 方法换掉，看工具 Schema 是否随注册实时变化。
2. **改造**（熟练）：给 Agent 挂一个自己的 `MiddlewareBase`（第 7 章），在事件流上做一次观测；接着换一个支持版本化的 `AgentStateStore` 并显式设 `conflictPolicy=FAIL`（第 11、20 章），用两个并发请求验证冲突是被拦下而不是静默覆盖。
3. **设计**（精通）：把这份配置改成声明式 Spec，收敛到仅有的装配入口（第 10 章）；再按第 24 章的归属裁决，检查自己写的每一行是否都能换成框架原生扩展点。

这三级分别对应全书三阶段。**若第 2 级做不出来，别急着往下读协议与集成**，那说明状态与并发的心智模型还没立住，后面所有"默认安不安全"的判断都会失据。

### 项目进度 · 阶段 ①

到这一步，「技术文档助手」还只是一个能回答一句话的 `ReActAgent`。对照检查：

- [ ] 换一个模型 id 仍能跑通（说明模型发现的 SPI 链路通了）。
- [ ] 把 `call()` 换成 `streamEvents()`，看到同一回答以事件形式流出。
- [ ] 对着 2.1 的七个环节，说出这次调用在哪一步加载状态、哪一步写回。

第 3 条答不上来就别急着进第2篇，后面所有「默认安不安全」的判断都要挂在这条主线上。

---

### 2.3 依赖解析：为什么必须引模型扩展

`agentscope-core` 只定义 `ModelProvider` 接口与调用契约，不含任何具体厂商实现。运行时靠 SPI 扫描 `META-INF/services/io.agentscope.core.model.ModelProvider` 来发现 provider；服务描述文件在模型扩展 jar 里。所以"只引 core 就想调模型"必然失败。不是类型缺失，而是服务发现池为空。

依赖清单里的模型扩展就是提供这个服务描述的构件。换厂商时，替换它并同步改字符串 id 的前缀：`openai:...`、`anthropic:...`、`ollama:...`。前缀与扩展必须一致，因为 `ModelRegistry.resolve` 是按前缀分发的。

版本一致性也要注意：多扩展并存时按同一个 BOM 解析，个别模块可能滞后。启动后遇到 `NoClassDefFoundError` 或"方法找不到"，先比对各扩展版本，再怀疑代码。

### 2.4 从字符串到模型实例：一次完整的解析

`.model("dashscope:qwen-plus")` 看似只是个配置，背后是一条完整链路：

1. Builder 把字符串存进配置，`build()` 时交给 `ModelRegistry.resolve(modelId)`；
2. `ModelRegistry` 按 `provider:model` 拆分前缀与模型名；
3. 前缀匹配到通过 SPI 发现的 `ModelProvider` 实现；
4. provider 读取配置中的 `apiKey`（未显式给出时回落到各家环境变量），构造出模型实例；
5. 实例被注入 `ReActAgent`，此后推理循环只认 `model.chat(...)`，不再关心厂商。

这条链路的价值在于**替换成本**：上层代码里没有任何一处 import 具体厂商的类。你可以把模型换成另一家，只改依赖与字符串 id，核心逻辑一行不动。前提是没在上层手写厂商特有的请求/响应转换。

### 2.5 为什么全程 Reactor

`call()` 返回 `Mono<Msg>`，`streamEvents()` 返回 `Flux<AgentEvent>`。这不是风格选择，而是框架需要的三个能力：**懒执行**（调用链组装完才订阅，便于中间件插入）、**背压**（前端消费慢时不会把事件无限堆在内存里）、**上下文传播**（`RuntimeContext` 与 per-call scope 通过 `contextWrite` 按订阅传递，不经过共享实例字段）。

命令行示例里的 `.block()` 只是为了拿到结果，生产代码应订阅并异步处理。把 `block()` 放进响应式请求线程会导致线程阻塞；把 `Flux` 当成 `List` 缓存则会丢掉背压好处。两种极端都要避免。

`RuntimeContext` 的传递尤其值得注意：它是"每次调用"的身份与会话信息，通过 Reactor Context 流动，而不是 Agent 实例字段。这正是同一个 Agent 实例能并发服务多个会话的前提（第 3 章展开）。

### 2.6 一次调用的完整时间线

把 2.1 的七步主线展开到可核对的程度：

1. **入口**：`AgentBase.call(msgs)` → `callInternal` → `ReActAgent.buildAgentStream`；
2. **事件流建立**：发 `AgentStartEvent`，把 event sink 写进 Reactor Context；
3. **生命周期**：`runLifecycle` 注册停机请求、计算串行键、进入 `runLifecycleBody`；
4. **状态加载**：`beforeAgentExecution` 按 `(userId, sessionId)` 加载 `AgentState` 与版本号，构造 `CallExecution`；
5. **推理**：`reasoning` 取系统提示与工具 schema，经 `onReasoning` 中间件调模型，边生成边发事件；
6. **执行**：若模型要求工具，`acting` 经权限判定与 `onActing` 中间件执行，结果作为观察回灌，进入下一轮；
7. **收尾**：发 `AgentResultEvent` 与 `AgentEndEvent`，状态通过 CAS 写回后端，释放串行闸门与停机请求。

这条时间线会在后面反复出现。建议把它抄在纸上。所有"这个能力挂在哪里"的问题，都能在上面找到位置。

### 2.7 排错地图：从症状回到环节

| 症状 | 最可能断在哪一步 | 先查什么 |
|---|---|---|
| "无法解析模型" | 第 2 步之前 | classpath 有无模型扩展；provider 前缀；环境变量 |
| 工具"看起来没执行" | 第 6 步 | 权限判定是否短路；schema 里有没有该工具；是否被 `SchemaOnlyTool` 挂起 |
| 事件拼不成一回合 | 第 2/5 步 | 是否误用 `AgentEvent.id` 做关联键；是否漏了 `replyId` |
| 多轮之间"失忆" | 第 4/7 步 | 有没有配 `AgentStateStore`；`sessionId` 是否每次都变 |
| 并发时状态互相覆盖 | 第 4/7 步 | `sessionTurnGate()` 是否为 null；后端 `supportsVersioning()`；`conflictPolicy` |
| 成本突然升高 | 第 5 步 | `flushTrigger` 是否 ALWAYS；外层是否重复包了重试 |

这张表不是死记用的，而是把"抽象错误"翻译成"具体环节"的练习。每排查一次，就回头在时间线上标一个位置，几次之后整条链路就变成自己的知识，而不是书上的图。

本章出现的类型：`ReActAgent`（ReAct 主实现）、`ModelRegistry`（按 `provider:model` 解析模型 id）、`ModelConfig`（重试/fallback 配置）、`RuntimeContext`（每调用元数据）、`Msg`（消息单元，role + content blocks + metadata）、`ChatModelBase`（`final stream()` / `abstract doStream()`，无 retry/isDone/isLast/isPartialFailure）、`Version`（解析版本并生成统一 User-Agent）。完整类索引见附录。

---

# 第2篇 基础 · 看得懂内核

> **本篇定位** · 阶段 ② 基础（第 3–6 章）
> **前置**：第 2 章示例能跑通。
> **学完你能**：读懂一次调用在内核里经过的关卡；写一个工具并解释它如何进入模型上下文；把事件流正确关联成一回合；说清重试由谁负责、长期记忆在哪一层。
> **难度**：中，且**第 3 章是全篇最陡的一章**。第1次读可以先读 3.1 / 3.3 / 3.5，把 3.2（调用链）、3.4（per-call 作用域）、3.6（CAS）留到读完第 11 章再回头，它们本质上是「用得对」阶段的内容，放在这里只是为了让内核地图完整。
> **贯穿项目**：给助手装上查文档的工具，换一个模型，并把回答改成流式输出。

### 本章关键类型速查

| 类型 | 职责 |
|---|---|
| `ModelRegistry` | 模型注册表：SPI 发现 provider、按 id 解析模型实例 |
| `ChatModelBase` | 模型抽象基类：final stream() 模板方法 + 抽象 doStream() |
| `GenerateOptions` | 单次生成的参数集（温度、输出格式等） |
| `ChatResponse` | 一次模型调用的响应封装 |
| `ChatUsage` | token 用量统计：输入 / 输出 / 耗时 |
| `ModelConfig` | Agent 级模型配置：重试与 fallback |

### 本章小结

本章的目标不是「调通就完」，而是让你在第 1 次跑通时就知道引擎盖下面发生了什么：依赖为什么必须带模型扩展、字符串怎么变成实例、Reactor 为什么贯穿全程。2.7 的排错地图建议实际演练一遍。按症状定位环节的能力，从第 1 个 Agent 就开始练。


## 第 3 章 Agent 契约与生命周期

> **本章目标**：读懂一次 call 的完整生命周期：从串行闸门到 CallExecution 私有世界，再到回合末 CAS 落库；能解释同会话为何不打架、maxIters 触顶为何不是失败。

### 本章心智模型：有《排班手册》的客服

每位客服（Agent 实例）手里有一本《排班手册》。`ReActAgent` 的推理循环逻辑。每通电话是一次 `call`：**同一位客服同一时间只能接一通电话**（同会话串行闸门），但不同客服可以并行接不同客户的电话。
每通电话的「通话记录」不能写在桌面上（实例字段），因为这位客服可能同时被派去接另一通电话。所以每通电话都有自己独立的便签本，电话结束便签就销毁。这就是 `CallExecution` 存在的理由。
通话结束要把「客户档案」存档 = 状态持久化。两位客服同时改同一份档案就产生冲突，按手册里的冲突策略处置。而默认策略是直接覆盖，这正是第 11 章和第 20 章要展开的隐患。
**怎么验证**：对同一 sessionId 并发发起两次 call，观察串行化行为；把 conflictPolicy 改成 FAIL 再试一次，看冲突如何显式报错。

理解 Agent 的生命周期，是读懂后面所有章节的前提。这一章不堆 API，而是把一个调用从进来到出去、在框架内部到底经过了哪些关卡讲清楚，尤其是那些"看起来没发生什么、其实决定了正确性与并发行为"的暗桩。

这一章最该带走的三件事，恰恰都是反直觉的：`call` 与 `streamEvents` 内部跑的是同一条完整事件流、开销一致，只有 `ReActAgent` 会走中间件链（用户代理、A2A 代理等子类一个中间件都不走）；状态冲突默认 `OVERWRITE` 且发生在回合末尾，那时回复可能已吐给前端、工具副作用已执行，框架无法回滚，只会记一条 warn；`maxIters` 触顶不会抛异常或返回空，而是降级生成一段摘要作为终态，上层若把它当"成功完成"来统计，正确性就被悄悄放过。

### 3.1 接口体系与一处断代

`Agent` 是完整契约接口，它 `extends` 三个子接口：`ObservableAgent`（无回复地观测消息）、`CallableAgent`（可调用生成响应）、`StreamableAgent`（v1 粗粒度事件流）。其中 **`StreamableAgent` 整体 `@Deprecated(since="2.0.0", forRemoval=true)`**。

这带来一个反直觉后果：**按 `Agent` 接口做静态扫描会漏掉具体实现**，因为接口的父接口 `StreamableAgent` 已被标记废弃。请始终按具体类型（`ReActAgent` / `HarnessAgent`）枚举，而不要依赖接口体系的继承关系。

具体实现链：

| 类型 | 分类 | 关系 |
|---|---|---|
| `AgentBase` | 抽象类 | `implements Agent`，提供生命周期/钩子/订阅/中断基础设施 |
| `ReActAgent` | 实现 | `extends AgentBase`，`AutoCloseable`，ReAct 主实现 |
| `HarnessAgent` | 实现 | `implements Agent, AutoCloseable`，装饰器，持有 `ReActAgent delegate` |
| `UserAgent` | 实现 | `extends AgentBase`，**`forRemoval=true`**，不走中间件 |

### 3.2 调用链：七层入口与仅有的覆写点

```
call(msgs) / call(msgs, ctx) / callStructured(...)
  └─> callInternal(msgs, ctx, doCallFn)        [AgentBase 定义]
        └─> runLifecycle(...)
              ├─> Mono.using(acquireExecution, runInContext, releaseExecution)
              │     └─> runInContext: queue() / gateKey = callSerializationKey(rc)
              │           └─> serializeOnKey(gateKey, lifecycle)   ← 同 key FIFO 串行
              └─> runLifecycleBody: notifyPreCall → doCall → notifyPostCall
streamEvents(...)  ──> buildAgentStream(...)     [ReActAgent 独立路径，但同核心]
```

关键在：`callInternal` 全仓仅有一处覆写，在 `ReActAgent` 中。其覆写意图是：让 `onAgent` 中间件链在 `call` 与 `streamEvents` **两条路径都触发**，而非只有流式路径。具体做法是 `call` 不再直连 `doCall`，而是 `return buildAgentStream(...).filter(AgentResultEvent)`，用事件流反向萃取终态消息；`streamEvents` 同样委托给同一个 `buildAgentStream`。

推论（双重）：
- 好消息：中间件在 `call` 和 `streamEvents` 都生效，没有"只有流式才走中间件"的漏洞。
- 边界：中间件列表是 `ReActAgent` 的**私有字段**，`AgentBase` 不持有。凡不覆写 `callInternal` 的 `AgentBase` 子类（`UserAgent`、`A2aAgent`、`RemoteSubagentStub`）**一个中间件都不走**。

### 3.3 同会话串行闸门（第1级并发控制）

`AgentBase` 持有 `private final ConcurrentHashMap<Object, Mono<Void>> callGates`，这是 per-key 串行化的全部实现：

- 默认 `callSerializationKey` 返回 `null`（不串行）；`ReActAgent` 覆写为 `(userId, sessionId)` 槽位键，同一会话必须一次跑一个，不同会话可并行。
- `serializeOnKey` 用 `compute` 把当前调用链到"上一同名 key 的调用"之后，形成 FIFO 尾链；并在 `doFinally` 上**无论 complete/error/cancel 都释放**，不会泄漏。
- 这里有个隐蔽点：这个闸门**无超时、无排队上限、无"正在排队"信号**。一个迟迟不返回的调用会让同会话后续调用在框架内无限静默等待。它可靠不泄漏，但对外近乎黑盒，必须用上游超时/限流兜底。

### 3.4 per-call 作用域：为什么 Agent 实例可被并发调用

串行闸门只解决"同会话不并发"，但一个 Agent 实例仍可被多个不同会话并发调用。因此任何 per-call 可变状态都不能放在实例字段上。`ReActAgent` 用内部类 `CallExecution` 承载每调用作用域：`state`、`permissionEngine`、`slotKey`，以及 CAS 用的 `loadedVersion` 与 `APPEND_MERGE` 用的 `loadedContextSize`。进入调用时按 `(userId, sessionId)` 解析出槽位，并从 `AgentStateStore` **每次都重新加载**状态（注释明确说，相比一次 LLM 往返，一次 store 读成本可忽略，且分布式部署下本地缓存可能已过期）。实例级 `stateCache` 只是 side-channel 默认缓存，真正权威的 per-call 状态是 `CallExecution`，通过 Reactor 上下文流动，确保并发调用互不污染。

### 3.5 ReAct 主循环：maxIters 触顶是"降级摘要"而非失败

`maxIters` 是 `ReActAgent` 的构造期 `final` 字段（**默认 10**），但它不在循环外做总闸，而是在每轮 `reasoningAtBoundary(iter, ignoreMaxIters)` 进入时检查：`if (!ignoreMaxIters && iter >= maxIters) return summarizing().map(LoopDone::new);`。beta2 把主循环改成栈安全的扁平推进：`executeIteration` → `runLoop(new ReasoningStep(iter, false))`，`LoopState` 是一个 `sealed interface`（`ReasoningStep` / `ActingStep` / `LoopDone` 三个实现），`runLoop` 用一个 `AtomicReference<LoopState>` 加 `repeat(() -> !(current.get() instanceof LoopDone))` 一次一个阶段地推进，避免 reasoning 与 acting 相互递归造成的订阅栈累积。这个改动只换推进方式，不改 `maxIters` 语义。

一个常见误读是：迭代耗尽**不会抛异常、不会返回空回复**，而是降级进入 `summarizing()`，先把未完成的 pending tool_use 补成 error 结果，再发一个 `ExceedMaxItersEvent`，让模型基于现有上下文生成一段摘要作为终态。也就是说，`maxIters` 是"礼貌退出的安全阀"而非硬上限；真正可能以空回复结束的是另一套逻辑。对上层而言，"达到 maxIters"在业务语义上是"我尽力了，给你个总结"，**编排层不应把它当异常捕获**。

### 3.6 回合末状态持久化与 CAS 冲突处置

整轮跑完后，框架调用 `saveStateToSession` 落库。真正的 CAS 写入路径：

```java
stateStore.saveIfVersion(userId, sessionId, "agent_state", toSave, expectedVersion)
```

- 状态键 = `(userId, sessionId)` + 固定槽位名 `"agent_state"`。
- 若后端 `!supportsVersioning()` 或 `expectedVersion == UNVERSIONED`，退化为无条件写。
- 冲突后按 `conflictPolicy` 分支：

| 策略 | 行为 |
|---|---|
| `OVERWRITE`（**默认**） | 以 `UNVERSIONED` 无条件覆盖；有 `log.warn` 但状态已丢 |
| `FAIL` | 抛 `ConcurrentSessionModificationException`，**跳过写入** |
| `APPEND_MERGE` | 重载最新基线 + 追加新消息后重试 CAS；再失败抛异常 |

为什么最危险的策略反而是默认？默认值必须对最弱后端也能工作：接口默认 `supportsVersioning()=false`，在不支持版本化的后端上把 `FAIL` 设为默认，等于让所有并发写一上来就抛异常。框架选择可用性优先，把"升级到一致性"的责任显式交给用户：显式换版本化后端、显式配 `FAIL`，两步都做了才进入严格模式。

有两个事实特别容易让人栽跟头：

1. **默认 `OVERWRITE` 会静默吞掉并发冲突的会话状态。且只要 `AgentStateStore.supportsVersioning()` 默认 `false`、其 `saveIfVersion` 默认退化成 `save`，`conflictPolicy` 配置形同虚设，等于永远 last-writer-wins。
2. `AgentStateStore.supportsVersioning()` 接口默认 `false`，但 `InMemoryAgentStateStore` 等实现覆写为 `true`（12 个实现及其版本化分类见 20.2 节）。不接入支持版本化的后端，CAS 与所有冲突策略在语义上全部失效。

> `ConflictPolicy` 的官方警告：CAS 失败发生在回合**末尾**，回复可能已流式吐出、工具副作用可能已执行，策略无法回滚这些。此外 `APPEND_MERGE` 对 compaction/summary 回合**不安全**。

### 3.7 给架构师的提醒（生命周期）

1. **默认 `OVERWRITE` 静默丢状态**：冲突发生在回合末尾，无法回滚；且 `supportsVersioning()=false` 时 CAS 整体退化。
2. **串行闸门无超时/上限/信号**：必须用上游超时兜底。
3. **`maxIters` 触顶是降级摘要而非失败**：编排层不要误判。
4. **跨实例互斥不属于 core**：core 层 `callGates` 是实例级；跨节点闸门在 harness 层（见第 11 章）。
5. **统一横切只对 ReActAgent 体系生效**：`UserAgent`/`A2aAgent`/`RemoteSubagentStub` 不走中间件。

### 3.8 call 的三层结构：从入口到内核

`AgentBase.call(List<Msg>)` 是 `final` 方法，源码里只有一行：`return callInternal(msgs, null, this::doCall);`。真正可扩展的是受保护的 `callInternal(msgs, context, doCallFn)`。它调用 `runLifecycle(msgs, doCallFn)`，并在 `context` 非空时用 `contextWrite` 把上下文写进 Reactor Context。

`runLifecycle` 是生命周期主体，结构是 `Mono.using(acquireExecution, resource -> ..., releaseExecution, true)`。这个 `using` 保证无论成功、失败还是取消，`releaseExecution` 都会被调用。在资源内部，它用 `Mono.deferContextual` 读回本次调用的 `RuntimeContext`，做三件事：注册优雅停机请求（按本次调用的 `requestId`，不按 agent id。后者会把并发调用折叠成一条）、计算 `callSerializationKey`、用 `Mono.defer` 包装 `runLifecycleBody` 让闸门放行后才真正执行。

`runLifecycleBody` 是业务链：`beforeAgentExecution` 产生本次调用的 per-call scope → 绑定停机请求 → `TracerRegistry.get().callAgent(...)` 包裹 `notifyPreCall → doCallFn → notifyPostCall → onErrorResume`。scope 非空时通过 `CALL_SCOPE_KEY` 写进 Reactor Context。

注意链上有两个不同的"调用实现"：传给 `callInternal` 的 `doCallFn` 是函数参数，子类可以替换；`AgentBase.doCall` 是抽象方法，由 `ReActAgent` 实现为推理循环。`callInternal` 存在的意义，正是让子类能在不碰生命周期的前提下替换整条调用的外层包装。

### 3.9 ReActAgent 为什么覆写 callInternal

`ReActAgent.callInternal` 的实现是：`buildAgentStream(...)` 之后 `filter(AgentResultEvent) → cast → map(getResult) → takeLast(1) → next()`。

`buildAgentStream` 把整个调用变成一个事件流：`Flux.create` 里先发 `AgentStartEvent`，再**直接调用 `runLifecycle`**（源码注释明确写着 not `call()`。避免 `onAgent` 链被应用第 2 次），最终在 `doFinally` 里发 `AgentEndEvent` 并 complete。中间由 `AgentResultEvent` 承载最终 `Msg`，位置就在 `AgentEndEvent` 之前。

于是 `call()` 与 `streamEvents()` 的关系可以精确描述为：**后者是完整实现，前者是只取 `AgentResultEvent` 结果的特化视图**。这解释了为什么两者开销一致。跑的是同一个 `buildAgentStream`，没有两套推理路径。

`takeLast(1)` 还有个容易忽略的语义：取的是**末尾一个** `AgentResultEvent`。若推理中产生中间结果事件，调用方拿到的始终是终态。事件 sink 则通过 `EVENT_SINK_KEY` 与 `AgentEventEmitter.CONTEXT_KEY` 传播给推理与执行阶段。源码里还有一个特判。调用来自已废弃的子代理事件总线路径时不安装 emitter，否则子代理事件会路由进内部 sink 并被 `callInternal` 的 filter 过滤掉，调用方反而看不到。这说明事件流不是简单日志：它有明确的路由归属。

### 3.10 serializeOnKey：同会话串行的实现

`AgentBase` 维护 `ConcurrentHashMap<Object, Mono<Void>> callGates`。key 是串行键，value 是**当前队列中末尾一个调用**的完成信号。默认 `callSerializationKey(rc)` 返回 `null`（不串行）；`ReActAgent` 覆写为 `(userId, sessionId)` 槽位键。

`serializeOnKey` 的实现只有十几行，每一步都有用意：

1. `Sinks.Empty<Void> release` 创建一次性完成信号；
2. `callGates.compute(key, ...)` 。原子地"取出前一个 tail，把 `previous[0].then(release.asMono()).cache()` 设为新 tail"，否则并发调用会读到同一前驱；`.cache()` 让后续订阅共享同一次完成；
3. `tail.subscribe(...)` 空订阅推动链条前进，错误与完成回调里都执行 `callGates.remove(key, tail)`。门槛的移除发生在 tail 结束时；被取消的中间项也继续等前驱（源码注释：否则 A → B(取消) → C 会在 A 仍持有会话状态时放行 C）；
4. `return previous[0].then(action).doFinally(sig -> release.tryEmitEmpty())` 。等前一个 tail 结束再执行本次动作；tail 尾端是 release 信号，无论前驱成败都正常完成，所以不需要 `onErrorComplete`，任何终止信号都发出释放。

代价也很清楚：**没有超时、没有排队上限、没有"忙"信号**。同会话第 2 个调用只是安静地等；上游 HTTP 有超时的话，用户看到的是请求超时而非"会话忙"。这正是跨实例场景必须再叠一层 `SessionTurnGate` 的原因。那一层有 `TurnBusyException`，能明确拒绝而不是无限等待。

### 3.11 CallExecution：一次调用的私有世界

`ReActAgent` 每次调用都构造一个 `CallExecution`，它是一组只属于本次调用的字段：

| 字段 | 作用 |
|---|---|
| `state` | 本次加载的 `AgentState`，不是实例级共享对象 |
| `permissionEngine` | 本次调用的权限判定器，规则从 context 快照 |
| `slotKey` | `(userId, sessionId)` 槽位键，决定串行与状态落点 |
| `loadedVersion` | 加载时观察到的版本，回写用于 CAS；不支持版本化时是 `UNVERSIONED` |
| `loadedContextSize` | 加载时上下文长度，`APPEND_MERGE` 策略需要 |
| `systemMsg` | 本次系统提示，由 `PreCallEvent` 传播，不污染其他调用 |
| `eventSink` / `externalEventEmitter` | 本次事件出口；后者用于子代理事件转发 |
| `rc` | 调用方传入的 `RuntimeContext`，推理循环直接读它而非实例字段 |
| `soTool` / `soResultMsg` / `nativeResponseFormat` | 结构化输出的 per-call 状态，不注册到共享 toolkit |

末尾一组尤其关键：结构化输出工具挂在 per-call scope 上，**不注册到共享 toolkit**。两个并发调用要求不同结构时不会互相污染。这是"per-call 状态不进实例字段"这条纪律最直接的好处。这些字段通过 `CALL_SCOPE_KEY` 在链里传递，`doCall` 与 `handleInterrupt` 都从 Context 取回。同一个实例因此能并发服务多个会话，前提是状态后端与串行闸门也配对了。

### 3.12 推理与执行：一个循环的完整路径

`reasoning(iter, ignoreMaxIters)` 先过 host 边界，再到 `reasoningAtBoundary` 检查 `iter >= maxIters`，触顶走 `summarizing().map(LoopDone::new)`（生成摘要作为终态，不是抛异常）。两个方法现在都返回 `Mono<LoopState>`，由 `runLoop` 的 `repeat` 统一推进下一阶段，不再互相递归。否则依次：`checkInterrupted()` → `firePreReasoning` → 决定 `GenerateOptions` → `prependSystemMsg` → `toolkit.getToolSchemas(activatedGroups)`（**每轮实时取**，这是 schema 实时生成的源码证据）→ `MiddlewareChain.build(onReasoning)` 包裹 `reasoningStream` → 边发事件边收集 → `context.buildFinalMessage()`。

中间件可以在 reasoning 阶段发 `RequestStopEvent`。源码用 `AtomicReference` 记住第 1 个 stop，待流耗尽后在边界统一发布，并且**仍把已生成的消息加入上下文**，这样下次调用能从 pending tool calls 继续。

`acting(iter)` 先找 pending tool calls。没有待执行工具时，若最近工具调用全被拒，走 `emitAllToolsDeniedThroughMiddleware`；否则返回下一个 `LoopState`，由 `runLoop` 推进下一轮 reasoning。有工具时：`firePreActing` → `MiddlewareChain.build(onActing)` → `actingStream` → `evaluatePermissions` → 按 `ToolResultBlock.isSuspended()` 分成 `successPairs` 与 `pendingPairs`。全部挂起返回 suspended 消息；有成功结果时逐个走 `notifyPostActingHook`，`syncToolkitToState(state)` 后返回下一步状态，由 `runLoop` 推进。

这段源码解释了三个此前只能靠记忆的结论：中间件为什么对所有协议统一生效（挂在 reasoning 与 acting 两个核心入口）；工具组激活态为什么下一轮立即生效（每轮重新调 `getToolSchemas`）；HITL 为什么是"挂起而非失败"（pendingPairs 被单独保留，等待外部回灌）。

### 3.13 状态落库与中断：失败路径也要正确

`saveStateToSession(scope)` 的顺序是：`syncToolkitToState` → 解析 `slotKey` → `persistAgentStateCas(userId, sessionId, slotKey, state, loadedVersion, loadedContextSize)` → 若返回非 `UNVERSIONED`，更新 `scope.loadedVersion` → 整段 `subscribeOn(boundedElastic())`。放走 IO 线程池是因为存储访问可能阻塞，不能占用推理调度器。

失败路径同样讲究。`saveStateAfterCallFailure` 在调用失败后尽力保存**已安全积累的**状态，再把原始失败重新抛出；保存自身的失败只作为 suppressed 附上。但有一个明确例外：`InterruptedException` 被跳过。中断已由 `handleInterrupt` 端到端处理，它会先对账推理阶段产生的悬空 `tool_use`（为待执行工具合成错误结果），再统一持久化。在这里抢先保存会写入"有 tool_use 却没有对应 tool result"的不一致状态。

`reasoning` 对中断的处理也体现这条纪律：收到 `InterruptedException` 时检查来源是否 `SYSTEM`、以及 `partialReasoningPolicy()` 是否 `DISCARD`；两者同时满足才丢弃部分推理消息，否则仍加入上下文。系统优雅停机与非系统中断因此有不同语义，且差异来自配置项而非硬编码分支。

状态持久化不是"调用结束把对象写回去"，它要和串行闸门、冲突策略、中断对账、结构化输出一起考虑。任何一处省略，都会在并发或异常路径上暴露。这是后面强调"三者缺一不可"的源码依据。

本章出现的类型：`ObservableAgent`（无回复观测）、`CallableAgent`（可调用生成响应）、`StreamableAgent`（v1 粗粒度事件流，forRemoval）、`Agent`（完整契约）、`AgentBase`（生命周期/钩子/订阅/中断基础设施）、`ReActAgent`（ReAct 主实现）、`RunControl`（单次执行的取消+中断控制）、`RuntimeContext`（每调用元数据）、`Event`（@Deprecated）。完整类索引见附录。

---

### 本章关键类型速查

| 类型 | 职责 |
|---|---|
| `AgentStateStore` | KV 状态存储 SPI：save / get / saveIfVersion（CAS） |
| `ConflictPolicy` | 并发写冲突策略：OVERWRITE / FAIL / APPEND_MERGE |
| `CallExecution` | 一次调用的私有执行作用域，回合结束即销毁 |
| `ReactConfig` | ReAct 配置：maxIters 与 stopOnReject |
| `RunControl` | 单次执行的取消 + 中断控制 |
| `RuntimeContext` | 每次调用的元数据：session / user / 属性 |
| `AgentState` | 单 Agent 可变运行时状态：context / summary / replyId / curIter |
| `ConcurrentSessionModificationException` | CAS 冲突时显式抛出的异常 |

### 本章小结

本章把「调用一个 Agent」拆成了可以逐段检查的链路：入口闸门 → 私有作用域 → 推理/执行循环 → 状态落库。三个最值钱的结论：call 与 streamEvents 是同一件事的两种观察角度；maxIters 触顶是降级摘要而非失败；默认 OVERWRITE 意味着冲突被静默吞掉。这三点会在第 11、20、23 章反复出现。


## 第 4 章 工具系统：schema 是每轮实时算出来的

> **本章目标**：掌握工具的声明式契约：注解如何变成 schema、为什么 schema 每轮实时生成、执行链上挂起与拒绝的语义；能注册自己的工具并预判 schema 输出。

### 本章心智模型：新员工的家当

把 Agent 想成一名新员工：**工具是他能操作的设备**，每样设备都有说明书（schema），大模型靠说明书决定何时按哪个按钮；**Formatter 是公司公文模板**，产出消息要按模板排版；**Credential 是他的工牌**，密钥锁在保险柜（CredentialStore）里，不写在便签上；**Workspace 是他的工位**，文件操作不出自己的桌面。
工具是**声明式**的：每个工具用 schema 描述「我收什么参数、返回什么」，实现本身只是一段 Java 函数。`@Tool` / `@ToolParam` 注解就是写说明书的 DSL。注解缺失或参数名漏填，说明书就残缺，模型要么不敢调、要么调错。
**怎么验证**：注册一个故意漏 `@ToolParam.name()` 的工具，看启动报错；再注册一个完整版本，打印 `getToolSchemas()` 的输出对照。说明书长什么样，一眼便知。

> 读完本章你能回答：为什么改了工具组的激活状态，下一轮模型看到的工具面立刻变了？为什么"构造期快照"会喂给模型一份过期工具列表？以及你写的 `@Tool` 方法，框架究竟怎么把它变成模型能调用的工具。

### 本章路线

| 小节 | 讲什么 | 回答什么问题 |
|---|---|---|
| 4.1 | 工具面的动态性 | 为什么工具清单会"变脸"，构造期快照错在哪 |
| 4.2 | 注解到 schema 的桥接 | `@Tool` 方法究竟怎么变成模型能调用的工具 |
| 4.3 | `Toolkit` 的门面与九个协作者 | 门面之下由谁分工 |
| 4.4 | schema 每轮实时生成 | 为什么说 schema 不是构造期快照 |
| 4.5 | 工具执行链 | 模型请求到结果回灌经过哪些站，权限排在哪 |
| 4.6 | 挂起、拒绝与 SchemaOnlyTool | HITL 与外部执行在工具系统里怎么体现 |
| 4.7 | MCP 工具 | 发现可以缓存，连接为什么不自愈 |
| 4.8 | 你该怎么用 | 落到动手操作的四条守则 |

### 4.1 一个会"变脸"的工具面

你多半接手过这样一个 Agent：配置没动，它却突然"忘了"某个工具。这往往不是框架的 bug，而是上层缓存了工具清单的**构造期快照**。

在 AgentScope-Java 里，工具不是 Agent 构造时就焊死的：一个 tool group 有激活态，`SchemaOnlyTool` 这类外部工具是运行时才注入的。激活态一变，下一轮推理时 `ReActAgent` 调 `Toolkit.getToolSchemas(...)` 拿到的清单就不一样。如果你在别处把"构造时这批工具"存了下来，之后喂给模型的，就是一份**过期工具面**。

要丢掉的第1个心智模型是：工具面在框架眼里是**活的**，每次迭代重新算。本章就顺着这条线，把工具系统拆开。

### 4.2 框架怎么把 `@Tool` 变成模型能调用的工具

最简单的定义方式，是一个注解：

```java
// WeatherTools.java
package com.example.agent;

import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;

public class WeatherTools {
    @Tool(name = "get_weather", description = "查询城市天气")
    public String weather(
            @ToolParam(name = "city", description = "城市名", required = true) String city,
            @ToolParam(name = "unit", description = "单位 C|F", required = false) String unit) {
        return city + ": 25 " + ("F".equalsIgnoreCase(unit) ? "°F" : "°C");
    }
}
```

框架通过 `ReflectiveFunctionTool` 反射读取方法签名与 `@ToolParam`，用 victools 的 JSON Schema 模块生成参数 schema；返回值经 `DefaultToolResultConverter` 转成 `ToolResultBlock`，再经 `ToolResultMessageBuilder` 包成 `Msg(TOOL)` 回灌模型。模型看到的"设备说明书"（schema）和你写的实现细节，是两件事，这正是工具**声明式**设计的落脚点。

几个实战上很重要的细节：

- **schema 来自声明，不是实现**。模型只看得到参数名、类型、描述，看不到你的方法体。所以"描述写得含糊"等价于"工具不好用"，与代码质量无关。
- **`@ToolParam.name()` 必填**。漏掉它连编译都过不了。注解元素没有 `default`。这是框架刻意用编译期错误挡住一类运行时才发现的 schema 缺失。两段看着相似的注解，一段能跑一段报 `missing required element`，根因往往在这。
- **返回值要能转成结果块**。`ToolResultConverter` 负责把方法返回值变为 `ToolResultBlock`；返回复杂对象时，先确认 converters 里有没有对应实现，否则模型拿到的是无意义的字符串。

### 4.3 Toolkit 的内部结构：门面与九个协作者

门面之下是分工。`Toolkit` 表面上是一个"注册/检索/执行"的门面，内部却委派给九个协作者：`ToolRegistry` 与 `ToolGroupManager`（工具实例表与组激活态）、`ToolExecutor`（执行与校验）、`ToolSchemaProvider` 与 `ToolSchemaGenerator`（schema 生成）、`ToolMethodInvoker`（注解方法的反射调用与结果转换）、`MetaToolFactory`（meta 工具）、`McpClientManager`（MCP 客户端管理）与 `ToolkitConfig`（配置对象）。构造器里先把这些组件建好，`registerTool(Object)`、`registerToolGroup(ToolGroup)`、`getToolSchemas()` 都只是转调。

### 4.4 为什么 schema 每轮实时算，而不是构造期快照

理解了这组协作者的拆分，才能回答"为什么 schema 是活的"。`Toolkit` 有三个真实的 `getToolSchemas` 重载：

```
getToolSchemas()                                   // 无参版本，拿全部工具
getToolSchemas(Collection<String>)                 // per-call 版本，只拿激活组里的工具
getToolSchemas(Collection<String>, ToolRequestConfig)   // 运行期主力
```

运行期主力那一个，先按激活组过滤内部 registry，再依据 `requestConfig.hidesBackend()` 与 `overrides()` 决定隐藏/覆盖，最终把 `SchemaOnlyTool` 的 schema 追加进去，**全程不改动共享注册表**。

而 `ReActAgent.reasoning` 里调用的正是 per-call 版本，参数是 `state.getToolContext().getActivatedGroups()`。**状态里的激活组每轮都可能不同**，所以喂给模型的工具面每轮都重新算。

设计意图很清楚：支持**动态工具面**，运行时装配、技能按需激活、外部工具按请求注入，都建立在这之上。代价是：任何"构造期快照"的假设都不成立，因为构造期 `deep-copy` 的是 `Toolkit` 实例，不是 schema。激活态一变，下一轮 schema 立刻不同。这也解释了那个常见的误判：有人在 Agent 构造时把 `toolkit.getToolSchemas()` 的结果缓存下来，之后自己拼请求。那份快照不会反映组激活态的变化，模型看到的永远是首版工具清单。框架没有这个 bug，因为框架从不缓存。它在每一轮 `reasoning` 里都重新取。所以如果你要在上层缓存工具面，必须自己明确失效时机；否则你以为模型"忘了"工具，其实是你的快照过期了。

### 4.5 工具执行链：从模型请求到结果回灌

schema 算出来之后，轮到执行。`actingStream` 的完整顺序是：`evaluatePermissions(toolCalls)` → 分离出需要人工确认的 `pendingAsk` → 执行可自动放行的工具 → 为每个调用发 `ToolResultStartEvent` → 增量事件 → `ToolResultEndEvent`，并把执行结果写进 `resultHolder`。

工具调用侧的链路为 `ToolCallParam` 封装 → `ToolValidator`（JSON Schema 校验，含 HITL 结果匹配）→ `ToolExecutor`（单/批、并行用 `Flux.mergeSequential` 保序、超时/重试/调度）→ `ToolMethodInvoker`（反射调用）→ `ToolResultConverter` → `ToolResultMessageBuilder`。执行由 `ToolExecutor` 承担：它先校验参数，再按配置并行或串行执行，并处理超时。关键点：并行**保序**由框架解决。

框架对工具调用没有内建重试（与模型层的默认 3 次重试是两套配置）。工具抛异常默认转成 `ToolResultBlock` 交回模型判断，**不中断循环**（除非显式声明致命），让模型自己决定换工具还是重试。如果你在外面再包一层重试，工具侧的错误会被放大成多次调用，产生重复副作用。

权限判定排在真正执行之前，且有自己的优先级链（第 9 章展开）。这条顺序很关键：**先判权限，再执行**，而不是执行时顺带问一句。否则一个被拒绝的工具可能已经产生了副作用。

### 4.6 挂起、拒绝与 SchemaOnlyTool

执行链上还有两类特殊结局：挂起与拒绝。`ToolResultBlock.isSuspended()` 是 HITL 的关键信号。`acting` 拿到结果后按它把结果分成两组：成功的 `successPairs` 与挂起的 `pendingPairs`。全部挂起时返回 suspended 消息等待外部回灌；部分挂起时先处理成功项，最终仍把挂起项带上。

`SchemaOnlyTool` 是这套机制的极端形态：它 `super(... externalTool(true) ...)` 标记永不本地执行，`callAsync` 直接 `Mono.error(new ToolSuspendException())`。**永远 suspend**，因为框架只向模型暴露 schema，执行权始终在外部。只要外部没接管执行，调用必然挂起。典型的用法是"需要人工审批的操作"。模型可以请求调用，但真正的执行由外部系统在审批通过后完成，结果再以 `ExternalExecutionResultEvent` 回灌。这也解释了为什么 HITL 不是一个开关而是一套事件配对机制，它是"人在回路 / 外部执行"在工具系统里的**基础设施**，而非某个上层功能。

另一个容易混淆的是 `AllToolsDeniedEvent`。当模型请求的工具全部被拒时，框架发的是这个**告警**事件，不是终止信号；真正的终止靠中间件续发 `RequestStopEvent(GenerateReason.ALL_TOOLS_DENIED)`。上层若把告警当终止，会重复计数或提前结束 UI 状态。

### 4.7 MCP 工具：发现可以缓存，连接不会自愈

外部工具的另一条接入路径是 MCP，它的行为模式恰好相反：发现可以缓存，连接不会自愈。通过 MCP 接入的工具，工具列表在客户端初始化后会被缓存，这是协议行为。但**连接断开不会自动重连**。框架没有内建重连循环。`McpClientBuilder` 提供 StdIO / SSE / StreamableHTTP 三种传输，默认请求超时 120s、初始化超时 30s；它是"连接构建器"而非"连接守护者"。整个 mcp 包内检索 `reconnect`/`resume`/`onDisconnect` 均零命中：断线后既不会自动重连，也不会把失效客户端从 registry 剔除，`cachedTools` 一旦拿到旧定义，后续 `getCachedTool` 仍返回陈旧条目。

生产环境里，长时间运行的 Agent 遇到 MCP 服务端重启、网络抖动后，会带着一份"过期但仍在 schema 里"的工具清单继续跑，调用时才失败。因此在自己的适配层实现重连是明确的上层职责（第 9 章的实战会给出做法）。判断要不要自己兜底，问一句：这个工具在断线时能不能以可预期的错误返回，并且能被上游重试而不产生重复副作用？不能，就必须加重连与健康检查。

beta2 在连接不自愈这条之外加了可选的元数据出口：`McpClientBuilder.resultCustomizers(...)` 接受 `McpToolResultCustomizer` 列表，把定制后的结果写进 `METADATA_MCP_RESULT_META`（`io.agentscope/mcpResultMeta`）。框架**不自动外露服务端的原始 `_meta`**，没有注册 customizer 时结果元数据是空 Map；customizer 抛异常时它对元数据的改动被丢弃，不会污染返回值。这是「观测可加、事实不改」的又一次体现。

### 4.8 你该怎么用

把上面的机制收拢成动手操作的四条守则：

- 写 `@Tool`：每个 `@ToolParam` 显式给 `name()`，否则编译不过；描述写清，它直接决定模型何时调、传什么。
- 不要缓存工具面，或缓存时必须绑定明确失效时机，构造期快照假设不成立。
- 需要人在回路：用 `SchemaOnlyTool` 把执行甩给外部，而不是真去执行。
- 用 MCP：把断线重连当成你自己的责任，别指望框架兜底。

本章出现的类型**（完整类索引见附录）：`Toolkit`（注册/检索/执行门面，委派 5 个 manager + 4 个核心组件，共九个协作者）、`ReflectiveFunctionTool`（`@Tool` 反射桥接）、`SchemaOnlyTool`（仅 schema，永远 suspend）、`ToolExecutor`（执行/并行/超时）、`ToolResultConverter`（返回值 → 结果块）。

---

### 本章关键类型速查

| 类型 | 职责 |
|---|---|
| `Toolkit` | 工具注册 / 检索 / 执行门面，内部委派五个 manager |
| `AgentTool` | 工具统一契约：名称 / 描述 / 参数 schema / 调用 |
| `ToolBase` | 权限 + 并发安全 + 外部工具标记的基类 |
| `ReflectiveFunctionTool` | 把 @Tool 方法反射桥接成 AgentTool |
| `SchemaOnlyTool` | 仅 schema 的外部工具，调用即挂起等待外部执行 |
| `ToolExecutor` | 单 / 批执行、并行、超时、重试的调度器 |
| `ToolSchemaProvider` | 按激活组过滤并生成 ToolSchema |
| `ToolParam` | 参数注解：name（必填）/ required / description |
| `ToolGroup` | 工具组：按需激活与最小授权的载体 |
| `McpClientBuilder` | MCP 连接构建器：三种传输，不含重连 |

### 本章小结

本章的核心命题写在标题里：schema 是每轮实时算出来的，不是构造期快照。理解了这一点，工具组动态激活、技能带工具、MCP 工具晚到等行为都成了必然。执行链上最核心的两个语义：挂起（SchemaOnlyTool 永远 suspend，等外部执行完回灌）与拒绝（stopOnReject 决定拒绝后停不停）。

---

## 第 5 章 事件体系

> **本章目标**：分清消息与事件两个概念，掌握 replyId 关联、三段式增量与 AgentResultEvent 的终态地位；能按事件流正确渲染前端。

### 本章心智模型：一场足球赛的直播

**消息（Msg）是场上传递的球**：用户提问、助手回答、工具结果，都是实质内容。**事件（AgentEvent）是解说员的实时旁白**：比赛开始、起脚远射、球进了。旁白不进比赛记录，但前端和可观测系统靠它实时看到进度。一场比赛上百条旁白，写进比赛报告的只有几条消息。**tracing 是赛后技术统计**：谁跑了多远、哪个战术用了几次，复盘用。三者性质不同：消息是素材、事件是过程、追踪是审计。
最容易混的是「终态」：文本增量一点点吐，但真正的结论由 `AgentResultEvent` 承载，而且它**不带 replyId**。它是结论本身，不是某条回复的续集。前端若把它当增量拼接，就会出重复内容。
**怎么验证**：订阅一次完整事件流，按「带不带 replyId」分两组打印。结论事件永远落在另一组，这个分界就是渲染逻辑的分界。

### 先走一遍：一条完整事件流的全程解剖

概念只有放进一条真实的事件流里，才能看清各自的位置。下面是一次最常见的调用。用户问天气，Agent 调用 `get_weather`，再总结回答。的完整事件序列（字段名取自事件类源码，事件常量取自 `AgentEventType`）：

```text
用户消息：「北京明天天气如何？」      消费方式：streamEvents()

AgentStartEvent(sessionId, replyId=R, name, role="assistant")
│                                     ← 顶层 replyId=R，整次调用只生成一次（5.2）
├─ 第 1 轮推理（本次模型调用的 callId=C1）
│   ModelCallStartEvent(replyId=C1)
│   ThinkingBlockStart/Delta/End(replyId=C1, blockId="thinking")
│   TextBlockStart/Delta/End(replyId=C1, blockId="text")        「我先查一下天气」
│   ToolCallStart/Delta/End(replyId=C1, toolCallId=T1, name=get_weather)
│   ModelCallEndEvent(replyId=C1, chatUsage)                    ← token 用量在这里（21.4）
├─ 工具执行（本次执行的 actingReplyId=A1）
│   ToolResultStartEvent(replyId=A1, toolCallId=T1)
│   ToolResultTextDeltaEvent(replyId=A1, toolCallId=T1, …)      「北京: 晴 25°C」
│   ToolResultEndEvent(replyId=A1, toolCallId=T1, state=SUCCESS)
├─ 第 2 轮推理（callId=C2）
│   ModelCallStartEvent(replyId=C2)
│   TextBlockStart/Delta/End(replyId=C2, blockId="text")        最终回答
│   ModelCallEndEvent(replyId=C2)
AgentResultEvent(result=最终 Msg)                              ← 不带 replyId（5.6）
AgentEndEvent(replyId=R)                                       ← 与开头同一个 R（5.6）
```

注意三处 `replyId=R` 是**同一个值**，而 C1、A1、C2 是三个互不相同的值。它们全部装在事件类的 `replyId` 字段里。也就是说**同一个字段在同一次调用里会先后出现三种身份**：顶层生命周期 ID、每次模型调用的 callId、每次执行的 actingReplyId。这不是设计冗余，而是三个分组需求各有各的最小作用域（5.2 展开）；但它也意味着 join 事件之前必须先问一句"这段流的 replyId 属于哪套"，否则永远 join 不上。

如果 `get_weather` 配置为需要用户确认（HITL），执行段会替换成：

```text
ToolResultStart/Delta/End(state=DENIED)    ← 仅当存在被拒工具
RequireUserConfirmEvent(replyId=A1, toolCalls=[get_weather])   ← 挂起请求
RequestStopEvent("permission asking", PERMISSION_ASKING)
AgentResultEvent(result=PERMISSION_ASKING 的 Msg)
AgentEndEvent(replyId=R)                   ← 本轮照常收尾，没有"暂停"事件类型
```

用户批准后的恢复是**一次新的调用**：先发新的 `AgentStartEvent`（新的顶层 replyId），随后 `UserConfirmResultEvent(replyId=A1)`。用**旧 A1** 与刚才的确认请求配对（框架把 A1 存进了消息元数据，跨调用取回），然后 `ToolResultStart → TextDelta → End(SUCCESS)`，回到第 2 轮推理。配对键是 actingReplyId 而不是顶层 replyId，这是 5.5 里「HITL 两事件可配对」的精确含义。

这条流里有几个值得停下来追问的地方：`replyId` 为什么一会儿是 R、一会儿是 C、一会儿是 A？推理段和执行段的事件各靠什么归并？为什么终态有两个事件？剩下的各节就按这条流的顺序，一个一个回答。每一节讲的都是这条流上的一段：

| 小节 | 对应流中的哪一段 | 回答什么问题 |
|---|---|---|
| 5.1 | 全流 | 词汇表：AgentEvent 与 32 个子类 |
| 5.2 | Start / End 上的 R，块事件上的 C，工具结果上的 A | 一个 `replyId` 字段为什么装了三套 ID |
| 5.3 | 推理段的块事件 | 三段式增量为什么缺一不可 |
| 5.4 | 跨段归并 | join 该用哪个键，哪些字段当不了针 |
| 5.5 | 流中的特例 | 四类不带 replyId 的事件：告警与终止之分 |
| 5.6 | 流的收尾 | `AgentResultEvent` 与 `AgentEndEvent` 谁先谁后 |
| 5.7 | 消费侧 | 事件流接进追踪体系时用什么关联 |
| 5.8 | 易混概念 | 框架里的两套"任务"不是一回事 |
| 5.9 | 流的出口 | 序列化、协议转换与落库 |

### 5.1 AgentEvent 的设计

`AgentEvent` 是抽象基类，由 `@JsonSubTypes` 声明 **32 个具体子类**，每个子类对应一个 `type` 判别值（完整清单见附录 A）。这是框架与上层（追踪、UI、协议转换）交互的统一语汇。

32 个子类按语义分七组，每组对应消费侧的一种处理方式：**输入**（用户消息进流）、**推理**（模型调用起止与文本/思考块的三段式增量）、**工具**（ToolCall 起止与 ToolResult 流式内容）、**子代理**（spawn 与子代理事件回传）、**输出**（终态结果）、**系统**（会话起止）、**特殊**（不带 replyId 的四类，5.5 专讲）。分组之所以重要：拿到不认识的事件类型，先归组再定策略。内容组要拼接、生命周期组要配对、特殊组要旁路，混着处理是事件消费 bug 的高发区。词汇表立起来了，回到那条事件流：先看被反复出现的 `replyId` 到底是什么。

### 5.2 replyId 从哪里来：一个字段，三套 ID

`ReActAgent.buildAgentStream`（内部实现 `buildIdentifiedAgentStream`）的首行就是 `String replyId = UUID.randomUUID().toString().replace("-", "")`。这是**顶层生命周期 ID**：整次调用只生成一次，`Flux.create` 里第 1 个事件 `AgentStartEvent(sessionId, replyId, name)` 与结尾 `doFinally` 的 `AgentEndEvent(replyId)` 用的是同一个值。Start 和 End 靠它配对，中间的块级事件**不携带它**。

第 2 套是**模型调用 ID（callId）**：每次 reasoning 在 `modelCallStream` 里新生成一个，`ModelCallStartEvent` / `ModelCallEndEvent` 与全部块事件（`TextBlockStart/Delta/End`、`ThinkingBlock*`、`ToolCall*`）的 `replyId` 字段装的都是它。多轮推理就有多个 callId。对应解剖图里的 C1、C2。

第 3 套是**执行 ID（actingReplyId）**：每次 acting 迭代在 `executeIteration` 里新生成一个，`ToolResultStart / TextDelta / DataDelta / End` 与 HITL 的 `RequireUserConfirmEvent` / `UserConfirmResultEvent` 用的都是它。对应解剖图里的 A1。所以同一轮里，推理块事件与工具结果事件的关联键**并不相同**。

把三套混成一谈有一个立即可见的后果：拿块事件的 `replyId` 去和 `ToolResult` 事件的 `replyId` 做 join，永远 join 不上。它们根本不是同一个 ID。正确的 join 路径是靠 `toolCallId`（它在 `ToolCallStart/End` 与 `ToolResult*` 两边全程一致），而不是靠 replyId。按 Agent 调用分组用 trace/span（5.7），按模型调用分组用 callId，按执行轮分组用 actingReplyId。三个需求，三把钥匙。

事件 sink 通过 `EVENT_SINK_KEY` 写进 Reactor Context；推理与执行阶段用 `publishEvent` 把细粒度事件推回同一个 Flux。`AgentEventEmitter.CONTEXT_KEY` 则为工具代码提供注入出口。二者分工明确：框架内部事件走 sink，工具主动产生的事件走 emitter。

认识了三套 ID，下一个问题是：装在同一个 callId 下的那些块事件，为什么总是三个三个地来。

### 5.3 三段式增量：为什么 Start / Delta / End 缺一不可

流式内容的事件序列是 `TextBlockStartEvent` → `TextBlockDeltaEvent`* → `TextBlockEndEvent`，工具结果同理有 `ToolResultStartEvent` → `ToolResultTextDeltaEvent` / `ToolResultDataDeltaEvent` → `ToolResultEndEvent`。

这种三分结构不是为了啰嗦，而是为了支持三种不同的消费方式：

- **实时渲染**：前端收到 Start 就开一个气泡，Delta 追加文本，End 收尾；
- **增量校验**：消费者可以在 Start 时分配资源、在 End 时释放，中间 Delta 失败也能定位到具体块；
- **最终重建**：`ReasoningContext.buildFinalMessage()` 把累积的块拼回一条完整 `Msg`，用于写回对话上下文。

`blockId` 从 Start 事件起就生效：块 ID 由框架惰性生成，首段文本是 `"text"`，同一模型调用里的后续文本段是 `"text-2"`、`"text-3"`（思考块同理 `"thinking"`、`"thinking-N"`）；End 事件只带 `replyId` + `blockId`，不带文本。把它和 `replyId`（此处是 callId）一起用，才能把并发的多段流式内容正确归位。另注意粒度差：`ToolResult` 系列事件**没有 blockId**，它们的块级区分键是 `toolCallId`。同一轮执行多个工具并行出流时，必须按 `toolCallId` 分组，只按到达顺序拼接会把不同工具的结果混在一起。这也正是下一节的主题：哪些字段能当关联键，哪些不能。

### 5.4 关联键的正确选法：把事件缝回过程

事件流不是日志行，而是**一回合推理的可重组记录**。框架在一次调用里会吐出输入、推理片段、工具调用、工具结果、子代理事件与终态结果，上层要把它们拼成一次可读的调用轨迹，靠的不是时间顺序，而是稳定关联键。

判据很简单：**能跨事件复现同一语义单元的字段才是关联键**。逐个过一遍事件字段：

- `replyId`：装着 5.2 说的三套 ID，把事件归并到某个作用域。但前提是先分清它此刻是哪一套；
- `blockId`：对应一次模型调用里的内容块（`ToolResult` 系列没有它，见 5.3）；
- `toolCallId`：对应一次工具调用，且是推理段与执行段之间**贯通全程**的键；
- `AgentEvent.id`：每事件独立生成的 UUID，天生不重复，用它做 join 只会得到一堆单元素分组；
- `source`：来源代理路径，顶层为 `null`、子代理非空。它描述「从哪来」，不是 `parentSpanId`，拿它建 span 父子关系会错。

动手验证：用 `streamEvents()` 跑一次带工具调用的请求，把事件按 `replyId` 分组打印，再试着按 `AgentEvent.id` 分组，后者每组只有一个元素，这个对比比任何说明都直观。

选键的规则清楚了，但流里还有几类事件连 `replyId` 都不带。它们是这套体系里的特例。

### 5.5 不带 replyId 的四类事件：告警不是终止

绝大多数事件都带 `replyId`（装着 5.2 的三套 ID 之一），但有四类**不带**：

- `AgentResultEvent`：终态结果（5.6 专门讲）
- `RequestStopEvent`：中间件（或权限 HITL）发来的**暂停请求**。agent 在当前阶段完成后停下、pending 状态持久化，可二次 `call()` 续跑；不带 replyId 是因为它是流级控制事件，不属于任何一次模型调用
- `SubagentExposedEvent`：`agent_spawn` 带 `expose_to_user=true` 时发出，表示子代理已注册为用户可直接寻址的会话入口（UI 据此渲染新入口）；子代理关联靠 `source` 路径与 `metadata`，不走 replyId
- `AllToolsDeniedEvent`：全部工具被拒

其中最容易误判的是 `AllToolsDeniedEvent`：它只带 `deniedToolCalls`，是**告警**而不是终止信号。真正的停止由中间件续发 `RequestStopEvent(GenerateReason.ALL_TOOLS_DENIED)` 表达。如果你的 UI 一看到它就把本轮标成失败，会与后续的停止事件重复计数。

还有两对"成对出现、可配对"的事件容易混淆，它们都带 `replyId`（actingReplyId）与 `toolCalls`，但语义不同：

- `RequireUserConfirmEvent` / `UserConfirmResultEvent`：执行前需要**用户确认**（HITL）。见解剖图的 HITL 段，恢复调用与原始调用的配对正是靠 actingReplyId；
- `RequireExternalExecutionEvent` / `ExternalExecutionResultEvent`：工具需要**进程外执行**。工具逻辑不在本进程内跑，由外部系统执行后回填结果。

一个是"要不要做"的许可，一个是"由谁来做"的分工，配对键的用法相同，别混用两对的 Result。

特例里剩下的那个"不带 replyId 却最重要"的，是终态结果本身。

### 5.6 从事件回到消息：AgentResultEvent 的特殊地位

32 个事件子类里，`AgentResultEvent` 是仅有携带最终 `Msg` 的事件。`call()` 的实现就是把它 filter 出来、map 出 result、取末尾一个。这意味着**事件流是完整真相，消息只是其中的一个投影**。

这个判断有实际用途：当你需要审计"模型到底说了什么"时，只看 `Msg` 就够了；但当你需要知道"为什么这么说"。哪一轮推理、请求了哪些工具、工具返回了什么、有没有被权限拒绝。必须回到事件流。这两份数据的粒度不同，不是重复。

`AgentResultEvent` 的位置也有讲究：它在 `AgentEndEvent` 之前发出。所以按事件顺序做状态机时，"收到结果"和"调用结束"是两个状态，中间还可能有清理动作。把 UI 的"完成"状态绑在 Result 上而不是 End 上，可能在清理尚未完成时就开始下一次交互。

到这里，事件流本身的机制已经走完。事件是给"看流的人"消费的，看流的不止前端。还有追踪体系。

### 5.7 span 关联：把事件流接进追踪体系

追踪侧的关联规则与事件侧同源：**稳定关联键** = `replyId` / `blockId` / `toolCallId`（各键的语义见 5.2 与 5.4）；`AgentEvent.id` 是每事件独立的 UUID，**不可作关联键**；`source` 是来源代理路径，顶层为 `null`、子代理非空，它**不是 parentSpanId**。span 命名、属性与聚合的细节在第 21 章展开，这里只需要记住：事件流与 span 流共用同一套键，两边的 join 策略应当一致。

还有一组概念在事件体系边上反复出现，容易和这套键混淆，单独澄清一下。

### 5.8 题外但易混：框架的两套"任务"

框架内部有两套容易混淆的"任务"：

1. `todo_write` → `tasksContext`：**用户可见的任务清单**（给模型看、给人看）。
2. harness `TaskTool`：**后台子代理运行**（框架内部调度，不可见于用户清单）。

两者语义不同，上层不应混为一谈。

### 5.9 事件的出口：序列化、协议转换与落库

`AgentEvent` 用 `@JsonSubTypes` 声明 32 个具体子类，每个有 `type` 判别值。这让事件可以被序列化到 JSON 再反序列化回来，而不需要调用方知道所有子类的构造细节。AG-UI 协议层正是靠这套机制把内部事件翻译成前端可渲染的流式更新。

但要注意粒度差异：协议事件通常比内核事件粗。AG-UI 的 `AguiEvent` 是 sealed 接口加 record，内部一个 `ToolResultTextDeltaEvent` 在协议层可能被合并成一次文本更新。因此"内核事件数 = 前端事件数"的假设不成立；做端到端追踪时，用 `replyId` 或业务侧的 traceId 串，不要数事件个数对账。

末尾一条实用建议：事件量大时不要全量落库。事件大多在内存里被 `streamEvents()` 消费掉，需要持久化轨迹的才写库，且优先存终态消息与关键节点（开始、结束、工具调用、错误），而不是每一个 Delta。全量存 Delta 会迅速吃掉存储预算，而检索价值很低。

### 把点连成线：三把钥匙的作用域地图

本章的所有概念可以压成一张图。一次调用内部的 ID 作用域：

```text
一次 Agent 调用（顶层 replyId=R：只在 AgentStart / AgentEnd 上出现）
├─ 模型调用 C1（块事件与 ModelCallStart/End 的 replyId=C1）
│   ├─ 文本块 "text"（blockId）
│   ├─ 思考块 "thinking"（blockId）
│   └─ 工具调用 T1（toolCallId，推理段与执行段之间全程一致）
├─ 执行 A1（ToolResult 系列与 HITL 配对的 replyId=A1）
│   └─ 工具结果按 toolCallId=T1 对回上面的工具调用
├─ 模型调用 C2（最终回答）
AgentResultEvent（无任何 ID，结论本身）→ AgentEndEvent(replyId=R)
```

消费需求 → 该用哪个键（小节出处）：

| 你要做什么 | 用什么 | 出处 |
|---|---|---|
| 把文本增量拼进同一个气泡 | `blockId` + 所在 callId | 5.3：三段式靠它归位 |
| 聚齐一次工具调用的结果 | `toolCallId` | 5.4：ToolResult 无 blockId，最稳定键 |
| 按模型调用统计 token / 复盘轮次 | 块事件的 `replyId`（=callId）+ `ModelCallEndEvent.chatUsage` | 5.2 / 21.4 |
| 按一次 Agent 调用分组 | trace/span（`invoke_agent`）；顶层 `replyId` 只在 Start/End 上 | 5.7 |
| 判断调用真正结束 | `AgentResultEvent` 之后等 `AgentEndEvent` | 5.6：Result 在 End 前 |
| 感知"全部工具被拒" | `AllToolsDeniedEvent`（告警）+ `RequestStopEvent`（终止） | 5.5 |
| 前端配对确认请求与确认结果 | `UserConfirmResultEvent.replyId` == `RequireUserConfirmEvent.replyId`（都是 actingReplyId） | 5.2 / 第 9 章 |

### 综合排错练习：五个真实症状

知识只有用来诊断过问题，才算真的长在身上。以下症状都来自真实接入场景，每个都要联合本章多个概念才能定位。先自己想，再看括号里的线索。

**症状一：前端两个工具的结果互相串台，文本交错。** 多个工具并行执行，`ToolResultTextDeltaEvent` 交替到达；按到达顺序拼接，两个工具的输出就织在一起了。定位：这些事件只带 actingReplyId + `toolCallId`，没有 blockId。分组键选错了。（5.3 / 5.4）

**症状二：UI 标成"已完成"，但清理没跑完，下一次请求立刻撞车。** 状态机把"完成"绑在了 `AgentResultEvent` 上；而 Result 在 `AgentEndEvent` 之前发出，End 之后 `doFinally` 才收尾。（5.6）

**症状三：失败率统计虚高，一轮失败被记两次。** `AllToolsDeniedEvent` 是告警，续发的 `RequestStopEvent(ALL_TOOLS_DENIED)` 才是终止。两个都当"失败"计数就翻倍。（5.5）

**症状四：按 span 名统计各工具耗时，数字对不上模型行为。** 并行批次被合并进一个 `execute_tool` span（名字带 `(+N more)` 后缀），完整工具名在 `gen_ai.tool.call.id` / `gen_ai.tool.name` 属性里。要按属性聚合，不能按 span 名。（5.7 / 21.4）

**症状五：用户确认之后，新的渲染流找不到刚才那个"待确认"气泡。** 确认请求和确认结果分属两次调用；配对键是 `RequireUserConfirmEvent` / `UserConfirmResultEvent` 的 `replyId`（actingReplyId，框架经消息元数据跨调用保存），不是各自的顶层 replyId。（5.2 / 第 9 章）

五道题的共同点：没有一道能靠单个概念解决。症状一根在 5.3 的三分结构与 5.4 的键选法，症状二在 5.6 的终态顺序，症状三在 5.5 的告警/终止之分，症状四横跨 5.7 与第 21 章，症状五横跨 5.2 与第 9 章。这就是本章的知识结构：**事件是过程的记录，键是把记录缝回过程的针**。

本章出现的类型：`AgentEvent`（细粒度事件基类：id/createdAt/source/metadata + type 判别）、`AgentEventType`（32 个事件类型常量 + 旧名别名解析）、`AgentEventEmitter`（@FunctionalInterface，工具代码向父流注入事件的出口）、`ConfirmResult`（单个工具调用的用户确认决策）、`Msg`（消息单元，role + content blocks + metadata）、`MsgRole`（USER / ASSISTANT / SYSTEM / TOOL）、`GenerateReason`（12 个"本消息为何产生"的原因）、`ContentBlock`（内容块密封基类，permits 9 种）、`Source`（媒体来源多态基类）。完整类索引见附录。

---

### 本章关键类型速查

| 类型 | 职责 |
|---|---|
| `AgentEvent` | 事件基类：32 个子类共享 id / createdAt / type 判别 |
| `Msg` | 消息单元：role + 内容块，喂给模型的实质内容 |
| `MsgRole` | 消息角色：USER / ASSISTANT / SYSTEM / TOOL |
| `GenerateReason` | 本条消息为何产生的 12 种原因 |
| `ContentBlock` | 内容块密封基类，permits 9 种（文本 / 思考 / 图像等） |
| `ToolUseBlock` | 工具调用块：模型请求调工具的载体 |
| `ToolResultBlock` | 工具结果块：执行结果回灌的载体 |
| `AgentStartEvent` / `AgentEndEvent` | 调用边界：共享顶层 replyId，整次调用仅一对 |
| `ModelCallStartEvent` / `ModelCallEndEvent` | 每次模型调用的边界，End 携带 chatUsage |
| `RequireUserConfirmEvent` / `UserConfirmResultEvent` | HITL 挂起与恢复：replyId=actingReplyId，跨调用配对 |
| `OtelTracingMiddleware` | 现行追踪方案：invoke_agent / chat / execute_tool 三个 span |

### 本章小结

本章沿一条完整事件流从里到外走了一遍：事件字段 `replyId` 先后顶着三套身份（顶层生命周期 ID / 每次模型调用的 callId / 每次执行的 actingReplyId），三段式增量是拼接协议，`toolCallId` 是推理段与执行段之间贯通全程的键，`AgentResultEvent` → `AgentEndEvent` 是终态顺序，章末五个排错练习是把点连成线的走法。第 15 章 AG-UI 的 28 个协议事件、第 21 章的 span 关联，都是这套事件体系在协议层和观测层的投影。本章没吃透，后面两章会各卡一次。

## 第 6 章 模型与记忆

> **本章目标**：理解模型抽象与调用契约（SPI 发现、内建重试、failover 边界），以及记忆的真实归属：core 记忆已退场，harness 的压缩与 flush 才是现行机制。

### 本章心智模型：一位顾问的大脑、笔记本与资料室

**ModelProvider 是顾问的大脑接口**：只要能「提问 → 得到回答」，换大脑不影响工作方式。**RAG 是他的资料室**：遇到不懂的先查文档再回答。契约在内核（知识库 / 向量存储 / 读取器的接口），实现全在 extensions。
**core 的记忆抽象是一张已停用的旧笔记本**：`LongTermMemory` 自 2.0.0 起废弃，core 的 memory 包是历史遗留。真正好用的记忆在 harness：**CompactionMiddleware 定期整理笔记**（把聊过几十轮的精华提炼成摘要，防止笔记本越来越厚），**MemoryFlushMiddleware 每轮结束归档**。
**怎么验证**：在 core 里搜 `@Deprecated` 的记忆接口确认断代；再看 harness 侧 `CompactionConfig` 的字段。triggerMessages、keepTokensRatio 等。那才是现行记忆的调节旋钮。

模型和记忆是 Agent 与 LLM 之间的边界，这一章有两块反直觉内容：一是模型重试/超时的两套独立配置，二是 core 层的记忆/RAG 早已废弃、真正的长期记忆在 harness 层。许多"记忆不生效""重试被放大"的问题，根子都在这里。

把模型与记忆想成一位顾问和他的资料室最顺：`ModelProvider` 是顾问的大脑接口，换哪家厂商不影响对外工作方式；压缩中间件是他的笔记整理习惯，聊久了把精华提炼成摘要而不是把全部历史无脑堆回去；RAG 是资料室，遇到不懂的去查文档再回答，中间有切分、向量化、相似检索、重排一串工序；重试则是两套独立的耐心，模型层默认重试 3 次，工具层默认不重试，外层再包一层就会叠加。

### 6.1 模型发现走 SPI（仅有的特例）

`ModelProvider` 是内核（core）里仅有的使用 `ServiceLoader`/`META-INF/services` 的类型。即模型实现的发现走 SPI，与内核其余"Builder 显式装配"机制不同。扩展模块只需在 `META-INF/services` 注册 `ModelProvider` 即被自动发现。

`ModelRegistry.resolve(modelId[, context])` 是一条严格优先级链：

```
named 注册 → 缓存 → 用户工厂 → SPI（ServiceLoader.load(ModelProvider.class)）
```

- 同名 named 注册会**遮蔽**扩展 provider；
- SPI 失败（声明错误/链接错误）被捕获后只**告警跳过、不阻断**其余 provider。

### 6.2 调用契约与内建重试

- `Model` 是调用契约：`stream(...)` / `getModelName()`；`supportsNativeStructuredOutput()` 默认 `false`、`getContextWindowSize()` 默认 `0`（"不宣称、不报错、交由 provider 决定"）。
- `ChatModelBase` 是抽象基类，其 `stream()` 被声明为 `final`，统一包裹内建 tracing，再调用抽象 `doStream()`，子类只能实现 `doStream` 而不能绕开 tracing。
- 具体实现（均在 extensions 模块，全部 `extends ChatModelBase`）：`DashScopeChatModel` / `OpenAIChatModel` / `AnthropicChatModel` / `GeminiChatModel` / `OllamaChatModel` / `OpenAIResponsesChatModel`，以及 Provider（`DashScopeModelProvider`/`OpenAIModelProvider`/`DeepSeekModelProvider`/`GLMModelProvider`/`KimiModelProvider`/`MiniMaxModelProvider` 等，复用 `OpenAIChatModel` + 兼容适配）。

> 正式 `ModelProvider` 共 **10 个**：OpenAI 兼容系 5 个（`OpenAI` / `MiniMax` / `Kimi` / `GLM` / `DeepSeek`），独立协议 5 个（OpenAI 官方 SDK / `Ollama` / `Gemini` / `DashScope` / `Anthropic`）。鉴权不进 `ModelConfig`。它由各模型实现自带选项（如 `DashScopeChatModel.builder().apiKey(...)`）承担，provider 内部再读环境变量兜底；`ModelConfig` 只管重试与 fallback。换模型前先确认对应扩展在 classpath，别自己包一层路由。

**重试/超时是模型层内建能力，且是两套独立配置**：

| 配置 | 默认 | 说明 |
|---|---|---|
| `ModelConfig.DEFAULT_MAX_RETRIES` | `3` | 模型调用重试次数 |
| `ExecutionConfig.MODEL_DEFAULTS` | timeout=5min, maxAttempts=3, 2s/30s 指数退避, retryOn=429/5xx/Timeout/IOException | 模型调用执行 |
| `ExecutionConfig.TOOL_DEFAULTS` | timeout=5min, **maxAttempts=1** | **工具调用默认不重试** |

`retryOn` 只认 429/5xx/`TimeoutException`/`IOException`，4xx 默认不重试。

> 坑在这里：模型重试与工具重试是两套独立默认；工具侧本就默认不重试。在外层再包一层重试会与 `ModelConfig.maxRetries` 叠加成"双重重试"，放大失败延迟。

### 6.3 failover：fallbackModel 内建自动切换，FailoverListener 只负责观测

框架**内建一级自动切换**：`ModelConfig` 可挂 `fallbackModel`（可空），主模型重试耗尽仍失败时自动切到 fallback，且 fallback 共享同一个 `maxRetries` 预算；`fallbackModel` 与 `failoverListener` 刻意排除在 JSON 序列化之外（它们持有活实例与凭证）。`FailoverListener` 是切换过程的**可观测回调**，不做决策。决策已经内建。多级链式故障转移（fallback 的 fallback）须由上层适配层补缺口；不要在框架外另起一套与内建机制并行工作的 failover 实现，避免冲突。

### 6.4 记忆：core 层已整体退场，真实机制在 harness

核心结论：`io.agentscope.core.memory` 与 `io.agentscope.core.rag` 的**全部类型**均标注 `@Deprecated(forRemoval = true, since = "2.0.0")`，core 层记忆/RAG 只留源码兼容。具体到记忆：`AutoContextMemory` 已整体移除、没有升级路径，但 `Memory` / `InMemoryMemory` 等类型仍在（部分扩展如 A2A 客户端仍在使用），只是全部标记待移除；真正的长期记忆与压缩改由 harness 承担。RAG 则仍以标记待移除的可选扩展形式提供完整实现（见 6.5）。两者都能跑，但新代码都不应依赖。

为什么记忆与 RAG 被逐出 core？用第 1 章"能力落层"的尺子量就清楚了：压缩要调 LLM、要配触发阈值/预算/专用模型、要与 flush 协调节流、依赖可插拔的持久化装配。这些全是运行时装配关切，不是纯推理语义。放 core 会迫使 core 依赖模型调用与存储装配，破坏"core 只带纯推理"的单向依赖；搬进 harness 后，`CompactionMiddleware` 挂在推理钩子（`onReasoning`）上、配置经 builder 显式传入，边界就顺了。这个判据可复用：判断一个新能力该不该进 core，就看它携不携带装配/运行时关切。

- `Memory` / `LongTermMemory` / `LongTermMemoryMode` / `StaticLongTermMemoryHook` 全包废弃 → 误用会编译期 deprecation、运行期不生效（静默退化）。
- `AutoContextMemory` 已**整体移除**（非升级路径）。
- **真实记忆机制在 harness 层**：`CompactionMiddleware` + `MemoryFlushMiddleware` + harness 两层配置（`MemoryConfig` / `CompactionConfig` / `MemoryFlushManager` / `MemorySearchTool`）。

记忆压缩链路（`CompactionMiddleware` 在模型调用前的完整工序）：

```
CompactionMiddleware.onReasoning（推理前）
 → 估算预算：budget = 模型上下文窗口 − reserved（模型不报窗口则回退 160_000）
 → 未到触发阈值？直接放行
 → 若 flushBeforeCompact：先 MemoryFlushManager.flush（趁前缀还在，抢救长期记忆）
 → ConversationCompactor：prune / truncateArgs 两道免 LLM 减负
 → 仍需压缩：调 model（默认主模型）生成结构化摘要
 → 历史改写为 [摘要] + 保留的尾部原文
```

这条链路里的每个数字都值得展开。**压缩配置本质上只回答两个问题：什么时候压（trigger），压完留多少（keep）**。剩下的字段都是围绕这两问的护栏与工序。

**触发侧：`triggerTokens` 与 `triggerMessages`，先到先触发。** `triggerTokens=0` 是默认的动态模式：阈值 = `模型上下文窗口 − reserved`。`reserved=20_000` 不是给对话留的余量，而是给**压缩调用本身**留的缓冲。摘要 prompt 加摘要输出也要占窗口，不预留就会出现"压缩时先爆窗口"的自相矛盾。模型不报告窗口大小（`getContextWindowSize()=0`）时，整体回退 `FALLBACK_TRIGGER_TOKENS=160_000`。`triggerMessages=50` 是条数保险丝：短消息刷屏时 token 涨得慢，到 50 条也强制压一次；设 0 禁用。两个条件**先到先触发**。

**保留侧：`keepTokens` 的三态语义，全配置最容易误解的字段。** `-1`（默认）= 动态模式：`min(keepTokensMax, max(keepTokensMin, budget × keepTokensRatio))`；`0` = 不按 token，按 `keepMessages=20` 条保留尾部消息；`> 0` = 静态预算，从尾部往前扫、花完为止。动态公式的三个数字各有分工：`keepTokensRatio=0.25` 表达"可用预算的 1/4 留给原文"的意图；`keepTokensMin=2000` 保证小窗口下摘要不至于吃掉全部近文；`keepTokensMax=8000` 才是多数场景的实际生效值。拿 128k 窗口算：budget≈108k，×0.25=27k，被 max 钳到 **8000**。换句话说，对主流长上下文模型调 ratio 几乎无感，想多留原文该改的是 `keepTokensMax`。另有一道源码里的隐藏上限：保留尾部永不超过 budget 的一半（`Math.min(keep, budget / 2)`）。

**两道免 LLM 的减负工序，先于摘要执行。** `prune` 默认开启：从旧到新走查工具结果，最近 `protectTokens=40_000` 的工具输出永不裁剪；可裁总量超过 `minimumTokens=20_000` 才动手（避免为省几百 token 去改写历史）；裁剪方式是把旧输出替换成头尾合计 `maxOutputChars=2_000` 字符的预览；`read_file` / `memory_search` / `memory_get` / `session_search` 在 `excludedTools` 白名单中不裁。**prune 会永久改写历史中的工具结果**。模型再也看不到完整旧输出。如果你的业务依赖"翻旧工具结果找回数据"，要么把工具加进白名单，要么确认 flush 已把内容归档。`truncateArgs` 默认关闭：开启后对保留窗口之外的旧工具**调用参数**截断到 2000 字符，防 `write_file` 这类大参数调用撑爆上下文，同样免 LLM。

**`flushBeforeCompact=true` 是保命顺序，不是性能选项。** 压缩会把对话前缀替换成摘要，前缀里没被抽取的信息就此永久丢失；框架默认在压缩前先跑一次 flush，把长期记忆抢救进当日台账再压缩。关掉它每次压缩确实省一次 LLM 调用，代价是隐性信息损失。

**`model` 默认回落主模型。** 摘要调用默认用 Agent 的主推理模型。用旗舰模型写摘要既慢又贵，生产建议显式换小模型（`CompactionConfig.builder().model("openai:gpt-4.1-mini")`，支持 model id 字符串）。默认摘要 prompt（`DEFAULT_SUMMARY_PROMPT`）按 SESSION INTENT / SUMMARY / ARTIFACTS / NEXT STEPS 四段结构化输出，自定义时必须包含 `{messages}` 占位符。

`MemoryConfig` 管的是**跨会话记忆管线**，与压缩（会话内）互补，两条线各有独立的 LLM 调用与节流：

| 字段 | 默认 | 含义与调参指引 |
|---|---|---|
| `flushTrigger` | `ALWAYS` | 每次 agent 调用结束都跑一次 LLM 抽取，写入当日台账 `memory/YYYY-MM-DD.md`。高频调用下成本不可控。生产改 `throttled(Duration)`：首次符合条件立即执行、之后按最小间隔；`throttled(ZERO)` 归一化为 ALWAYS；`NEVER` 只关抽取、会话日志照跑 |
| `consolidationMinGap` | 30min | 台账合并进 `MEMORY.md` 的最小间隔。**首播立即、不是初始延迟**。第 1 次符合条件就跑，30min 只管后续两跑之间；与 flush 节流相互独立 |
| `consolidationMaxTokens` | 4000 | 传给合并 prompt 的 token 预算 |
| `dailyFileRetentionDays` | 90 | 当日台账保留天数，到期移入 `memory/archive/` |
| `model` | 回落主模型 | flush 与 consolidation 共用的专用模型，同样建议换小模型 |

> 语义检索偏弱：`MemorySearchTool` 用 Pattern 逐行匹配（非 FTS5），检索能力有限，需上层/向量后端增强。

### 6.5 RAG：内核契约薄，扩展实现多

RAG 接口 `Knowledge` 是一个**独立的读写合一接口**（不继承 `Reader`/`Store`），真实包为 `io.agentscope.core.rag`（内核契约与扩展实现共用同一包根）。

- 内核 `core/rag` 仅 4 个顶层文件加一个 `model/` 子目录：`Knowledge`（废弃）、`RAGMode`（废弃，GENERIC/AGENTIC/NONE）、`KnowledgeRetrievalTools`（废弃）、`GenericRAGHook`（废弃），以及 `model/`。
- 扩展 `extensions-rag` 约 68 个 .java，按后端分 `simple`（`SimpleKnowledge`、各类向量/`Store`：MilvusStore/PgVectorStore/QdrantStore/ElasticsearchStore/InMemoryStore + 抽象 `VDBStoreBase`）、`bailian`/`haystack`/`dify`/`ragflow` 等集成子包。
- 这些后端之间**没有统一抽象**，`SimpleKnowledge` 与 `BailianKnowledge` 各自实现 `Knowledge`，框架不提供"换后端不改业务"的路由层。
- `GenericRAGHook` 是遗留 `Hook` 体系（已废弃），RAG 不走 `ReActAgent` 中间件链。

本章出现的类型：`ModelConfig`（重试/fallback 配置）、`ModelRegistry`（按 `provider:model` 解析）、`ChatModelBase`（`final stream()` / `abstract doStream()`，无 retry/isDone/isLast/isPartialFailure）、`CompactionConfig`（压缩配置：triggerTokens/triggerMessages 何时压、keepTokens 三态 + ratio/min/max 留多少、flushBeforeCompact、prune/truncateArgs、model）、`MemoryConfig`（flushTrigger / consolidationMinGap / dailyFileRetentionDays）、`FailoverListener`（主模型失败切换回调）、`GenericRAGHook`（@Deprecated，forRemoval，钩子）。完整类索引见附录。

### 6.6 Credential 层：模型之上还有一层“先鉴权、再选模型”

官方文档把模型层描述成两层结构：上层 `Credential` 承载某提供商的鉴权字段（`apiKey`、`baseUrl`），下层才是 `ChatModelBase` 的具体实现。教程层只讲了 `ModelProvider`，没讲这层“先注册凭证、再从凭证下列出模型”的前端友好设计。

源码里的关键事实：`CredentialBase` 位于 `io.agentscope.core.credential`，其 `listModels()` 返回 `Mono<List<ModelCard>>`，但**默认实现直接以 `UnsupportedOperationException` 结束流**（`Mono.error`），提示该凭证“尚不支持模型目录发现”。也就是说，这不是一个声明了就有货的接口，各扩展模块（如 `AnthropicCredential`、`DashScopeCredential`）自行决定是否覆盖。`ModelCard` 是一个刻意最小化的 record：只有 `modelName()`、`displayName()`、`contextSize()` 三个字段，能力标记和参数 schema 明确留待后续。

反直觉点：`CredentialBase.getChatModelClass()` 能反查对应的 `ChatModelBase` 子类，但 `listModels()` 与该子类之间**没有一致约束**。一个凭证可以声明支持某模型类，却仍不支持列出模型。验证方法：直接调最小子类的 `listModels().block()`，看它抛出的提示文本即可确认这是“占位契约”而非“能力保证”。

### 6.7 ModelRegistry 的缓存策略：多租户网关最容易踩的坑

教程层讲了 `ModelRegistry.resolve` 的优先级链，但没讲缓存策略。而这是多租户场景的雷区。规则是：`resolve(String)` 简单解析保持按 model id 缓存；**带非空 `ModelCreationContext` 的解析默认不缓存**，因为不同租户的 apiKey、baseUrl 不能复用同一个模型实例。`CachePolicy` 有三档：`DEFAULT`（如上）、`DISABLED`（永不缓存）、`ENABLED`（显式开启）。

反直觉点在 `ENABLED` 档：`ModelRegistry` 源码里有一处构造期校验。`cachePolicy(ENABLED)` 搭配了 `option(...)` 或 `component(...)` 却没给 `cacheId`，会**直接抛出**“cachePolicy(ENABLED) with options or components requires an explicit cacheId”，这不是运行到某次请求才报，而是解析当场拒绝。而如果你给了 `cacheId` 但两个租户给了**同一个** `cacheId`、不同的 apiKey，测试 `resolve_withEnabledCachePolicyAndCacheId_usesCacheId` 的行为证实：它们会命中同一个缓存键 `explicit:<cacheId>`（内部是 `ModelCacheKey(modelId, cacheIdentity)` record），**拿到同一个模型实例**。密钥不同、实例相同，这正是要靠 `cacheId` 语义自己兜住的。验证：两个 context 同 `cacheId` 不同 key 各 resolve 一次，比较引用相等性。

### 6.8 结构化输出的两条路径与“response_format 吃掉工具调用”

教程层没展开结构化输出。源码里 `ReActAgent` 有常量 `STRUCTURED_OUTPUT_TOOL_NAME = "generate_response"`：当模型不支持原生 `json_schema`（`supportsNativeStructuredOutput()` 为 `false`，如 DashScope、MiniMax 默认关、兼容系 formatter）时，框架走 fallback。向工具列表注入一个名为 `generate_response` 的合成工具，让模型通过 tool call 返回结构化数据；解析结果挂在 `Msg` 的 `metadata` 键 `_structured_output`（常量在 `MessageMetadataKeys.STRUCTURED_OUTPUT`）上，`getStructuredData(Class)` 从这里反序列化。native 路径失败（如模型返回 400）时框架自动降级到 fallback，无需干预。

真正反直觉的是共存问题：`OpenAIChatModel` 上还有一个独立开关 `nativeStructuredOutputWithTools`。部分 OpenAI 兼容端点（Kimi、DeepSeek 等）在同时下发工具与 `response_format` 时会**优先遵循 response_format 而跳过全部工具调用**。表现不是报错，而是模型突然“不再调工具”。解法是 `nativeStructuredOutputWithTools(false)`；对 OpenAI 原生模型无需设置。验证：给 `OpenAIChatModel` 挂一个真实工具并请求结构化输出，断言工具列表里 `generate_response` 与真实工具并存。

### 6.9 记忆管线有三处独立的 LLM 调用，溢出兜底靠字符串匹配

6.4 讲了压缩链路，这里补上官方文档强调但教程未展开的两点。其一，记忆管线里有**三处独立 LLM 调用**，各有默认 prompt 常量：flush 抽取用 `MemoryFlushManager.DEFAULT_FLUSH_PROMPT`，consolidation 合并用 `MemoryConsolidator.DEFAULT_CONSOLIDATION_PROMPT`，压缩摘要用 `CompactionConfig.DEFAULT_SUMMARY_PROMPT`（必须含 `{messages}` 占位符）。三处默认共享主模型，`MemoryConfig` 与 `CompactionConfig` 各自支持 `.model(...)` 换小模型。自定义 consolidation prompt 必须恰好包含两个 `%d` 占位符（max-tokens 与 max-chars），否则 builder 构造期就拒绝。错误被刻意提前，避免运行期才抛格式异常。

其二，溢出兜底的判定方式很反直觉：`CompactionMiddleware.isContextOverflowError` **不是按异常类型判断**，而是把异常 message 转小写后做子串匹配，命中 `context_length_exceeded`、`context length`、`maximum context`、`token limit`、`too many tokens` 这类英文短语才算溢出。这意味着两件事：非英文报错文案的 provider 可能逃过兜底；而任何消息里恰好含这些短语的普通错误（例如工具返回的提示文本被包成异常）可能被误判为溢出而触发一次不必要的强制压缩。验证：构造 message 含 `token limit` 的 `IllegalStateException`，确认它走进压缩重试分支。

### 项目进度 · 阶段 ②

- [ ] 用 `@Tool` 写一个查本地文档的工具，用 `new Toolkit()` 加 `registerTool(...)` 注册。
- [ ] 改变工具组激活态，观察下一轮 schema 是否跟着变（4.4 的实时生成）。
- [ ] 把事件按 `replyId` 分组打印，确认 `AgentEvent.id` 不能做关联键。
- [ ] 说清为什么工具失败默认不中断循环、而模型层默认重试 3 次。

四项都做出来，助手就从「能回答」变成了「能查资料、能流式输出」。

### 本章关键类型速查

| 类型 | 职责 |
|---|---|
| `ModelConfig` | 模型配置：重试与 fallback |
| `FailoverListener` | failover 过程的可观测回调（自动切换由 `ModelConfig.fallbackModel` 承担） |
| `MemoryConfig` | harness 记忆总配置：consolidationMinGap、flushTrigger 等 |
| `CompactionConfig` | 压缩配置：何时压（triggerTokens/triggerMessages）、留多少（keepTokens 三态 + ratio/min/max） |
| `CompactionMiddleware` | 压缩中间件：onReasoning 推理前改写会话历史 |
| `MemoryFlushMiddleware` | 每轮结束 flush 记忆的中间件 |
| `MemoryFlushManager` | flush 调度器 |
| `CachePolicy` | 模型缓存策略三档 |

### 本章小结

本章最核心的三句话：模型发现走 SPI 且这是内核仅保留的 SPI 特例；框架内建一级自动切换（`ModelConfig.fallbackModel`，主模型重试耗尽后接管），`FailoverListener` 只负责观测；core 记忆已整体退场、RAG 以待移除的可选扩展保留完整实现。把学习投资放在 harness 的记忆机制上，别在 core 旧笔记本里花时间。

---

# 第3篇 进阶 · 用得对、扩得动

> **本篇定位** · 阶段 ③ 进阶（第 7–14 章）
> **前置**：能读懂第 3 章的调用链，知道状态在回合末写回。
> **学完你能**：用 `MiddlewareBase` 实现任意横切能力；把会话状态、跨实例互斥与冲突策略配正确；说清沙箱 / 工作区 / 子代理各由谁承载。
> **难度**：中—高，且这一篇最厚（8 章），建议分两个板块读：**7–9 章是扩展机制**（中间件 / 技能 / 权限），**10–14 章是运行时**（装配 / 状态 / 沙箱 / 工作区 / 子代理）。第 11 章是全篇的正确性核心，尽量一次读完。
> **贯穿项目**：给助手加审计中间件、多轮记忆与权限约束，并让它在并发下不丢状态。

## 第 7 章 中间件：收集不等于排序，异常会被静默吞掉

> **本章目标**：掌握中间件的扩展点与装配语义：自动上牌、order 语义、异常被静默吞掉的代价；能写一个不破坏事件流的生产级中间件。

### 本章心智模型：一台可改装的车

**Middleware 是改装件**：每次 Agent 跑一轮（思考、行动、调模型），改装件都能在各个环节插一脚。系统提示前、行动前、模型调用前……统一做横切处理。**Hook 是工序质检点**，在特定节点触发；**Permission 是门禁**，决定能不能做；**Skill 是能力模块**，决定会什么。四者分工不同，别混用。
两条最反直觉的纪律：**中间件只对 ReActAgent 生效**。其他 Agent 子类一个中间件都不走，全局横切只能挂 ReActAgent 体系；**中间件抛出的异常会被静默吞掉**。你抛的 RuntimeException 不会中断调用，只会让那一次横切悄悄失效，日志里才有痕迹。
**怎么验证**：写一个只在 onModelCall 打日志的中间件，观察它自动被装配（上牌）；再让它抛异常，对比正常调用是否照常完成。亲眼看到「吞掉」，才会对错误处理保持敬畏。

> 读完本章你能回答：为什么你给中间件设了 `order()` 却不起作用？为什么线上长期记忆莫名其妙丢了、本该隐藏的技能却暴露了？以及 `MiddlewareBase` 的 8 个扩展点到底怎么用。

### 本章路线

| 小节 | 讲什么 | 回答什么问题 |
|---|---|---|
| 7.1 | 改装件与自动收集 | 横切能力怎么写、怎么被统一生效 |
| 7.2 | `activePoints()` 与构造期装配 | 上牌到底发生在什么时候、按什么判定 |
| 7.3 | `MiddlewareBase` 的 8 个扩展点 | 每个钩子长什么样、有哪些类型细节 |
| 7.4 | `order()` 为什么排不动顺序 | 收集≠排序：顺序由什么决定 |
| 7.5 | `onSystemPrompt` 的合成顺序 | 系统提示链是洋葱还是接力、追加还是覆盖 |
| 7.6 | `onAgentStateReady` 的触发窗口 | 通知式钩子何时触发、能拿到什么、有多"裸" |
| 7.7 | 异常被静默吞掉 | 哪些异常会被吃掉、代价是什么 |
| 7.8 | 动手：写一个观测中间件 | 一个生产可用的中间件怎么写 |
| 7.9 | 你该怎么用 | 本章纪律清单 |

### 7.1 一件会被自动"上牌"的改装件

横切能力在 AgentScope-Java 里是一件 `MiddlewareBase`：它贯穿整个推理循环，在系统提示前、推理前、行动前、模型调用前都能"插一脚"。你只要写一个 `@Component MiddlewareBase` Bean，运行时装配就**自动把它收集进来，对所有协议（web / AG-UI / A2A / 控制面）统一生效，无需改动装配入口**。另有一点范围边界：中间件只对 `ReActAgent` 生效；远程桩与 A2A 代理不走这条链（呼应第 3、16 章）。

注意这是「收集」而非「排序」，这句话是本章的钥匙，后面几节都在展开它的后果。先看「上牌」这个动作的确切含义。

### 7.2 `activePoints()` 才是装配的钥匙：上牌发生在构造期，而不是调用期

7.1 说了"自动收集"，这里看收集的确切动作：`ReActAgent` 构造函数先把 `GracefulShutdownMiddleware` 塞进列表，再拼接 builder 收集到的中间件，然后调用 `groupMiddlewares` 把整条链按 `ExtensionPoint` 枚举的六个值**逐点分组**。分组的判定依据不是"你覆写了哪些方法"，而是 `activePoints()` 返回的集合。返回 `null` 被当作全量参与，空集合则让你在所有点上不存在。这份分组结果是构造期固化的不可变快照：构建之后再改 `activePoints()` 的返回值，对已经建好的 agent 无效。所以"上牌"真正上的是一份静态名单，每次调用不再重新扫描。分组与窄声明也不是防御式设计：只关心 `ON_SYSTEM_PROMPT` 的中间件若也挂在 `ON_MODEL_CALL` 链上，每一次推理调用都要多穿一层空包装。Reactor 的 Flux 包装有真实开销，还会污染调用栈。窄声明让链上只存在真正关心该点的中间件，"链更短"既是性能也是可读性。

这解释了两个容易被误读的现象。其一，`MiddlewareChain.build` 从列表末尾向前迭代包洋葱，"第 1 个 = 最外层"是由列表位置决定的，与 `order()` 无关；`onAgentStateReady` 的分发更是直接按参与者列表顺序（即 `order()` 降序）循环调用。其二，各内置中间件都用了"窄声明"：`SkillUsageMiddleware` 只声明 `ON_ACTING`，`HarnessSkillMiddleware` 只声明 `ON_SYSTEM_PROMPT`，`GracefulShutdownMiddleware` 也是窄声明。窄声明的注释里写着一句警告。子类如果覆写了新钩子却忘了扩 `activePoints()`，新钩子会被**静默跳过**。这是继承内置中间件时最容易踩的坑。

怎么验证：给一个中间件覆写 `onModelCall` 但 `activePoints()` 只返回 `ON_AGENT`，构建后调用一次。`onModelCall` 一次都不会执行，没有任何报错。再在构建前打印 `middlewaresAt(ExtensionPoint.ON_SYSTEM_PROMPT)` 的长度，观察精确声明带来的"链更短"效果。

装配按扩展点分组，那每个扩展点上到底能挂什么钩子？接下来把接口本身看全。

### 7.3 MiddlewareBase 的 8 个扩展点

源码里接口长这样（实现时只覆写你关心的钩子，其余有默认 `next.apply(input)`）：

```java
public interface MiddlewareBase {

    default Set<ExtensionPoint> activePoints() { return EnumSet.allOf(ExtensionPoint.class); }
    default int order() { return 1; }        // 值越大越靠外、越早执行

    // 4 个洋葱钩子
    default Flux<AgentEvent> onAgent(Agent agent, RuntimeContext ctx, AgentInput input,
                                     Function<AgentInput, Flux<AgentEvent>> next) { return next.apply(input); }
    default Flux<AgentEvent> onReasoning(Agent agent, RuntimeContext ctx, ReasoningInput input,
                                         Function<ReasoningInput, Flux<AgentEvent>> next) { return next.apply(input); }
    default Flux<AgentEvent> onActing(Agent agent, RuntimeContext ctx, ActingInput input,
                                      Function<ActingInput, Flux<AgentEvent>> next) { return next.apply(input); }
    default Flux<AgentEvent> onModelCall(Agent agent, RuntimeContext ctx, ModelCallInput input,
                                         Function<ModelCallInput, Flux<AgentEvent>> next) { return next.apply(input); }

    // 转换器：顺序改写系统提示词，返回 Mono<String>
    default Mono<String> onSystemPrompt(Agent agent, RuntimeContext ctx, String currentPrompt) {
        return Mono.just(currentPrompt);
    }

    // 通知式（2.1 新增）：void、无 next、不可改链路
    default void onAgentStateReady(Agent agent, RuntimeContext ctx, AgentState state, List<Msg> inputMessages) {}
    default void onAgentEvent(Agent agent, RuntimeContext ctx, AgentEvent event) {}   // beta2 新增观测钩子
    default void onAgentFinish(Agent agent, RuntimeContext ctx, AgentResult result) {} // 无活跃 ctx 的终态钩子
}
```

beta2 的 `ExtensionPoint` 枚举已有 **8 个值**：`ON_AGENT` / `ON_REASONING` / `ON_ACTING` / `ON_MODEL_CALL` / `ON_SYSTEM_PROMPT` / `ON_AGENT_STATE_READY` / `ON_AGENT_EVENT` / `ON_AGENT_FINISH`。分三类看：前四个是洋葱钩子，`onSystemPrompt` 是字符串接力，`onAgentStateReady` 与 beta2 新增的 `onAgentEvent` / `onAgentFinish` 是通知式观察者。`void` 返回、无 `next`、不可改链路。源码注释对观察者有明确纪律：`onAgentEvent` 不得阻塞或重入 Agent，异常会被 `log` 吞掉，既不能改变执行事实，也不能阻断投递给其他观察者。两个会卡住人的类型细节：

- 4 个洋葱钩子与 `onSystemPrompt` 返回 Reactor 的 `Flux`/`Mono`；通知式钩子返回 `void`，臆造 `Publisher` 返回值会编译失败。
- `onAgent` 的第4参是 `java.util.function.Function`，框架里**没有** `MiddlewareContext` 类型；`Agent` / `RuntimeContext` 在 `io.agentscope.core.agent`，各 `Input` 与 `MiddlewareBase` 同包 `io.agentscope.core.middleware`。

接口里每个钩子都带一个 `order()` 默认值。它管不管用，正是下一节的主题。

### 7.4 为什么 order() 设了也不管用（本章主干）

内置中间件分两层：core 层 5 个。`OtelTracingMiddleware`（生成 OTel span 并解决 Reactor 链路里的上下文传播断链）、`TaskReminderMiddleware`（把任务状态投影进模型上下文）、`DynamicSkillMiddleware`（每次调用按仓库重建技能提示、内容不变走缓存）、`GracefulShutdownMiddleware`（停机只在安全点中断，不让半截输出白花）、`FinalAnswerFilterMiddleware`（缓冲中间轮文本防污染最终答案，opt-in）；harness 层 19 个（统一 `implements HarnessRuntimeMiddleware`），按职责聚类为记忆（`CompactionMiddleware` / `MemoryFlushMiddleware` / `MemoryMaintenanceMiddleware`）、技能（`HarnessSkillMiddleware` / `SkillCuratorMiddleware` / `SkillUsageMiddleware`）、沙箱与工作区（`SandboxLifecycleMiddleware` / `WorkspaceContextMiddleware`）、上下文与状态（`ContextConventionsMiddleware` / `ToolResultEvictionMiddleware` / `AtPathExpansionMiddleware` / `AgentTraceMiddleware`）、子代理协作（`SubagentsMiddleware` / `DynamicSubagentsMiddleware` / `TeamsMiddleware` / `InboxMiddleware`）、闸门与流程（`PlanModeMiddleware` / `AsyncToolMiddleware` / `RepeatedFailureGuard`）。beta2 新增的 `RepeatedFailureGuard` 走的是 `onAgentEvent` 观察者钩子：同一个工具签名连续失败 3 次（框架标记为可重试的失败要到 5 次）时，向下一轮 `ReasoningInput` 注入一条提醒，每个用户回合最多 2 次；它不重试、不改参数、不停跑，计数按会话 LRU 有界，提示不写进 agent state。

关键事实：**harness 的 19 个中间件全部继承 `order()` 默认 1，包内 0 个 `order()` 覆写**。这意味着它们之间**没有优先级约定**，你以为调大 `order()` 能插到别人前面，实际顺序取决于**装配顺序**，`order()` 在这里排不动。仅有的被写死的是 `GracefulShutdownMiddleware`：它在 `ReActAgent` 构造期被**强制注入为首件**，保证优雅停机/中断基础设施始终在场。

为什么框架放任 `order()` 形同虚设？这是"显式装配位置优于隐式数值优先级"的取舍：装配顺序写在代码里、可读可审查；order 数值则造成跨模块隐式耦合。你改一个数字，悄悄改变了别人中间件的相对位置，代码评审里看不见。代价是排序知识只活在装配现场，收益是每次排序都可解释。

所以"收集≠排序"落到代码上就是这个：你能让中间件生效，但排不出你想要的先后，除非你理解装配顺序本身。

8 个扩展点里有两类语义值得单独展开。先看最容易被当成"洋葱"的系统提示链。

### 7.5 `onSystemPrompt` 的合成顺序：你是追加者，不是覆盖者

反直觉的结论：系统提示的中间件链不是洋葱也不是竞争，而是一条**从左到右的串行接力**，且框架约定每个中间件做的是"追加"而非"改写"。`ReActAgent.applySystemPromptMiddlewares` 的实现是一个 `flatMap` 循环：从 `Mono.just(base)` 出发，把每个参与者的 `onSystemPrompt` 输出串成下一个的输入。起点是 `sysPrompt.trim()`。builder 上的基础提示词。看两个内置实现就知道约定：`TaskReminderMiddleware` 的 `onSystemPrompt` 是 `base + GROUNDING`，`HarnessSkillMiddleware` 是 `base + separator + append`，separator 还贴心地处理了 `base` 是否以换行结尾。也就是说，谁在参与者列表里排得靠后，谁的 `<available_skills>` 块就出现在系统提示更靠后的位置；所有内置技能中间件都是"尾部追加者"。

这个设计有一个隐性后果：技能块永远追在基础提示和任务提醒之后，如果某个自定义中间件**截断**或**重排**了 `currentPrompt`（而不是追加），排在它后面的技能渲染就会读到被破坏的文本。技能块丢了不报错。`HarnessSkillMiddleware` 只在渲染结果为空时返回原 prompt，是静默的。

怎么验证：注册一个把 `currentPrompt` 反转返回的中间件，再启用技能，观察 system 消息里技能描述是否变成了乱序文本；打印每轮 reasoning 前的 system message 长度，确认合成只发生在种子系统消息这一步。

通知式钩子不止一个，`onAgentStateReady` 是其中触发最早、异常行为最特殊的一个。

### 7.6 `onAgentStateReady` 的触发窗口：比想象中更早，也比想象中更裸

7.3 里把 `onAgentStateReady` 标为"2.1 新增的通知式钩子"，这里给出它的精确触发位置：在每次调用的会话槽激活流程里，紧跟着 `ctx.setAgentState(scope.state)` 之后、输入进入流水线（pre-call 钩子、记忆合并、reasoning）之前被调用。此时你拿到的东西有三重特殊语义：`state` 与 `ctx.getAgentState()` 是同一实例且永不为 `null`（全新会话拿到的是刚创建的空状态）；`inputMessages` 是本次调用输入的**私有可变副本**，就地增删对本次调用全程生效，但调用方原始列表不受影响；分发按参与者列表顺序（`order()` 降序）同步执行，没有隔离。

"更裸"指异常路径：通知运行在调用通过准入、注册了中断之后，但在追踪包裹和错误事件链就位之前。你在 `onAgentStateReady` 里抛的异常会**原样到达调用方**，不经过 ErrorEvent 钩子，也不会出现在任何 tracing span 里；后续中间件也不再执行。同时实现必须非阻塞。在订阅线程上同步跑，若回调里重新进入同一会话的 agent，会死锁在调用门上。文档里这句警告值得逐字记住。

怎么验证：写一个 `onAgentStateReady` 往 `inputMessages` 头部插一条提示的中间件，观察本轮模型确实收到了；再抛一个 RuntimeException 对比 `onAgent` 里抛异常的行为。前者调用方直接收到异常，后者异常沿 Flux 传播的路径不同。

`onAgentStateReady` 的异常至少会原样到达调用方，其他钩子上的异常就没这么坦白了。

### 7.7 反直觉与缺口：异常会被静默吞掉

19 个 harness 中间件的 `onX` 钩子**没有统一的 try/catch 包裹**，未捕获异常会沿 Flux 传播、终止本次调用。但更隐蔽的是另一面，**多个中间件会"吞噬"异常**：

- `MemoryFlushMiddleware` flush 失败直接 `Mono.empty()`，长期记忆**静默丢失**；
- `SkillCuratorMiddleware` 的周期性遥测任务异常被 `log.warn` 吞掉，无重试也无告警上报；
- `HarnessSkillMiddleware` 的过滤门抛异常被当成 pass-through，本该隐藏的技能**意外暴露**。

生产环境不能假设中间件是"安全网"。凡是落在关键路径上的中间件（记忆、技能可见性、权限），必须自己补监控，框架不会替你兜底。

机制到此讲完，接下来动手把 7.1–7.4 的纪律写成一个真实可跑的中间件。

### 7.8 动手：写一个观测中间件

因为钩子都有默认实现，你只需要覆写关心的那一层。下面这个中间件在 `onAgent` 上记录一次调用耗时，不改事件内容：

```java
// TimingMiddleware.java
package com.example.agent;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.middleware.AgentInput;
import io.agentscope.core.middleware.MiddlewareBase;
import reactor.core.publisher.Flux;

import java.util.function.Function;

public class TimingMiddleware implements MiddlewareBase {

    @Override
    public Flux<AgentEvent> onAgent(Agent agent, RuntimeContext ctx, AgentInput input,
                                    Function<AgentInput, Flux<AgentEvent>> next) {
        long start = System.nanoTime();
        return next.apply(input).doFinally(signal ->
                System.out.printf("[agent] %s %s %dms%n",
                        ctx.getSessionId(), signal, (System.nanoTime() - start) / 1_000_000));
    }
}
```

声明为 Spring Bean 即被自动收集，对所有协议统一生效。想调相对顺序才覆写 `order()`，但记住 7.4 的结论：对内置 harness 中间件而言，这个值是排不动的。

### 7.9 你该怎么用

- 写横切能力：实现 `MiddlewareBase`，只覆写关心的钩子；钩子返回 `Flux`/`Mono`，别用 `Publisher`。
- 别指望 `order()` 给内置 middleware 排序，顺序由装配决定，要干预得理解装配本身。
- 关键路径上的中间件自己加监控：记忆 flush、技能可见性、权限这几处异常会被静默吞掉。

**本章出现的类型**（完整类索引见附录）：`MiddlewareBase`（统一扩展点，6 个）、`HarnessRuntimeMiddleware`（harness 层基类）、`GracefulShutdownMiddleware`（强制首件）、`MemoryFlushMiddleware` / `HarnessSkillMiddleware` / `SkillCuratorMiddleware`（静默吞异常的代表）。

---

### 本章关键类型速查

本章关键类型的职责分工如下。`MiddlewareBase`：中间件基类：8 个扩展点 + order 语义。`AgentTraceMiddleware`：harness 内置追踪中间件。`CompactionMiddleware`：记忆压缩（见第 6 章）。`ContextConventionsMiddleware`：上下文约定中间件。`PlanModeMiddleware`：计划模式中间件。`ToolResultEvictionMiddleware`：工具结果淘汰中间件。`SkillUsageMiddleware`：技能调用意向记录（见第 8 章）。`ExtensionPoint`：MiddlewareBase 内嵌枚举，六个扩展点常量。`groupMiddlewares`：ReActAgent 构造期按扩展点分组的私有方法。`applySystemPromptMiddlewares`：系统提示串行接力的执行器。`GracefulShutdownMiddleware`：构造期强制注入首件的停机基础设施。`HarnessRuntimeMiddleware`：harness 内置中间件标记接口，框架所有、不随 fromAgent 复制。

### 本章小结

本章把「中间件」从名词变成了纪律清单：只挂 ReActAgent 体系、order 不如装配顺序直观、异常静默吞掉必须自己在里面 try-catch、不要伪造上下文里的「结果」。第 9 章的 HITL、第 17 章的控制面观测，都是用这些纪律写成的真实中间件。动手示例里的观测中间件建议真的跑一遍。

## 第 8 章 技能系统：自进化引擎分不清"没人用"和"用了总失败"

> **本章目标**：理解技能流水线（加载 → 渲染 → 调用 → 遥测）与自进化引擎的盲区；能接 AgentSkillRepository 扩展技能仓，并知道晋升门禁该由谁把关。

### 本章心智模型：资深员工的专长清单

**Skill 是专长清单**：会查数据库、会画图、会写报告。每项专长是一份技能包，按需加载。技能是一条流水线：从技能仓加载 → 渲染进系统提示 → 模型调用 → 遥测回写。
**SkillCurator 是自进化引擎**：哪些技能值得晋升、哪些该退役，由它裁定。但它有个关键盲区。它只记录「调用意向」（进入工具调用就算用过），不评估调用成败。**一个从没成功过的技能和一个没人用的技能，在它眼里是同一种活跃**。晋升门禁（SkillPromotionGate）因此必须由上层认真实现，不能全交给自动引擎。
扩技能走 SPI 不走继承：实现 `AgentSkillRepository` 并注册，框架的 8 种既有后端（工作区文件、classpath、Git、Nacos、JDBC 及其 MySQL/Postgres 变体、定义存储）先查再说。别急着自己造。
**怎么验证**：给同一个技能连续发起「注定失败」的调用，再看它的活跃度指标。数字照样涨，盲区实锤。

> 读完本章你能回答：为什么一个总抛异常的技能状态还停在 ACTIVE？框架已经提供了 8 种技能仓，为什么你还要自造？以及扩展技能到底该走哪条路。

### 本章路线

| 小节 | 讲什么 | 回答什么问题 |
|---|---|---|
| 8.1 | 技能流水线全貌 | 技能从加载到遥测经过哪些环节 |
| 8.2 | SPI 扩展路径 | 扩技能该走哪条路 |
| 8.3 | 渲染进系统提示的五步 | 技能包怎么真正进入提示 |
| 8.4 | 自进化引擎的盲区 | 为什么总失败的技能状态仍是 ACTIVE |
| 8.5 | "意向"的源码落点 | 只记意向这件事精确发生在哪里 |
| 8.6 | 状态机与节流门 | ACTIVE/STALE/ARCHIVED 怎么转换、周期任务怎么触发 |
| 8.7 | 框架缺口 | 上层需要自己补什么 |
| 8.8 | 实践清单 | 你该怎么用 |

### 8.1 技能是一条"加载→渲染→调用→遥测"的流水线

`Skill` 是一份专长包：把一组工具、提示与约束打包，Agent 按需加载，而不是把所有能力一次性塞进上下文。它的生命周期是一条明确链路：

```
SkillRuntime.loadSkills() → 校验 → renderSkillPackage() 产出 XML
 → HarnessSkillMiddleware.onSystemPrompt 注入提示
 → 工具调用 loadSkillThroughPath()
 → SkillUsageMiddleware.onActing 记录意图
 → SkillUsageStore.record（受 provenance gate 约束）
 → SkillCuratorMiddleware.onAgent 收尾
```

`SkillRuntime` / `SkillCatalog` 是这条链上两个 final 的默认实现；`AgentSkillRepository` 是真正可替换的存储 SPI（工作区文件系统、classpath、Git、Nacos、JDBC 及其 MySQL/Postgres 变体、定义存储，共 **8 种实现**）。选型前先确认框架有没有对应后端，这是"框架已有 → 接线"最容易漏掉的一类。

### 8.2 扩技能走 SPI，不走继承

流水线上的两个 default 实现 `SkillRuntime` / `SkillCatalog` **没有独立 `AgentScope*` 子类**，扩展靠 `AgentSkillRepository` SPI 而非继承它们。为什么扩展面收窄到存储？渲染、安装、工具注册是技能安全进入提示的关键管线，8.3 的五步语义依赖这套实现的内部不变量。允许继承重写 `SkillRuntime`，一次重写就可能让"仓库挂了不传染""孤儿目录宽限期"这类保证悄悄失效。存储才是预期中的变化点，管线不是。另一个会 NPE 的细节：`get(name)` 在技能不存在时**返回 `null` 而非抛异常**，调用方必须判空。

### 8.3 渲染进系统提示的真实路径：合并、过滤、物化、安装、追加

上一节是流水线全貌，这里深潜 `HarnessSkillMiddleware.onSystemPrompt` 每次触发的确切步骤：第 1 步按 compose 顺序（低优先级在前）遍历所有 `AgentSkillRepository`，同名技能后到者覆盖，且单个仓库加载失败只 `log.warn` 后跳过。**一个仓库挂了不会让其他技能消失**；第 2 步施加可选的 `SkillVisibilityFilter`（灰度/白名单/环境门），但这里有一个吞异常点：过滤器抛异常被当作 pass-through，本该隐藏的技能**意外出现在提示里**；第 3 步把 Layer 1/2 的市场技能经 `MarketplaceStager` 物化到 `<wsRoot>/.skills-cache/<source-ns>/<skill>/`；第 4 步构建 `SkillCatalog` 并通过 `SkillRuntime.install` 绑定到当前 `RuntimeContext`。`install` 幂等地注册 `load_skill_through_path` 工具；最终调用 `renderPrompt` 渲染 `<available_skills>` 块追加到系统提示尾部。

两处细节值得专门记住。其一，物化策略是"文件级 SHA-256 去重 + 孤儿目录清理"，而孤儿清理不是立即的：stager 注释里写明缓存是**共享的**，一个调用构建的白名单代表不了并发中其他调用还需要的目录，所以目录要静置超过宽限期（默认 30 分钟）才被删除。其二，stager 会用启发式恢复可执行位。资源入库时被转成字符串丢了 POSIX 权限，文件以 shebang 开头或后缀是已知脚本类型就补 `+x`。

怎么验证：在 `onSystemPrompt` 触发前后各列一次 `.skills-cache` 目录树，观察只有市场技能（非 `WorkspaceSkillRepository` 来源）产生新目录；再注册一个抛异常的可见性过滤器，确认隐藏技能照样进了提示。

### 8.4 自进化引擎的盲区：它只记"意向"不记"结果"

这是全章最该记住的一点。`SkillCurator` 只拿 `SkillMetadata.latestActivityAt`（最近使用/查看/修补时间的最大值）来判 `ACTIVE` / `STALE` / `ARCHIVED`，**没有任何成败信号**。

后果很反直觉：它**分不清「一个技能没人用」和「一个技能被反复调用但总是失败」**，失败不会改写 `latestActivityAt`，所以一个总抛异常的技能，状态照样停在 `ACTIVE`。验证方法很简单：注册一个总抛异常的技能调用几次，看它的状态是否仍 `ACTIVE`，这正好证明遥测语义是"意向"而非"结果"。`SkillCuratorConfig` 默认 `enabled=true`、`staleAfterDays=30`、`archiveAfterDays=90`、`umbrellaPassMode=DRY_RUN_ONLY`（只出报告不写盘）。

所以上层若想按成功率评估技能质量，必须自己建一套结果侧证据，框架这层给不了。这应该读作刻意的取舍而非缺陷：记录成败需要在工具执行边界之后回写结果，遥测就从旁路观察者变成与执行路径耦合的组件。失败语义、性能开销、异常处理都要重新回答。框架选择旁路化（"遥测绝不能打断 agent 循环"），代价就是盲区。

### 8.5 "意向"记在哪里：进入 `onActing` 的那一刻，工具还没执行

"自进化引擎只记意向不记结果"这句话，源码落点非常精确：`SkillUsageMiddleware` 覆写 `onActing`，在循环遍历 `input.toolCalls()` **调用 `next.apply` 之前**就完成了计数。此刻工具调用还没开始执行，成败无从谈起。判定逻辑也很窄：工具名命中 `VIEW_TOOL_NAMES`（`load_skill_through_path`、`read_skill`）走 `bumpView`，命中 `use_skill` 走 `bumpUse`（后者今天是预留通道）；技能名从入参的 `skillId`、`skill_id`、`name` 三个键兜底提取。计数是 best-effort：`bumpView` 抛出的异常被 `log.debug` 吞掉，注释原话是"遥测绝不能打断 agent 循环"。

另一个容易被忽略的门在下游：`SkillUsageStore` 内部做 provenance 门控，只记录 `createdBy` 为 `"agent"` 或 `"agent-draft"` 的技能。**人类编写的技能根本不进活跃度统计**。这和下一节的状态机是配套的：curator 的自动转换只作用于"agent 创作并已晋升"的技能，pin 住的也跳过。所以"总抛异常的技能停在 ACTIVE"的完整前提是：它得是 agent 创建的、未 pin 的，它的失败调用照样推高 `latestActivityAt`。

怎么验证：注册一个 `load_skill_through_path` 必然失败的技能，调用几次后读 `skills/.usage.json`（usage store 的落盘位置），确认 view 计数照涨；再把同一技能的 `createdBy` 改成非 agent 值，确认计数不再增长。

### 8.6 状态机与节流门：`ACTIVE/STALE/ARCHIVED` 只认时间戳，"伞合并"只是个报告生成器

意向只进不出的下游，就是 `SkillCurator` 的自动转换。一个纯函数 `applyAutomaticTransitions`：遍历 usage store 里 `createdBy=="agent"` 且未 pin 的记录，锚点取 `latestActivityAt`（为空则退回 `createdAt`），早于 `archiveAfterDays` 截止线就走 `mainRepo.delete` 归档。注意这个"删除"是非破坏性的，状态机本身**永不删除、只归档**；早于 `staleAfterDays` 则 `ACTIVE→STALE`，反之 `STALE→ACTIVE` 还能自动复活。`DRAFT` 状态明确不属于 curator，由晋升门负责。这正是"自进化引擎的盲区"的代码形态：锚点只有一个时间戳，没有任何成败信号参与判定（见 8.4 的验证方法）。

周期性触发也有状态机之外的一层：`SkillCuratorMiddleware.onAgent` 在 `doOnComplete` 里调 `maybeRunCurator`，过两道门。持久化的 `lastRunAt` 间隔检查（状态存放在 `skills/.curator_state.json`，跨 JVM 重启存活）和 `PeriodicGate.tryClaim`（本地进程内或多副本共享去重）。首次运行只播种 `lastRunAt` 不执行。新部署不会立刻被 LLM 扫一遍。真正执行跑在名为 `skill-curator-mw` 的单线程 daemon 执行器上，异常被 `log.warn` 吞掉，不影响 agent 循环。至于"伞合并"（umbrella pass），源码诚实标注它是 LLM 整理的**占位**：按名称首段做前缀聚类、写出 markdown 报告到 `skills/.curator_reports/<时间戳>/REPORT.md`，默认 `DRY_RUN_ONLY` 从不实际调用 `skill_manage`，live 合并"留待未来版本"。默认只出报告是风险边界：LLM 自动改写技能文件是不可逆写操作（8.7 说过无版本号回滚），错误合并的代价远大于人工审阅报告的成本。

怎么验证：把 `intervalHours` 调到极小并调用 `runCuratorOnce()`，对比 `skills/.curator_reports/` 下的报告内容。你会看到 `consolidations: []` 的空 yaml 骨架，证明"整理"目前只到报告为止；再观察一个长期无人查看的 agent 技能跨过 `staleAfterDays` 后状态翻成 `STALE`。

### 8.7 缺口（上层职责）

机制看完，剩下的边界要认清：自进化回路并不完整。有评估、有遥测、有剪枝，但**无迭代与合并**（改技能内容、合并相似技能）能力；跨会话、跨用户的遥测聚合缺失；技能入仓即覆盖，**无版本号与回滚**；压缩成本治理、语义检索、多租户隔离也都缺。这些不是 bug，是框架明确划在"应用侧"的边界。

### 8.8 你该怎么用

认识了机制与边界，落到动手清单：

- 扩展技能：实现 `AgentSkillRepository` SPI，别去继承那两个 final 默认类；`get(name)` 一定判空。
- 选技能仓：先查框架的 8 种实现，别自造。
- 评估技能质量：别依赖 `latestActivityAt`，它分不清"没人用"和"用了总失败"，自建结果侧指标。
- 上生产前：补上迭代/合并、版本回滚、跨会话聚合这几块框架缺口。

**本章出现的类型**（完整类索引见附录）：`SkillRuntime` / `SkillCatalog`（final 默认实现）、`AgentSkillRepository`（可替换存储 SPI）、`WorkspaceSkillRepository`（文件系统单例）、`SkillCurator`（自进化引擎）、`SkillUsageMiddleware`（记调用意向）、`SkillPromotionGate`（晋升门）。

### 本章关键类型速查

本章关键类型的职责分工如下。`AgentSkillRepository`：技能存储 SPI：save / load / loadAll / 遥测。`SkillRuntime`：技能运行时：加载 / 查询 / 包渲染。`SkillCatalog`：技能元数据目录：list / get。`SkillCurator`：技能生命周期管家：晋升 / 退役裁决。`SkillSecurityScanner`：候选技能入仓前的安全扫描门。`SkillPromotionGate`：晋升门：审批通过才放行。`SkillUsageMiddleware`：记录调用意向（不记成败）。`SkillCuratorMiddleware`：收尾时记录遥测。`HarnessSkillMiddleware`：harness 技能中间件：合并/过滤/物化/安装/渲染五步。`MarketplaceStager`：市场技能物化器：SHA-256 去重、孤儿宽限、可执行位恢复。`SkillUsageStore`：技能使用计数与 provenance 门控。`PeriodicGate`：周期任务的多副本去重闸门。

### 本章小结

本章的实用结论有三条：技能契约在内核、实现在扩展，先查 8 种既有仓库再自建；自进化引擎的盲区（只记意向不记成败）意味着质量把控永远在上层；晋升门禁的三种内置实现（审批放行 / 通知等待 / 全部拒绝）里，NotifyAndWaitGate 最接近生产形态，但审批渠道仍需你自己接。

## 第 9 章 权限与人在回路（HITL）

> **本章目标**：理解权限引擎的判定顺序与 HITL 的挂起-恢复配对；能配置权限模式，并正确实现确认回灌而不是伪造结果。

### 本章心智模型：门禁与叫停键

**权限是门禁**：决定 Agent 能不能用某个工具、能不能读某个资源。判定顺序是固定的。deny 规则 → ask 规则 → 内建豁免工具检查 → allow 规则 → 模式兜底 → 默认 ASK。**顺序不能改**：先问后查的意义在于「明确拒绝」优先于一切便利放行。
**中断是叫停键加书签**：Agent 干到一半被叫停，系统记住停在哪一步、上下文是什么，下次接着干。不是崩溃。HITL 就是把「该不该执行这个工具」的裁决权交给外部：挂起、把待确认请求暴露出去、拿到裁决、回灌、续跑。
有一条硬边界：**不要在中间件里伪造一个「结果」塞进上下文**，那样绕过了挂起 / 续跑语义，状态机、事件流与结果回灌会各说各话。
**怎么验证**：把某工具配成 ASK 模式触发一次挂起，观察挂起事件与恢复事件的配对关系。两件事的 id 能对上，链路才是通的。

权限与 HITL 是 Agent 能"安全地把手交出去"的两根保险。最容易踩的两个坑都和反直觉预期相反：一是以为把 `PermissionMode` 设成 `BYPASS` 就能关掉所有确认，其实工具自身的安全检查标了 bypass-immune，危险路径照样拦；二是以为人在回路是"暂停线程等用户输入"，其实它是"把工具执行权交给外部、再把结果当事件回灌"，中间件里伪造一个结果只会让状态机与事件流各说各话。

把这套机制想成门禁和叫停键最顺：`PermissionEngine` 是门禁值班室，按固定优先级逐层短路，不是把所有规则丢给模型判断；工具自身检查是不受豁免的安检，哪怕模式是 `BYPASS` 也生效；HITL 是叫停键加书签，工具被挂起、外部执行完把结果作为事件回灌、框架从断点续跑；中断描述就是那张书签，记着停在哪一步，但它没有 TTL，进程重启就丢。

### 本章路线

| 小节 | 讲什么 | 回答什么问题 |
|---|---|---|
| 9.1 | 权限引擎的固定判定顺序 | 为什么 `BYPASS` 关不掉工具自身的安全检查 |
| 9.2 | HITL 的挂起与恢复链路 | 一次 HITL 到底挂在哪里，靠什么配对 |
| 9.3 | AG-UI 协议层的中断扩展点 | 协议层管不管中断的生命周期 |
| 9.4 | 建议规则 | 用户点一次「总是允许」怎么变成永久规则 |
| 9.5 | 确认的两条通路与同一个回灌点 | 拿到确认结果之后该怎么回灌 |
| 9.6 | 运行期改权限模式 | 为什么不能就地翻转模式 |

### 9.1 权限引擎

门禁先看：`PermissionEngine` 是权限判定的 final 类。`ToolBase.checkPermissions` 默认返回 `PermissionDecision.passthrough(name)`，把决定权交还引擎。引擎按固定优先级逐层短路：

1. 工具级 **deny** 规则（最高优先）
2. 工具级 **ask** 规则
3. **工具自身检查**（bypass-immune）：只读模式下的写操作、危险路径、以及 `ToolBase.checkPermissions(input, context)` 的返回
4. 工具级 **allow** 规则
5. `PermissionMode.BYPASS` 兜底
6. 默认 **ASK**；在 `PermissionMode.DONT_ASK` 下转为 **DENY**

第 3 层标为 bypass-immune 是关键：**即使把模式设成 `BYPASS`，工具自身的安全检查也不会被跳过**。这解释了为什么「想关掉所有确认」不能靠改 `PermissionMode` 实现，危险路径与只读约束是硬边界。

规则在引擎构造时从 `PermissionContextState` 快照到自己的可变表，原始 context 不被修改，因此运行期 `addRule(...)` 只影响当前引擎实例。判定结果为 `PermissionDecision`，以 `Mono<PermissionDecision>` 异步返回。

**排查提示**：若一条 allow 规则「看起来没生效」，先往上查有没有 deny / ask 抢先短路，再查是不是第 3 层的工具自身检查拦下了，这三处都排在 allow 之前。

### 9.2 HITL 的两事件配对：一次 HITL 到底挂在哪里

HITL 不是「暂停线程等用户输入」，而是**把工具执行权交给外部，再把结果作为事件回灌**。理解这一点，才不会在中间件里伪造结果。

HITL 通过事件承载：`RequireExternalExecutionEvent` / `ExternalExecutionResultEvent` 均带 `replyId` 可配对。完整链路是：工具被标记为 `externalTool`（典型是 `SchemaOnlyTool`）→ 调用抛 `ToolSuspendException` 挂起 → 框架发出 `RequireExternalExecutionEvent`（带 `replyId`）→ 外部系统完成执行并回填 → 框架消费 `ExternalExecutionResultEvent` → 推理循环从挂起点续跑。两个事件靠 `replyId` 配对，这也是它们必须带该字段的原因。

因此有一条硬边界：**不要在中间件里伪造一个「结果」塞进上下文**，那样绕过了框架的挂起/续跑语义，状态机、事件流与结果回灌会各说各话。中间件在这里只该做三件事：配对、落盘、把待办暴露出去。

### 9.3 协议层的 HITL 扩展点

挂起的工具要把裁决权真正交到外部，还得经过协议层这一站。在 AG-UI 协议层，HITL 中断通过 `Interrupt` 描述（`id`/`reason`/`toolCallId`/`responseSchema`/`metadata`）在事件流里承载。`AguiResumeCoordinator` 负责 resume 协调，但它**不可替换**（包私有 final），且 resume 仅 `tool_call` reason 通过，`input_required` 等**静默丢弃**。

> 坑在这里：AG-UI 的 HITL 中断描述（`pendingInterruptsByThread`）**无 TTL/淘汰**，一个未处理的中断会一直挂在线里，不会自动过期，进程重启即全部丢失，仅 `RUN_FINISHED` 时清理。上层必须自己兜底超时。

把本节的两个事实合起来看，能得到一个更一般的结论：**协议层只负责承载中断，不负责中断的生命周期**。上面 blockquote 里的三条事实。无 TTL、重启即丢、仅 `RUN_FINISHED` 时清理。决定了超时、清理与重启恢复全部是上层职责，否则内存与业务状态都会泄漏。

### 9.4 建议规则：权限引擎的自我学习回路

权限引擎不只在进出两个口子上有讲究，它还会反过来学习。一个反直觉的事实：权限系统不只是裁决者，它还是学习者。`PermissionEngine` 在返回 ASK 决策时，会调用该工具的 `generateSuggestions(input)`，把生成的规则通过 `PermissionDecision.withSuggestedRules(...)` 挂在决策对象上。注意是挂在决策上，而不是挂在 `ToolUseBlock` 上。也就是说，建议规则在事件流与工具调用块里都看不到，只有权限钩子与恢复层能读到它。这个"看不到"是安全设计：事件流与工具调用块是模型可见面，把建议规则放进去，等于让模型能读到、甚至间接影响权限规则的生成。裁决权留在框架侧，模型可见面就不携带权限语义。

这条回路的另一半在恢复侧。`ConfirmResult` 除了 `confirmed` 与 `toolCall`，还有两个字段容易被忽略：`rules`（确认时注册给引擎的新规则）与 `reason`（拒绝时替换默认文案）。把建议规则装进 `ConfirmResult.rules` 回灌后，引擎按规则的 `behavior` 扩充自己的 allow/deny/ask 表，今后相同调用自动放行。用户点一次"总是允许"，就变成了永久规则。

这也解释了 `PermissionRule.source` 字段里为什么会有 `"suggested"` 这种取值：规则来源不是装饰，而是审计线索。一条 allow 规则"没人配过却生效了"，先查它是不是某次确认时被顺手接受的建议规则。验证方式：触发一次 ASK，接受建议规则后重发相同调用，观察第 2 次不再挂起且引擎规则表多了一条 `source="suggested"` 的记录。

### 9.5 确认的两条通路与同一个回灌点

建议规则要生效，靠的是确认结果的回灌。那么回灌到底怎么做？权限 ASK 在两种调用方式下走不同通路，但汇聚到同一个恢复点。Blocking 的 `call()` 返回的 `Msg` 里携带状态为 `ASKING` 的 `ToolUseBlock`（`GenerateReason` 为 `PERMISSION_ASKING`）；`streamEvents()` 则直接发出 `RequireUserConfirmEvent`，其 `getToolCalls()` 给出待确认列表。恢复时两者相同：把 `ConfirmResult` 列表放进 `Msg.METADATA_CONFIRM_RESULTS`，作为下一次 `call` 的输入消息 metadata 回灌。

事件侧还有一个容易漏掉的事件：恢复执行时事件流会先发出 `UserConfirmResultEvent`，它的 `replyId` 对应之前那次 `RequireUserConfirmEvent`。这是流式消费方做"确认请求/确认结果"配对的键，与第 5 章 `replyId` 一次模型回复的生命周期语义一致。

这条设计与 9.2 的外部执行配对是同一个模式的两份实例：**请求与结果各成一个事件、靠稳定 ID 配对、恢复永远走下一次 call 的入口**。在中间件里伪造结果之所以被禁止（见本章心智模型），根源就是这三条约定会被同时打破。

### 9.6 运行期改权限模式：为什么不能就地翻转

通路与回灌都稳定之后，还剩一个运行中的变量：权限模式本身。`ReActAgent.setPermissionMode(userId, sessionId, mode)` 的实现值得细看：它没有去改任何引擎实例，而是走 `updateAgentState(..., "permission_mode_changed", ...)`，把 mode 写进会话 `AgentState` 里的 `PermissionContextState`（`withMode(mode)` 产生新快照；`updateAgentState` 内部按是否启用会话日志分两支。直接改写状态，或以条目记入会话日志、加载时重放，两条路都落在会话状态上）。生效时机是**下一次 call**。正在进行中的 call 仍沿用它启动时构造的引擎。

为什么必须这样绕一道？答案在 `PermissionEngine` 的构造语义：引擎在构造时把 `PermissionContextState` 的规则快照进自己的不可变表，`EXPLORE` 这类模式判定依赖构造时固化的上下文，无法在运行中被安全地原地切换。Harness 的计划模式（见第 10 章）正是因为需要"动态可切换"，才刻意**不复用** `PermissionMode.EXPLORE`。这一点是框架源码注释里明说的设计取舍。

验证方式：在一次 call 进行到一半时调用 `setPermissionMode`，观察本次 call 的权限判定不变、下一次 call 才切换；重启后再确认 mode 随 `AgentState` 恢复，而不是只存在于内存。

本章出现的类型：`PermissionMode`（DEFAULT / ACCEPT_EDITS / EXPLORE / BYPASS / DONT_ASK）、`ToolBase`（权限+并发安全+外部工具标记的基类）、`InterruptContext`（中断上下文快照：source / timestamp / userMessage / pendingToolCalls）、`InterruptControl`（单次执行的协作式中止信号）、`ConfirmResult`（单个工具调用的用户确认决策）。完整类索引见附录。

---

### 本章关键类型速查

| 类型 | 职责 |
|---|---|
| `PermissionEngine` | 权限判定引擎：deny → ask → 豁免 → allow → 模式兜底 |
| `PermissionMode` | 权限模式：DEFAULT / ACCEPT_EDITS / EXPLORE / BYPASS / DONT_ASK |
| `PermissionBehavior` | 判定行为：ALLOW / DENY / ASK / PASSTHROUGH |
| `ToolBase` | 工具基类：权限检查挂在执行链最前 |
| `InterruptControl` | 单次执行的协作式中止信号 |
| `InterruptContext` | 中断上下文快照：来源 / 时间 / 待确认工具 |
| `InterruptSource` | 中断来源：USER / TOOL / SYSTEM |
| `PermissionRule` | 工具名+匹配模式+行为+来源的四元组规则，source 含 suggested |
| `PermissionDecision` | 判定结果，可携带 rewrittenInput 与 suggestedRules |
| `ConfirmResult` | 单次确认决策：confirmed/toolCall/rules/reason |
| `ToolDangerousPathConstants` | 内置危险路径清单，命中后即使 BYPASS 也强制 ASK |

### 本章小结

本章两个机制共享一个心智模型：把控制权交出去再拿回来。权限引擎的顺序是「先拒后问」，HITL 的事件是「挂起与恢复成对」。框架把协议层的中断描述做好了，但挂起项的生命周期（超时、清理、重启恢复）全是上层职责。这一点在第 15 章协议适配时会再度出现。

## 第 10 章 HarnessAgent 与运行时装配：它是装饰器，不是子类

> **本章目标**：理解 HarnessAgent 的装饰器定位与装配收敛原则；能按装配核对表搭出一条完整装配链，并解释为什么装配必须收敛到一个入口。

### 本章心智模型：产品装配线

**裸 Agent 只是能推理的发动机**，`HarnessAgent` 在外面套上外壳、装好工具箱 / 记忆 / 技能 / 计划模式，变成能直接交付的整车。它是**装饰器，不是子类**：不重写推理循环，只在 ReActAgent 外做装配。这也是「上层禁止重造运行时」的体现。
**Gateway 是总服务台**：所有外部请求先到总台统一分派，不让客人直接闯进车间。**MessageBus 是车间广播**：各工序状态变更通过广播通知相关人员。**SessionTurnGate 是叫号系统**：同一会话同一时间只服务一位柜员。
装配最核心的纪律是**收敛到一个入口**：新增能力如果要求改多处装配点，胶水指数就失控了。核对表里每一条，都是在保护「一处装配、处处生效」。
**怎么验证**：数一数你的应用里有多少处代码在「new HarnessAgent / 配 middleware」。超过一处，装配就已经分叉了。

> 读完本章你能回答：为什么按继承扫描会漏掉 HarnessAgent？2.1.0 关掉了哪个缺口、又留了哪个？以及"默认安不安全"为什么必须有一个可检查的答案。

### 本章路线

先讲清装饰器结构与装配收敛这两条主干，再以计划模式为样本看一条完整装配链在运行期的行为，最终落到可核对的装配清单与实践建议。

| 小节 | 讲什么 | 回答什么问题 |
|---|---|---|
| 10.1 | 外壳的边界与资源释放 | 套壳套了什么、`close()` 时按什么顺序收尾 |
| 10.2 | 装饰器结构与继承扫描的盲区 | 为什么按继承扫描会漏掉 HarnessAgent |
| 10.3 | 装配收敛到一个入口 | 装配为什么必须收敛、"默认安不安全"从哪来 |
| 10.4 | 计划模式的强制点在 onActing | 只读保证为什么不经权限引擎 |
| 10.5 | 计划状态放在 AgentState | 运行时状态的落点为什么只有一处 |
| 10.6 | 计划文件经 WorkspaceManager 落盘 | 一次写入如何适配三种后端 |
| 10.7 | 装配核对表 | 逐项核对哪些 builder 参数 |
| 10.8 | 装配侧核对：三件套从哪来 | 计划模式怎么做到一处装配处处生效 |
| 10.9 | 你该怎么用 | 三条最常用的操作建议 |

### 10.1 精装外壳，不重写推理循环

从心智模型的装配线出发，先看外壳本身：裸 `ReActAgent` 是发动机，只有推理循环，没有工作区、记忆、状态治理。`HarnessAgent` 在外面套壳、装好工具箱与记忆，变成能交付的"整车"。`close()` 时按工作区索引 → MCP 客户端 → delegate 顺序释放，全程不 emit 额外事件；`getDelegate()` 是检修口，能穿透外壳取到内核实例。

### 10.2 装饰器，不是子类（本章主干）

外壳能套得这么干净，靠的是它的实现方式：`HarnessAgent` 直接 `implements Agent`，内部持有 `private final ReActAgent delegate`。这带来三个可推导结论：事件序列骨架与内核一致（沙箱生命周期走 `close()` 回调、不 emit 额外事件）；中间件链经 delegate 生效；需要时可 `getDelegate()` 穿透。

最该记住的是：**正因为它是装饰器而非 `AgentBase` 子类，按继承关系做静态扫描会漏掉它**。第 1、3 章都出现过同一结论，凡涉及"找所有 Agent 实现"，都应按具体类型枚举，而不是按父类。

### 10.3 装配必须收敛到一个入口（本章主干）

既然外壳只是装配而不改内核，装配本身放在哪里就成了全部关键：`model` / `toolkit` / `middlewares` / `stateStore` / `distributedStore` / `conflictPolicy` / `workspaceFactory` 这些参数如果散落多处，同一个 Agent 会被不同路径以不同方式拼出来，默认值是否生效也随之不可推理。把它们收进仅有的 builder，才能让"默认安不安全"有一个可检查的答案，这正是 24.1「全仓只允许一个实现位置」在装配层的具体形态。

2.1.0 关闭了一个历史缺口：`HarnessAgent.Builder.conflictPolicy(...)` 已暴露并委派内核、`fromAgent` 也会传播，因此 HarnessAgent 路径下可显式设 `FAIL`。但**别把这一步当并发问题的终点**，`sessionTurnGate()` 默认仍是 `null`，跨实例互斥必须另行装配（第 11 章）。

### 10.4 计划模式的强制点不在权限引擎，而在 onActing

装配收敛之后，看一条完整装配链在运行期如何治理。最典型的样本是计划模式。反直觉结论先行：Plan Mode 的只读保证不是靠 `PermissionMode.EXPLORE` 实现的，恰恰是靠**绕开**权限引擎实现的。`PlanModeMiddleware` 的源码注释把原因写得很直白：权限模式在 `PermissionEngine` 构造时被不可变快照，无法在运行期切换，而计划模式必须动态进出。所以框架选择在中间件的 `onActing` 扩展点上做确定性拦截：`isPlanActive` 为真时，逐个检查 `ToolUseBlock`，只有只读工具与白名单（`plan_enter`/`plan_write`/`plan_exit`/`todo_write`/`agent_spawn`/`agent_send`/`agent_list`/`task_output`/`task_list`）被放行，其余调用根本不执行，而是合成一条 `ToolResultState.DENIED` 的工具结果写回上下文并以 Start/Delta/End 三段事件流出（复用第 5 章的三段式结构）。

这带来两个可推导结论。其一，被拒调用会以完整事件序列出现在流里。消费者看到的是「一次 DENIED 的工具执行」而不是异常或静默跳过，所以不能用「有没有工具异常」来探知计划模式是否拦截过。其二，中间件同时挂 `ON_SYSTEM_PROMPT` 与 `ON_ACTING` 两个扩展点，系统提示刷新发生在 `onSystemPrompt` 钩子（每次模型边界前的提示构建都会执行）。这意味着同一 `call()` 内模型可以中途从 PLAN 切到 BUILD，而提示词会同步跟上；BUILD 模式下如果存在历史计划文件，提示会附带 `BUILD_MODE_PLAN_HINT`，明确「路径存在不等于已获批」，防止模型把文件路径当成批准凭证。

顺带一个连源码注释都会骗你的陷阱：`PlanModeMiddleware` 里覆写的 `onModelCall` 是**死代码**。`activePoints()` 只声明了 `ON_SYSTEM_PROMPT` 与 `ON_ACTING`，按第 7 章的窄声明规则，未声明的钩子永远不会被调用，但其 javadoc 仍写着 "Refresh mode rules at each model boundary"。判断一个钩子是否生效，只认 `activePoints()`，不认方法有没有写、注释说了什么。

怎么验证：关掉所有权限规则（空规则集）再开 `enablePlanMode()`，在 PLAN 阶段调 `write_file`。拒绝依然发生。这证明只读保证不依赖任何权限配置，是一条独立的治理层，与第 9 章权限引擎「先拒后问」是并行而非嵌套的两套机制。

### 10.5 状态放在 AgentState，而不是进程内变量

拦截发生在中间件，但"是否处于计划模式"这个判断依据存在哪里，决定了它在分布式场景下是否可信。这是本章最值得带走的一条设计决策。`PlanModeManager` 的类注释明确写道：是否处于计划模式、当前计划文件路径，都存在 `AgentState` 内的 `PlanModeContextState`（通过 `state.getPlanModeContext()` 读写），随会话一起持久化。进程重启、节点切换、跨副本恢复后，**计划阶段会一起恢复**。类注释原文还点破了反命题：如果用一个进程内 boolean，分布式场景下一次切换就会丢。这与第 11 章「默认配置下跨实例并不安全」的语境呼应：凡是需要跨调用、跨节点存续的运行时状态，落点只有 `AgentState` 一处，进程内变量默认是不可信的。

由此还产生一个三件套的职责分工。`PlanModeManager` 只做状态协调：`enter` 是幂等的（已激活时只补默认路径），`exit` 也是幂等的且**故意保留** `currentPlanFile`。退出后文件路径仍在 state 里，供 BUILD 模式提示模型重读计划（上下文压缩后模型不必记住当初的工具调用）。`PlanModeTools` 提供三个模型可见的工具，其中 `plan_exit` 的关键实现是覆写 `checkPermissions` **永远返回 `PermissionDecision.ask(...)`**。即使没有任何权限规则配置，退出计划模式也强制走 HITL 确认；`callAsync` 只在用户批准后才执行。`PlanModeMiddleware` 则做拦截与提示注入。状态、入口、闸门三者解耦，任何一个都可以单独替换。

怎么验证：在 PLAN 阶段写好计划后直接杀进程重启（或换副本），用相同身份重建 Agent，`isPlanModeActive` 仍为 true。如果把这套状态改写进进程内变量再测，第 2 次启动就会回到 BUILD 模式。差异即证据。

### 10.6 计划文件经 WorkspaceManager 落盘：一次写入，三种后端

状态有了落点，计划文件本身也要有落点，而落点选错了同样会在远端或沙箱下失效。`plan_write` 的写入路径是 `PlanModeManager.writePlan`，它调用 `workspaceManager.writeUtf8WorkspaceRelative(...)`，而不是 `java.nio.file.Files`。源码注释把这层的意义说透了：写入落在 Agent 文件系统配置的任何后端上（本机、沙箱、远端 KV），而逻辑路径对每个隔离作用域都保持 `<planDir>/PLAN.md`（默认目录 `plans`）。隔离不是靠把作用域编码进路径，而是由文件系统透明施加（远端是 store namespace，沙箱是 snapshot key）。这正是架构文档里那条纪律的实例：「直接 `java.nio.Files` 在沙箱或远端模式下会写错地方」。第 12 章讲的文件系统路由，在计划文件这里就有一个最小可观察的落点。

白名单设计也值得注意：`plan_write` 是**专为计划模式设计的写入入口**，而通用 `write_file` 被排除在白名单外。因为后者会让模型在只读阶段写任意文件。若按需放开 shell（`allowShellInPlanMode`），`execute` 进入 `additionalAllowed`，但文件编辑工具依然被拒，且系统提示会追加强制只读的字样。源码与文档共同承认这是一条**变弱**的保证：shell 是双用途工具，按工具名判定无法区分读和写，所以逃逸口只有靠提示词约束加沙箱兜底。这符合全书反复出现的模式。确定性拦截给默认安全，逃生口必须显式开启并自担风险。

### 10.7 装配核对表

机制讲完，装配动手前先备一张核对清单。生产装配时逐项确认 builder 参数，比记默认值更可靠：

- `model` / `toolkit`：决定能调什么模型、看见哪些工具。
- `middlewares`：所有横切能力的仅有的落点，缺一个就是缺一层治理。
- `stateStore`：决定 `supportsVersioning()`，进而决定 CAS 是否成立。
- `distributedStore`（及其 `sessionTurnGate`）：决定进程内还是跨实例互斥。
- `conflictPolicy`：默认 `OVERWRITE` 会静默吞掉并发冲突。
- `workspaceFactory`：决定每个任务/会话是否有独立工作区。

### 10.8 装配侧核对：三件套从哪来

这张核对表的"一处装配、处处生效"原则，在计划模式上有一个现成的正面样本。Builder 上只有 `enablePlanMode()`、`planFileDirectory(...)`、`allowShellInPlanMode()` 三个开关，背后自动装配共享同一个 `PlanModeManager` 的中间件与三工具。用户不需要知道三件套的存在，也不可能出现「装了工具忘了装拦截」的分叉。对比第 9 章的权限模式：`EXPLORE` 是构造期快照，Plan Mode 是运行期开关，二者不可互替；程序化进出用 `enterPlanMode`/`exitPlanMode`（后者不经 HITL，是给管理台用的可信入口）。

判别一次运行的终态时有个实用陷阱：`isPlanModeActive() == false` 本身有歧义。模型可能从未进入计划模式（合法决定），也可能已获批准退出。要区分「起草了计划但没退出」与「只说不做」，需结合是否出现过 `plan_enter`/`plan_write` 的工具事件与计划文件是否存在，三者一起看才是完整答案。

### 10.9 你该怎么用

最终把本章收成三条操作建议：

- 需要内核实例：`getDelegate()` 穿透，别假设它是子类。
- 装配：所有参数收进仅有的 builder / 自动配置；逐项问"不显式设会用哪个默认值、安不安全"。
- 2.1.0 后可在 HarnessAgent 路径设 `FAIL`，但跨实例互斥仍要装 `sessionTurnGate`。

**本章出现的类型**（完整类索引见附录）：`HarnessAgent`（装饰器，非子类）/ `ReActAgent`（delegate）、`MessageBus` / `WorkspaceMessageBus`、`AsyncToolRegistry` / `WorkspaceAsyncToolRegistry`、`PeriodicGate` / `LocalPeriodicGate` / `StoreBackedPeriodicGate`、`SessionBridge`。

---

### 本章关键类型速查

| 类型 | 职责 |
|---|---|
| `HarnessAgent` | 生产级装配装饰器：工具箱 / 记忆 / 技能 / 计划 / 沙箱 |
| `GatewayBootstrap` | 网关装配入口：四协议统一收敛 |
| `MessageBus` | 跨会话 / 跨进程消息传输：队列 / 日志 / 广播三模式 |
| `AsyncToolRegistry` | 异步工具执行登记：注册 / 完成 / 失败 / 找陈旧 |
| `HarnessSkillMiddleware` | 技能渲染进系统的中间件 |
| `SubagentsMiddleware` | 子代理装配中间件（见第 14 章） |
| `PeriodicGate` | 周期性放行门控（含 Local 与 StoreBacked 两种实现） |
| `SessionBridge` | 会话桥接组件 |
| `PlanModeManager` | 计划模式状态协调：进/出幂等、计划文件路径与经工作区的写入 |
| `PlanModeMiddleware` | onActing 确定性拦截非白名单工具 + 系统提示注入 |
| `PlanModeTools` | plan_enter/plan_write/plan_exit 三工具，plan_exit 恒 ASK |
| `PlanModeContextState` | 存于 AgentState 的计划模式持久化状态 |
| `WorkspaceManager` | 工作区写入入口，按文件系统后端路由落盘 |

### 本章小结

本章是第 2 篇和第 3 篇的分水岭：前面讲单点机制，本章讲把它们装成整车。记住两个「不是」：装饰器不是子类（不重写推理循环）、装配入口不是点缀（多了就分叉）。第 11 章的并发安全、第 19 章的 starter，都是装配链上不同位置的环节。

## 第 11 章 会话状态、并发与一致性：默认配置下跨实例并不安全

> **本章目标**：理解两级并发闸门与快照 / 日志双机制；能判断自己的部署形态是否需要分布式闸门，并选对状态后端。

### 本章心智模型：存档点、录像回放与叫号系统

把会话想成一局游戏：**state/ 快照是存档点**，每过一关把角色属性存一份，读档直接还原；**session/ 日志是录像回放**，不存结果而是把每步操作追加记录，恢复就重放录像。快照快但只有终态，日志慢但能回放全过程、支持迁移恢复。框架两套都给了，用途不同，别混。
**并发是两级闸门**：第 1 级在实例内（公平信号量，同会话串行），第 2 级跨实例（分布式 turn 锁）。默认只有第 1 级。**默认配置下跨实例并不安全**，第 2 个实例可以在第 1 个实例还在跑时改同一会话。
**怎么验证**：两个进程各起一个 Agent 指向同一会话，不接分布式闸门时观察交替写入；自己实现 `SessionTurnGate` 接进 `DistributedStore` 后复测，抢不到锁时 `TurnBusyException` 出现即闸门生效。beta2 框架只内置进程内实现，跨节点闸门是 SPI 而非成品。

> 读完本章你能回答：为什么两个 JVM 并发调同一会话会静默覆盖？beta2 为什么没有现成的跨节点闸门可用？以及"跨实例安全"到底靠哪三件事保证。

### 本章路线

| 小节 | 讲什么 | 回答什么问题 |
|---|---|---|
| 11.1 | 两级闸门：实例内 + 跨实例 | 少一层闸门会发生什么 |
| 11.2 | `SessionTurnGate` 的实现现状 | 跨节点闸门为什么得自己实现 |
| 11.3 | `DistributedStore` 的硬性约束 | 装配默认值骗了你什么 |
| 11.4 | 会话日志的真身 | 日志的并发控制在哪一步 |
| 11.5 | 写者 fencing | 谁永远不能再写 |
| 11.6 | `InvocationRecorder` | 事件怎么变成已持久记录 |
| 11.7 | 默认后端与导出 | 日志落在哪、导出是什么形态 |
| 11.8 | 给架构师的三个提醒 | 部署时最容易踩的坑 |
| 11.9 | 你该怎么用 | 多实例部署的接线清单 |

### 11.1 两级闸门：实例内 + 跨实例，少一层就裸奔

心智模型里的"叫号系统"就是闸门，先看它有几级。第1级 `callGates` 在 `AgentBase` 内，**自动生效**，保证实例内同一会话不并发，但它无超时、无排队上限、无"忙"信号。第2级 `SessionTurnGate` 在 `HarnessGateway` 的**网关入站**处，**需显式接线**，跨实例互斥，有 `TurnBusyException` / `isRunning` 这样的"忙"信号。

关键陷阱在于：`SessionTurnGate` **只被网关入站路径消费**，`HarnessAgent.call` 路径根本不经过它。所以如果你自建入口、不经 `HarnessGateway`，第2级**不会自动生效**，必须自己在准入段调 `acquire()`。多级部署时，会话并发是最容易被"默认配置"骗过的地方。

### 11.2 只有一种内置实现：跨节点闸门是 SPI

闸门有两级，第2级的接口只有 `acquire(key)→TurnLease` 与 `isRunning(key)` 两个方法。beta2 的内置实现只有一个，这是本章最该记住的版本事实：

- **`LocalSessionTurnGate`**（进程内）：`ConcurrentHashMap<String, Semaphore>`，每 key 一把 `new Semaphore(1, true)` 公平信号量。`acquire` **阻塞等待、永不抛 `TurnBusyException`**，框架的原话是"本进程内同 key 严格串行，但绝不容忍拒绝"。
- **跨节点实现：框架只留接口，没有交付类。** 全仓 `implements SessionTurnGate` 只有 `LocalSessionTurnGate` 一处；`ControlPlaneSessionTurnGate` 在 beta2 已被移除，`/api/v1/dp/locks/acquire` 这组控制面端点在源码里只剩 `DistributedStore` 的 javadoc 提及，配套类与 HTTP 调用都不存在。`DistributedStore.sessionTurnGate()` 的接口注释仍写明「跨节点协调由控制面托管锁承担」，但返回类型是 SPI：你要接跨实例互斥，就得自己实现 `acquire/isRunning` 并注入 builder。

这不是「找错了扩展点」，而是版本行为变化。beta1 曾提供控制面闸门类，beta2 把它从发布包里删掉了；沿用旧文档里的类名会编译失败。自己实现时，`SessionTurnGate` 的语义约定仍清晰：`acquire(key)` 拿到 `TurnLease` 后必须 `close()` 释放；接口注释明确「短超时的分布式实现抢不到锁时抛 `TurnBusyException`，让网关跳过重复唤醒」，与 `LocalSessionTurnGate` 的「阻塞等待、永不拒绝」构成镜像。租约时间、续租间隔、抢锁超时与不可达降级窗口都是**你实现的参数**，框架不再提供常量，也不再替你决定「静默降级还是 fail-fast」。这正是把它留在应用层的代价。

### 11.3 DistributedStore 的硬性约束

选实现之前，先看清装配层的默认值是怎么坑人的。`DistributedStore` 里 `agentStateStore()` 与 `baseStore()` 都是 `build()` 强制非空的必需项；而 `sessionTurnGate()` **默认返回 `null`**，于是回落到进程内的 `LocalSessionTurnGate`，**不显式装配，就只有进程内互斥，跨实例不成立**。

更硬的一条：装配分布式闸门时，框架**强制要求 `conflictPolicy=FAIL`**，否则并发状态写入会 *silent overwrites*（源码级约束）。这与第 3、20 章的 CAS 结论串起来：跨实例并发的正确性，由 `SessionTurnGate`（主保护）+ `conflictPolicy=FAIL`（兜底）+ 版本化状态存储 CAS **三者共同保证**，缺一不可。

### 11.4 会话日志的真身：不可变提交链加一次头指针 CAS

闸门决定"谁现在能写"，接下来看写下去的东西长什么样。反直觉结论先行：会话日志的并发控制不在「追加」这一步，而在**头指针**这一步。`AtomicThreadJournal` 的类注释只有一句话：「不可变提交链，由一次带 fence 的头 CAS 使之可见；不存在基于列举的恢复」。事件不是逐条写入日志文件，而是打包成 `Commit`（含 `batchId`、`parent`、`firstSeq`/`lastSeq`、哈希、事件与 payload blobs），每个提交对象不可变；`Head`（`seq`/`epoch`/`owner`/`leaseUntil`/`commitId`）通过 `AtomicJournalStorage.compareAndSet` 原子替换。读者只需要读 `head.json` 加沿链回溯 commits，就能得到稳定前缀。`ThreadJournal.scan` 的默认实现就是按 `readAfter` 分批遍历，遇缺口直接抛 `JournalException("Missing committed prefix")`，绝不猜测。

这个设计的正确性论证与 11.3 的 CAS 结论同源但用途不同：状态存储的 CAS 保证**终态**不互相覆盖，日志头的 CAS 保证**过程**只有一条线性历史。批次哈希（每个 Commit 记录 `parent` 与自身 `hash`）让提交链可以校验完整性，也意味着日志天然适合审计回放。本章「存档点 vs 录像回放」的心智模型，在实现层就是这两套写入路径的分工。

### 11.5 写者 fencing：epoch、租约与永久封印

提交链有了，还要回答谁有资格写它、谁被排除在外。`ThreadJournal` 接口的核心三件是 `acquire(owner, lease)`、`commit(writer, batchId, expectedSeq, events)`、`sealWriter(owner)`。`AtomicThreadJournal.acquire` 里有一个最多 32 次的重试循环：每次都读 `head.json`、校验租约未过期、当前 owner 匹配且 epoch 一致，然后用 CAS 抢占写权；任何一步失败都意味着「写者所有权已过期或被 fence」。`commit` 携带 `expectedSeq`，做的是期望序号上的乐观并发。两个写者同时提交，只有一个能把头从旧 seq 推进到新 seq。这和状态层的 CAS 是同一个思想在日志层的投影，但注意它多了一层**租约**（`leaseUntil`）：所有权是有时限的，过期即失效，避免崩溃进程永久占锁。

最有意思的是 `sealWriter`：它**永久封印**一个写者身份。包括尚未开始的 acquire 也会被拒（`sealed` 检查在重试循环的第 1 步），但**不影响其他身份继续接管会话**。这就是会话恢复「绝不自动重放不确定副作用」的底层机制：把结果不明的旧执行者永久排除出历史，让新的执行者在已确认前缀上续写，而不是替它补写它没写完的部分。与 `ThreadRecovery` 结论对接：闸门决定「谁现在能写」，fencing 决定「谁永远不能再写」。

### 11.6 InvocationRecorder：单次执行的有序接收与失败保留缓冲

日志与 fencing 是日志层的机制，它们和 Agent 事件流之间的翻译由 recorder 完成。`InvocationRecorder` 的类注释是「单次执行的有序接收与已确认检查点；失败时保留缓冲」。它是 `AgentEvent` 流与 `ThreadJournal` 之间的翻译层：实时事件（见第 5 章）不等于已持久记录，recorder 把它们按序接收进 `pending` 列表，维护 `durableSeq`（已落盘序号），确认后才批量 `commit` 到日志。每条 `JournalEvent` 的关键字段 `seq` 是会话内从 1 起递增的持久序号，排序与续读都用它；`eventId` 只用于消费端去重，`occurredAt` 只用于展示。文档明确「排序仍使用 seq」。recorder 还持有写者租约并跑心跳续租（默认租约 2 分钟），把「执行活着」这一事实持续写进日志头。

对上层应用最有用的一条纪律来自 recorder 的构造：`InvocationRecorder.from(context)` 返回 `null` 时必须优雅跳过。不是每次执行都挂着 recorder（比如某些内部路径），业务代码从 `RuntimeContext` 取它写自定义事件（如 `acme/review_note` 这种带应用前缀的类型）时，必须把返回的 `Mono` 组合进调用链才能保证提交完成，且诊断事件用 `required=false`：标记 required 而恢复时无法识别的事件类型会**阻止整个会话恢复**，除非提前向 `JournalEventCodecRegistry` 注册校验器。

### 11.7 默认后端与导出：日志跟着工作区走，导出是 outbox 而不是订阅

recorder 把事件写进日志，末尾一个问题是日志存在哪、怎么流出去。`WorkspaceThreadJournalStore` 是 HarnessAgent 的默认日志后端，注释一句话点破设计：「默认日志存储使用工作区后端，包括其分布式 namespace 路由」。它不实现新的存储格式，`open` 直接返回 `new AtomicThreadJournal(filesystem.sessionStorage(rc), key.storagePath())`。第 12 章的文件系统体系（本机/沙箱/远端）在这里被复用为日志基础，远端模式下日志自动落入共享 namespace 的会话分区，多副本连同一份存储即可共享会话；本机 POSIX 与 Windows 则分别用原子替换临时文件与 SQLite 事务保证同样的语义。`InMemoryThreadJournalStore` 是它的最简对照：一个 `ConcurrentHashMap<ThreadKey, AtomicJournalStorage>` 加内存版 CAS，明确标注「供测试与非持久嵌入式应用」，同一条 `AtomicThreadJournal` 逻辑跑在不同存储介质上。

`JournalExporter` 则演示了「导出」的正确形态：类注释是「持久 outbox 游标；丢失的 ACK 会重投同一条不可变事件，绝不重新执行」。`drain()` 从 `exportCursor(sink.name())` 起读 `scan` 到 `head().seq()`，逐条 `sink.accept` 后用 CAS（expected=cursor）推进游标。sink 返回即视为目标已持久接收，失败重投由调用方按 `eventId` 去重，`sink.name()` 必须跨部署稳定。框架靠它保存每个导出目标的进度。注意它只读历史、不重跑 Agent：这与 `SessionTurnGate` 一样是「显式接线才生效」的机制，不给自动推送。

怎么验证：起一个内存日志后端的 Agent 跑一轮带工具调用的执行，`session.log().head().seq()` 与 `scan(0, through)` 打出的事件序号应连续且从 1 开始；再实现一个记账 sink 跑两次 `drain()`，第 2 次应零投递（游标已推进），人为让 sink 首次抛异常再重试，则同一 `eventId` 会重复到达。三种现象分别验证线性历史、游标语义与 outbox 重投。

### 11.8 给架构师的三个提醒

机制走完了，收拢成部署角度的几条提醒。它们是本章结论在架构决策上的投影：

1. `HarnessAgent` 是装饰器**非子类**：按继承关系扫描会漏掉它的实现。
2. 跨节点闸门**由你实现**：beta2 只交付 `LocalSessionTurnGate`，降级还是 fail-fast 是你的决策；若选择静默降级，必须自建指标观测，不能等异常。
3. 不经 `HarnessGateway` 的自建入口，必须自行接线第2级闸门并设 `conflictPolicy=FAIL`。

### 11.9 你该怎么用

提醒是防坑，这一节是正向的接线清单。多实例部署时：① 自己实现 `SessionTurnGate`（跨节点锁 / fencing / 租约）并通过 `DistributedStore.sessionTurnGate()` 装配，确保流量经 `HarnessGateway` 入站；② 让 `conflictPolicy=FAIL` 与版本化后端**成对出现**（呼应第 20 章）；③ 给自建闸门加指标。它是否降级、抢锁失败多少次，框架不代劳。

**本章出现的类型**（完整类索引见附录）：`AgentState`（单 agent 运行时状态）、`AgentStateStore`（CAS SPI）、`ConflictPolicy`、`SessionTurnGate` / `LocalSessionTurnGate`（跨节点实现由应用提供）、`DistributedStore`、`Task` / `TaskContextState`（任务聚合与串行化）。

---

### 本章关键类型速查

| 类型 | 职责 |
|---|---|
| `ThreadJournal` | 追加式会话日志 SPI：acquire / commit / scan / sealWriter |
| `AtomicThreadJournal` | 不可变提交链 + 头指针 CAS 与写者 fencing 的参考实现 |
| `InvocationRecorder` | 单次执行的有序接收 + 已确认检查点，确认后批量提交，失败保留缓冲 |
| `ThreadRecovery` | 显式协调恢复：绝不自动重放不确定副作用 |
| `ThreadCheckpoints` | 离线条带 / 导出 / 分叉 |
| `JournalExporter` | 持久 outbox 导出：游标 CAS 推进、按 eventId 重投 |
| `WorkspaceThreadJournalStore` | 默认日志后端：复用工作区文件系统的会话存储能力 |
| `SessionTurnGate` | 跨节点 turn 锁 SPI：acquire / isRunning，显式接线才生效；beta2 只有进程内内置实现 |
| `LocalSessionTurnGate` | 仅有的内置实现：公平信号量，阻塞等待不抛异常 |
| `DistributedStore` | 装配层：stateStore/baseStore 必填，sessionTurnGate 默认 null |
| `PeriodicGate` | 周期性后台工作节流：本地 CAS 或分布式 CAS |
| `StoreBackedPeriodicGate` | 基于 putIfVersion 的分布式节流实现 |

### 本章小结

本章标题就是结论：默认配置下跨实例并不安全。要带走的三件事：快照与日志是两套机制；两级闸门少一级就裸奔；会话恢复绝不自动重放不确定副作用（工具已发的邮件不会重发）。这些结论直接决定第 20 章怎么选状态后端。

## 第 12 章 沙箱与文件系统：stop 只落快照，shutdown 才销毁

> **本章目标**：掌握沙箱生命周期与所有权语义：stop 只落快照、shutdown 才销毁；能按隔离需求选后端并正确处理异常体系。

### 本章心智模型：防爆实验室

Agent 写的代码在**防爆实验室**里跑，炸了也不影响主机。实验室有四家供应商：Kubernetes 是自建大型厂房（高度自主可控，仅支持原生文件传输），Docker 是本地车间，E2B / Daytona 是外部代工车间（开箱即用，文件走降级通道）。
最要紧的所有权语义：**stop 只落快照**。实验台上东西拍张照存起来，实验台还在；**shutdown 才销毁**。实验台整个拆掉。混淆两者会导致「以为停了其实容器还挂着」或者「以为还能续跑其实状态没了」。沙箱状态可序列化，靠快照在下次 start 时还原。
**怎么验证**：对一个跑完的会话先 stop 再查容器列表（还在），再 shutdown 后查（没了）。一步见效地建立直觉。

> 读完本章你能回答：stop 和 shutdown 混用会出什么祸？为什么同一个 isolation key 复用的是同一个沙箱？以及文件系统抽象到底替你挡了什么。

### 本章路线

| 小节 | 讲什么 | 回答什么问题 |
|---|---|---|
| 12.1 | Sandbox / Filesystem / Workspace / Artifact 四个核心概念 | 这套体系里各角色各管什么，哪里容易出事 |
| 12.2 | 生命周期与所有权：stop / shutdown / close | stop 和 shutdown 混用会出什么祸 |
| 12.3 | IsolationScope 的「复用」语义 | 为什么同一个 isolation key 复用的是同一个沙箱 |
| 12.4 | SandboxManager 的取用与释放路径 | 纪律在源码里靠什么强制执行 |
| 12.5 | 五个后端与基类、模块归属 | 有哪些后端可选，各住在哪个模块 |
| 12.6 | 镜像契约与文件传输 | 镜像里必须带哪些工具，字节怎么出容器 |
| 12.7 | 本机模式的路径三态与双层 overlay | LocalFsMode 三态各放行什么，写入落到哪层 |
| 12.8 | 文件系统支撑面与异常体系 | 文件读写、异步工具、异常排查各靠什么 |
| 12.9 | 实践守则 | 你该怎么用 |

### 12.1 沙箱是一间防爆实验室，但所有权归谁很关键

`Sandbox` 让 Agent 写的代码在隔离环境里跑，炸了不影响主机；`AbstractFilesystem` 把文件读写限定在授权范围；`Workspace` 是每任务一块独立台面；`Artifact` 是报告、图表这类"交付成果"的专门通道。这些概念都好懂，真正容易出事的是所有权。下一节展开。

### 12.2 stop 与 shutdown 不是一回事（本章主干 / 反直觉）

概念立起来了，先看最容易出事的那条线：生命周期。`Sandbox` 接口的注释把生命周期写得很清楚：经 `SandboxClient.create(...)` / `resume(...)` 取得实例 → `start()` 初始化或恢复工作区 → `exec(...)`、`persistWorkspace()` / `hydrateWorkspace()` 做归档 → `stop()` 持久化快照 → `shutdown()` 销毁后端资源（临时目录、容器）→ 或 `close()` 一次做完两者。

区别全在**所有权**：`stop()` 只落快照，对框架自管与用户自管的沙箱都安全；`shutdown()` 会真正销毁资源，**只允许在框架自管的实例上调用**。两者混用最典型的后果，是外部沙箱被误销毁，或者快照根本没落，这比"调不通"危险得多，因为它看起来一切正常，直到某次恢复拿不到工作区。

调用窗口由 `SandboxExecutionGuard` 与幂等的 `SandboxLease` 收敛，`SandboxIsolationKey` 决定复用粒度（同一 key 的调用共享一个沙箱实例）；启动分支由 `SandboxState.workspaceRootReady` 决定：根目录已就绪走恢复，否则走初始化。其中「复用」两个字最容易被读歪，下一节专门澄清。

### 12.3 IsolationScope 的真相：共享是「顺序复用」，不是「实时共享」

上一节说 `SandboxIsolationKey` 决定复用粒度，那"复用"到底是什么意思？`IsolationScope` 的源码注释把话说得很直白：对沙箱模式，scope 决定的是**持久化和加载沙箱状态时用哪个 key**，解析到同一个 key 的调用"sequentially reuse the same sandbox"。每个调用各自把上一份持久化状态 resume 起来跑。并发时会发生什么？注释同样写明：并发调用**各自启动独立容器**，在调用结束时收敛到"末尾落盘的快照"。

也就是说，`USER` / `AGENT` / `GLOBAL` 这些跨调用共享的 scope，共享的是**状态槽位**而不是**容器实例**。如果你需要的是"同一时刻只有一个执行体在用这个槽位"，得另外配 `SandboxExecutionGuard`。`SandboxFilesystemSpec.executionGuard(...)` 的 javadoc 明确说它只在 `AGENT` 与 `GLOBAL` scope 下有意义，为 `null`（默认）时保持无锁行为。`SESSION` 天然并发安全，因为每个 sessionId 一个槽位。

为什么收敛到快照而不是实时共享一个容器？容器是长生命周期有状态资源，实时共享需要会话亲和与调用串行化，还把一个容器的故障变成所有共享调用的共同故障域；快照收敛让每次调用拿独立容器（并发安全、故障隔离），代价是并发调用的改动只有末尾落盘者存活。理解了这个取舍，才明白 `SandboxExecutionGuard` 的定位。它是把串行化加回来的旋钮。

**怎么验证**：两个线程用同一个 `userId` 并发 `call()`，期间查容器列表会看到两个容器；两次调用都结束后，读快照。只有后落盘的那份存活。

### 12.4 SandboxManager 的四级取用优先级：自管沙箱不落快照也不销毁

复用语义清楚了，再看这些语义在框架里的真正执行点。`SandboxManager.acquire` 的 javadoc 给出完整的优先级链：`externalSandbox`（用户自管实例）＞ `externalSandboxState`（用户自管状态）＞ 持久化的 `SandboxState`（resume）＞ `create`（全新创建）。源码注释还有一个容易被忽略的兜底细节：当存在持久化状态但 resume 失败时，fresh-create 回退会**携带原快照 id**，让工作区从上一个归档恢复，而不是静默重置。

释放路径则是 stop/shutdown 语义的真正执行点：release 时先 `stop()` 落快照、再 `shutdown()` 销毁。**但仅限自管沙箱**。源码里对非自管结果直接提前返回，注释写明原因是调用方依赖沙箱跨多次 acquire/release 存活（例如一个按用户复用容器的注册表）。这正是 12.2 那三条纪律在源码里的落点：纪律不是约定俗成，而是 `isSelfManaged()` 这一个布尔分支。另外注意优先级 1、2（用户自管）会**绕过执行守卫**。守卫是框架替自管沙箱加的，你既然自己管，框架就不再插手。

### 12.5 五个后端，一个基类，各自住在哪个模块（本章主干之一）

生命周期与守卫都讲完了，接下来看后端选型。先数清楚有哪些可选。按 `implements Sandbox` / `extends AbstractBaseSandbox` 的真实类型，当前实现共 5 个：`DockerSandbox`（harness 内置本地）、`AgentRunSandbox` / `DaytonaSandbox` / `E2bSandbox` / `KubernetesSandbox`（sandbox 扩展四选一，按你用的平台）。`AbstractBaseSandbox` 是共用抽象基类，**不是可选后端**；`SandboxClient` 按后端提供 `create(...)` / `resume(...)`。

> 早期稿件曾列过一个叫 `AgentSandbox` 的后端，2.x 源码里已不存在。选型以你手上那份源码的实现清单为准，别沿用旧表，这条"旧表作废"的教训，本身就是沙箱这章最该记住的事。

后端数量对上了，还要把**每个后端住在哪个模块**写实，否则按错误坐标找类会扑空：

- `DockerSandbox` 在 harness 内置的 sandbox 实现包里，配套 `DockerFilesystemSpec` 也定义在 harness 内（`DockerFilesystemSpec extends SandboxFilesystemSpec`，内部持有一个 `DockerSandboxClientOptions`）。
- `AgentRunSandbox` / `DaytonaSandbox` / `E2bSandbox` / `KubernetesSandbox` 各自住在 sandbox 扩展模块里，配套的 `AgentRunFilesystemSpec` / `DaytonaFilesystemSpec` / `E2bFilesystemSpec` / `KubernetesFilesystemSpec` 同样在扩展模块中，不在 harness 主件里。

所有 `SandboxFilesystemSpec` 子类通过四个受保护抽象方法（`createClient()` / `clientOptions()` / `snapshotSpec()` / `workspaceSpec()`）向基类交付配置，基类的 `toSandboxContext(...)` 负责把它们装配成 `SandboxContext`。**怎么验证**：按文件名搜一遍 FilesystemSpec，harness 里只会出现 `LocalFilesystemSpec` / `RemoteFilesystemSpec` / `SandboxFilesystemSpec`，其余四个沙箱 spec 全在扩展模块。模块边界本身就是选型决策的一部分（用扩展后端要多带一个依赖）。

### 12.6 镜像契约本身就是沙箱接口的一部分

后端选定了，容器里的镜像也得满足契约。官方沙箱文档把一条源码事实讲得很透：`Sandbox` 的主数据面入口只有 `exec(RuntimeContext, String command, Integer timeoutSeconds)`（加上 `persistWorkspace`、`hydrateWorkspace` 与生命周期方法，就这么多）。`read_file` / `grep_files` 这类文件工具的语义全靠在沙箱内执行 POSIX shell 实现。所以镜像必须带 `sh`、`grep`、`tar`、`base64`、`python3`、GNU `stat`，缺一样工具就以"难以排查的方式"失败。文档给的自检命令值得抄进运维手册。

字节搬运走的是可选接口：后端实现 `SandboxFileTransfer` 才有原生 upload/download（当前只有 Kubernetes 后端实现了它，这与心智模型一节一致）；没实现的走 base64-over-exec 降级通道，受单命令行参数大小限制。从模型一侧看，这套传输全然不可见。`FilesystemTool` 不暴露任何传输工具，沙箱产物出容器的正门是 `deliver_artifact` 工具，且只有配置了 `ArtifactDeliveryTarget` 才会注册。这里与文档有一处措辞需要较真：filesystem 文档把 `OssSnapshotSpec` 描述为"阿里云 OSS"，sandbox 文档说"OSS / S3 兼容存储"。类本身在独立的对象存储扩展模块里，以扩展模块实际支持的端点为准。

### 12.7 本机模式的路径三态与双层 overlay

沙箱之外还有本机模式，它的路径规则值得单独看清。`LocalFsMode` 只有三个值，源码注释把语义写得很准：`SANDBOXED` 把所有路径锚死在文件系统根、拒绝 `..` 与越界绝对路径；`ROOTED`（默认）只放行落在 `PathPolicy` 允许根（project + workspace + additionalRoots）之下的绝对路径，风格类似"项目目录 + 额外目录"白名单；`UNRESTRICTED` 原样透传，注释明说是给测试与工具的逃生口。默认值不是拍脑袋：`LocalFilesystemSpec` 里 `mode = LocalFsMode.ROOTED` 是字面默认。

本机模式的读写其实是双层 overlay：`LocalFilesystemSpec.build()` 在开启 `projectWritable(true)` 时会额外构造一个根在 project 的 `LocalFilesystem`，与根在 workspace 的读写层组成 `OverlayFilesystem`。读先 workspace 后 project，写默认落 workspace。`projectWritable` 的价值在于：默认配置下 agent 生成的代码全部写进工作区目录，对"写代码"型 agent 这是反直觉的；开启后非元数据路径的写入路由到项目目录，读取行为不变。

### 12.8 文件系统与异常体系

无论沙箱还是本机模式，文件读写都收拢在同一个支撑面上。`AbstractFilesystem` 支撑工作区读写、异步工具登记（`AsyncToolRegistry` 把记录持久化到 `{registryRoot}/async-tools/{sessionId}/{recordId}.json`）、消息总线（`WorkspaceMessageBus` 把队列/日志 JSON 落盘）。生命周期本身由 `SandboxLifecycleMiddleware` 的 acquire/release 回调承载，走 `HarnessAgent.close()`，**不 emit 额外事件**。

异常体系按阶段拆开，`SandboxException` 下有配置、运行时、工作区启动/停止、执行、执行超时、快照等子类。排查时先看具体子类，别笼统 catch 一个 `Exception` 就把沙箱问题吞掉。

### 12.9 你该怎么用

机制到此讲完，落到日常使用的几条守则：

- 停沙箱用 `stop()`，销毁才用 `shutdown()`；除非你确定是框架自管实例，否则别碰 `shutdown()`。
- 要复用同一沙箱：保持 `SandboxIsolationKey` 相同，而不是各请求各起一个。
- 文件落盘都走 `AbstractFilesystem`，别绕过它直接写宿主路径。
- 排查先按 `SandboxException` 的具体子类定位阶段。

**本章出现的类型**（完整类索引见附录）：`Sandbox` / `AbstractBaseSandbox`（基类非后端）、`SandboxClient`、`SandboxExecutionGuard`、`SandboxLease`、`SandboxIsolationKey`、`SandboxManager`、`AbstractFilesystem`、`SandboxLifecycleMiddleware`。

---

### 本章关键类型速查

| 类型 | 职责 |
|---|---|
| `Sandbox` | 沙箱契约：生命周期 + exec + 归档 |
| `AbstractBaseSandbox` | 四分支启动逻辑的公共基类 |
| `SandboxManager` | 按优先级获取 / 释放 / 持久化沙箱 |
| `SandboxClientOptions` | 后端配置基类：自实例化 client |
| `SandboxState` | 可序列化沙箱状态（Jackson 多态） |
| `SandboxLease` | 执行守卫租约：noop 即不守卫 |
| `SandboxExecutionGuard` | 同沙箱并发执行的守卫 |
| `ExecResult` | 命令执行结果：exit / out / err / truncated |
| `DockerFilesystemSpec` | harness 内置 Docker 后端的配置 spec |
| `SandboxFileTransfer` | 可选原生字节搬运接口，仅 Kubernetes 后端实现 |
| `LocalFsMode` | 本机路径三态：SANDBOXED/ROOTED(默认)/UNRESTRICTED |
| `OverlayFilesystem` | workspace 与 project 双层读写 overlay |

### 本章小结

本章的术语纪律：stop / shutdown / persist / restore 各有明确语义，混用会在生产造成状态丢失或资源泄漏。选型一句话：要自主可控与原生文件传输选 K8s，要快速接入选托管后端并接受降级通道。文件系统的路由与组合机制留给第 13 章。

## 第 13 章 工作区

> **本章目标**：理解工作区是执行边界而非配置项：布局条目、物化与投影机制；能解释为什么工作区描述必须可校验。

### 本章心智模型：专属实验台与文件柜

**Workspace 是研究员的专属实验台**：每个任务一块独立台面，互不干扰。**Filesystem 是实验室的文件柜**：读写限定在授权范围内，不能翻别人的柜子。**Artifact 是交付的成果**：报告、图表、生成的文件，走专门通道管理，区别于临时文件。
工作区的关键在于它是**描述出来的**：一张布局清单（根目录、条目、环境变量）先声明，再由物化器真实创建。git 仓库、bind mount、主机到沙箱的文件投影都是清单上的条目。描述先行的意义是可校验：条目类型不对、路径越界，在物化前就能拦下。
**怎么验证**：改坏一个布局条目（比如指向工作区根之外的路径），观察是启动失败还是静默忽略。正确行为是显式失败。

工作区最容易被理解成"配置里的一串路径"，但它真正决定的是**任务的执行边界**。两个会话一旦共享同一份文件视图，工具副作用就会互相污染。这正是任务隔离的物理基础，13.1 起展开。

把工作区想成实验员的专属实验台：每块台面（`Workspace`）按任务/会话一块、视图互不干扰；台面长什么样（根目录、条目、环境变量）由一份布局声明给出，物化器负责真实创建，而不是把文件一个个硬塞进去。声明的具体形态与物化过程在 13.3 展开。

### 本章路线

| 小节 | 讲什么 | 回答什么问题 |
|---|---|---|
| 13.1 | 工作区概念与执行边界 | 为什么工作区不是配置项，而是按任务创建的运行时边界 |
| 13.2 | 控制面任务的工作区声明 | `workspace-definition-v1` 能力怎么配、`workspaceRoot` 从哪来 |
| 13.3 | 布局声明与物化 | 工作区怎样被「描述」出来、由谁落到文件系统 |
| 13.4 | 两层读的执行点：readWithOverride | 关键文件怎么读、为什么读有兜底而写没有 |
| 13.5 | 运行时数据的路径解析 | 隔离前缀怎么生成、选 GLOBAL 要付出什么代价 |
| 13.6 | 工作区投影条目 | 宿主静态资产怎样进入沙箱 |
| 13.7 | CompositeFilesystem 的路由规则 | 按前缀路由到 KV 是怎么实现的 |

### 13.1 工作区概念

工作区（Workspace）是 Agent 执行时的文件与资源根目录。它决定的不是「文件放哪」，而是**一次任务能看见、能修改的范围**：工具读写、异步工具登记、消息总线落盘都挂在这个根上（见第 12 章）。因此工作区隔离天然就是任务隔离，多租户与并发场景里它比一个路径参数重要得多。

框架用工厂而不是固定实例来表达这件事：`WorkspaceAgentFactory`（配合 `workspaceFactory`）支持为每个任务/会话动态构造一个带独立工作区的 Agent。也就是说，工作区是在**运行时按任务创建**的，不是应用启动时一次性配好的全局目录。一旦把它当成全局配置，两个会话就会共享同一份文件系统视图，工具副作用互相污染。

### 13.2 控制面任务的工作区

有了「按任务创建」的机制，控制面任务场景里的接入点就很具体了：能力通过 `HarnessAgentTaskStarter.withWorkspaceFactory(new HarnessWorkspaceAgentFactory(workspaceRoot, builderSupplier))` 声明为 `workspace-definition-v1`。`workspaceRoot` 由上层经配置指定；未配置时回落到框架/运行时的临时目录根，生产环境不该依赖这个回落值，显式指定并纳入容量与清理策略才可控。

### 13.3 布局声明与物化：工作区是怎样被「描述」出来的

声明了工厂之后，每个任务拿到的工作区长什么样，由一份布局描述决定。工作区不是一串路径字符串，而是一份布局声明：`WorkspaceSpec` 描述工作区根、条目与环境，`WorkspaceEntry` 是布局条目。条目类型覆盖从内容直接创建的 File / Dir、从本机映射的 LocalFile / LocalDir、GitRepo、BindMount 与 Projection，「把一份代码仓库放进沙箱」和「把某个宿主目录挂进去」是两种不同条目，不能互相替代。

`WorkspaceSpecApplier` / `WorkspaceProjectionApplier` 把声明落到实际文件系统；`WorkspaceArchiveExtractor` 在解包时做路径安全校验（防 Zip Slip）。这一层是安全边界而非便利工具：归档来自外部输入时，未校验的条目名可能写出工作区根。`SessionSandboxStateStore` 则把状态挂到 `AgentStateStore` 上持久化，跨实例恢复时才能拿到同一份工作区状态。

> 读源码时的一个现实：core 中与工作区相关的包仍有占位性质，真正可用的能力在 harness 的沙箱/工作区实现里。若遇到某个抽象类型只有 `package-info`，不是漏看了模块，按已实现的具体类型往下追。

本章出现的类型：`WorkspaceSpec`（工作区根 / entries / environment）、`WorkspaceEntry`（布局条目基类，ephemeral）、`WorkspaceSpecApplier`（物化 entries，全量 / 仅 ephemeral）、`WorkspaceArchiveExtractor`（防 Zip Slip 的 tar 解压）、`WorkspaceAgentFactory`（按 definition 造 agent）、`SandboxState`（可序列化沙箱状态）。完整类索引见附录。

### 13.4 两层读的执行点：WorkspaceManager.readWithOverride

布局落定之后，运行期间对关键文件的读取有一套自己的规则。本章教程层讲了"两层读"的架构（filesystem-first + 本地兜底），它的实现收敛在 `WorkspaceManager` 的一个私有方法里：`readWithOverride(RuntimeContext rc, String relativePath)` 先 `readTextThroughFilesystem` 走配置的 `AbstractFilesystem`，内容非空就用它；否则回落本地磁盘。`readAgentsMd` / `readMemoryMd` / `readKnowledgeMd` 这些公开读取全部委托给它。也就是说"两层兜底"不是某种可选开关，而是所有进 prompt 的关键文件的**单一读取路径**。

不对称性是这套设计的要害：读有兜底，**写永远走第 1 层**（filesystem 后端），从不直接落本地盘。所以共享存储模式下，本地 `AGENTS.md` 模板会被远端覆盖层挡住（管理台改过一次之后），而本地修改 `AGENTS.md` 想同步给其他副本是做不到的。写入被 filesystem 后端接管了。这条不对称在排障时极其有用："我明明改了文件为什么不生效"几乎都是读到了覆盖层的答案。

为什么读可以兜底、写绝不兜底？共享存储模式下本地盘只是缓存的视图：读兜底最多读到旧内容，可容忍；写若也落本地盘就制造了分叉副本。其他副本永远看不见这次写入，工作区作为单一真源的约束被破坏。读是性能优化，写是正确性约束，两层待遇不同是必然。

### 13.5 运行时数据的路径解析：resolveRuntimeDataPath + NamespaceFactory

读取之外，运行时数据落在工作区的哪个位置由另一条路径决定。`WorkspaceManager.resolveRuntimeDataPath(RuntimeContext, String relativePath)` 是运行时数据（sessions / tasks / memory）落点的单一入口。它问 `NamespaceFactory` 当前上下文该加什么前缀；工厂为 `null` 时直接 `workspace.resolve(relativePath)`，即单租户默认。

前缀怎么来的在 `IsolationScope.toNamespaceFactory()` 的 switch 里一目了然：`USER` 先取 `userId`，为空白则降级取 `sessionId`，都没有就空前缀；`SESSION` 只取 `sessionId`；`AGENT` / `GLOBAL` 直接返回空前缀。不降级也不加前缀（workspace 本来就是按 agent 分的）。这里有个教程层没明说的推论：`AGENT` / `GLOBAL` 之下，**本机模式的路径前缀隔离彻底失效**，运行时数据直接落在工作区根的 agents 目录下，多用户靠的是沙箱 slot 或 KV 命名空间那一层。选 `GLOBAL` 前要明白自己在放弃什么。

### 13.6 工作区投影是补出来的一个布局条目：__workspace_projection__

投影是布局条目家族里最特别的一个。教程层说"投影（projection）把宿主静态资产注入沙箱"，实现比想象的更朴素：`SandboxFilesystemSpec.buildWorkspaceSpecWithProjection` 在构建 `WorkspaceSpec` 时，**动态往 entries 里塞了一个名为 `__workspace_projection__` 的 `WorkspaceProjectionEntry`**，sourceRoot 是宿主工作区绝对路径，includeRoots 默认是 `AGENTS.md`、`skills`、`subagents`、`knowledge`、`.skills-cache` 五项（`DEFAULT_WORKSPACE_PROJECTION_ROOTS` 常量）。也就是说，投影不是沙箱启动时的特殊通道，而是一次普通的布局物化。`WorkspaceSpecApplier` / `WorkspaceProjectionApplier` 处理它和其他条目走同一套机制，只是这个条目由框架自动生成。

三个可配项也在此收口：`workspaceProjectionEnabled(false)` 直接跳过注入；`workspaceProjectionRoots(...)` 换掉 includeRoots（传 `null` 回落默认五项）；宿主根为 `null` 时同样跳过。这解释了为什么 projection 与第 12 章的 `BindMountEntry` 不是一回事。bind mount 是把宿主目录持续挂进容器（仅 Docker 支持），projection 是物化时刻的一次内容拷贝，按内容哈希增量，改动不反向同步回宿主。默认选 projection 的理由也在此：bind mount 仅 Docker 支持，projection 走普通布局物化后端无关。所有沙箱后端都能用同一套机制，这正是框架把它做成普通布局条目的动机。

### 13.7 CompositeFilesystem 的路由规则：最长前缀胜出，未命中落默认

有了布局与投影，还要回答"某条路径到底由哪个后端处理"。共享存储模式的"按路径前缀路由到 KV"不是散落的 if-else，而是一个通用组合器：`CompositeFilesystem` 构造时把路由按**前缀长度降序**排序，查找时从最长前缀开始匹配，未命中走 default backend。`/skills/` 命中 KV 而 `/AGENTS.md` 命中单文件路由这类情况，靠的就是长度排序天然给出最具体匹配。

两个实现细节值得记：其一，路由前缀允许不以 `/` 结尾的**精确文件路由**（如整个 `AGENTS.md` 一个键），此时路径重映射要防止拼出 `AGENTS.md/AGENTS.md` 这类畸形路径。源码里 `prependRoute` 专门处理了这个分支。其二，`grep` / `glob` / `ls` 都要把前缀从后端路径上剥掉、结果再加回来（`remapFileInfo` / `remapGrepMatch`），这层 remap 是 `CompositeFilesystem` 大部分代码的用途：agent 看到的始终是统一的工作区相对路径，后端键空间差异被组合器吃掉。这也正是官方 filesystem 文档说"其余不在路由表的路径落到本地 LocalFilesystem（无 shell）"的机制出处。

---

### 本章关键类型速查

| 类型 | 职责 |
|---|---|
| `WorkspaceSpec` | 工作区根 / entries / environment 的声明 |
| `WorkspaceEntry` | 布局条目基类：git / bind mount / 投影 |
| `WorkspaceSpecApplier` | 把条目物化成真实文件系统 |
| `WorkspaceArchiveExtractor` | 防 Zip Slip 的 tar 解压 |
| `AbstractFilesystem` | 文件系统抽象：错误返回结果不抛异常 |
| `CompositeFilesystem` | 按最长前缀路由的组合文件系统 |
| `BakedContextFilesystem` | 固定上下文的带外工作区视图 |
| `NamespaceFactory` | 按 IsolationScope 生成运行时数据路径前缀的工厂 |
| `WorkspaceProjectionEntry` | 宿主静态资产注入沙箱的布局条目（__workspace_projection__） |
| `BindMountEntry` | 宿主目录持续挂载条目（仅 Docker） |

### 本章小结

本章篇幅不长，却是第 3 篇里最容易被低估的：工作区不是「给个路径」，而是「声明 + 物化 + 校验」的执行边界。第 14 章的子代理工作区隔离（ISOLATED / SHARED）直接建立在本章之上。

## 第 14 章 子代理与任务

> **本章目标**：分清本地子代理与远程子代理两条路径，掌握后台任务的持久化与回灌机制。

### 本章心智模型：项目经理带团队

**SubAgent 是项目经理派出的组员**：大任务拆给组员各自去办，办完把结果汇回来。是「委派」而非并发黑魔法，每个组员有独立会话隔离。**Team 是项目组**：多个组员按协作模式一起干活，任务板与信箱是他们的协作工具。
本地与远程子代理**不是一回事**：本地走进程内工厂，远程走传输抽象（Agent Protocol），事件要经过稳定线格式编解码。远程 HITL 有个默认策略要记住：确认请求无法转发时按 `RemoteAskPolicy` 处置（DENY 或 PROPAGATE），不会悬空。
后台任务是**持久化的真源**：任务记录落工作区 JSON，父 Agent 用回灌投影拿终态。不是内存里飘飘忽忽的 future。
**怎么验证**：派一个远程子代理并故意断网，观察任务状态与重连行为。能说清状态停在哪个环节，本章才算过关。

子代理是 Agent 派出去干活的组员，但它不是"多 Agent 自动并行变快"那么简单。最容易栽的坑是：把本地动态子代理和远程子代理（`RemoteSubagentStub` / A2A）当成同一种东西处理，结果发现远程那条链路"莫名没有追踪、没有工具治理"。根子在它们走的代码路径不同，本地子代理活在框架中间件体系里，远程桩不覆写 `callInternal`，一个中间件都不走。

把子代理想成一位项目经理最顺：`SubAgent` 是派出去的组员，主 Agent 拆任务、组员各自跑、结果汇总回来；`Team` 是项目组，并行与否取决于协作模式，不是自动获得；`ToolGroup` 是工具收纳盒，按组授权、不给每个组员全套工具，符合最小权限；`SubagentEventBus` 是工作日志广播，子代理事件经它回传父流通道。

### 本章路线

| 小节 | 讲什么 | 回答什么问题 |
|---|---|---|
| 14.1 | 子代理的两条路径：本地工厂与远程桩 | 本地与远程为什么不是一回事，横切能力差在哪 |
| 14.2 | 控制面任务的执行链 | dispatch 下来之后任务怎么被接住、跑起来 |
| 14.3 | 项目进度 · 阶段 ③ | 本阶段动手必须做对哪四件事 |
| 14.4 | 同步超时的两种命运 | 超时到了，任务 promote 还是中断 |
| 14.5 | 后台任务的持久化真源与跨节点语义 | 任务记录落在哪，跨节点怎么读、怎么取消 |
| 14.6 | expose_to_user 的四层优先级与 SubagentExposedEvent | 子代理怎么变成用户可寻址入口 |
| 14.7 | 远程流的详细度档位与 HITL 默认拒绝 | 远程事件过多少、确认请求怎么处置 |

### 14.1 子代理：本地工厂与远程桩两条路径

心智模型先把两条路径摆上台面，本节展开它们在框架里的具体形态。框架支持在一个 Agent 内动态派生子代理（`DynamicSubagentsMiddleware` / `SubagentsMiddleware` / `TeamsMiddleware` 中间件），子代理事件经 `SubagentEventBus` 回传父流通道（该接口未废弃）。这条路径上，子代理仍然活在框架的中间件体系里，追踪、压缩、技能注入等横切能力按常规生效。

但远程子代理不同：`RemoteSubagentStub` 不覆写 `callInternal`，因此**一个中间件都不走**（与第 3 章的 `A2aAgent` 同理）。如果你在上层做统一事件解析或横切增强，把两类子代理当成同一种东西处理，就会发现远程那条链路「莫名没有追踪」「莫名没有工具治理」。正确做法是在入口处按类型分流，远程侧自行补齐所需的横切语义。

本地与远程的差异可以压成一张对照表：

| 对比项 | 本地动态子代理 | 远程桩 / A2A |
|---|---|---|
| 派生方式 | `DynamicSubagentsMiddleware` / `SubagentsMiddleware` / `TeamsMiddleware` 中间件 | `RemoteSubagentStub`、协议客户端 |
| 中间件链 | 走 | 不走（不覆写 `callInternal`） |
| 事件回传 | `SubagentEventBus` 回传父流 | 按协议事件解析，需单独处理 |
| 故障模式 | 进程内失败 | 跨进程/网络：超时、断连、降级 |

### 14.2 任务执行（控制面接活）

子代理派出去之后，控制面这条主线怎么把任务接住、跑起来，是另一条要单独走一遍的链路。控制面 dispatch 下推执行尝试命令后，框架经 `SessionBridge.onExecutionAttempt` → adapter `handleAgentTask(AgentTaskAssignment)` → `HarnessAgentTaskStarter` 完整实现：taskContext/ack/ensureRunning/跑 Agent/finish-fail/attempt 心跳/attemptId:generation 去重。

- 工作区定义 dispatch：经 `withWorkspaceFactory` 声明 `workspace-definition-v1` 能力。
- instanceKey：由框架 `HttpSelfRegistration` 内部维护（2.1.0 下 `generation>1` 拒绝启动仍受框架限制，上层产品无法注入）。
- correlationId：运行期 `RuntimeContext` 由 `HarnessAgentTaskStarter` 自建，上层无法注入（需框架暴露上下文注入点）。

这里有两个上层不可注入的字段值得记住：`instanceKey` 由框架 `HttpSelfRegistration` 内部维护，运行期 `correlationId` 由 `HarnessAgentTaskStarter` 自建。若要把任务与自己的链路 ID 对应起来，得从框架暴露的上下文里取值，而不是试图塞进去。

### 14.3 项目进度 · 阶段 ③

概念铺完，先核对这一阶段必须做对的四件事。

- [ ] 挂一个 `@Component MiddlewareBase` 做审计，确认它对不同入口都生效。
- [ ] 换成支持版本化的状态后端并设 `conflictPolicy=FAIL`，用两次并发调用验证冲突被拦下而不是静默覆盖。
- [ ] 装配 `SessionTurnGate`，说清它与 `callGates` 各自负责哪一级。
- [ ] 给助手接一个工作区，确认两个会话不共享同一份文件视图。

这是全书第1个「正确性门槛」：这四项里任一没做对，第4篇接上入口后问题只会被放大。

### 14.4 同步超时的两种命运：promote 与中断

进入第 4 篇后回到子代理本身：同步等待的超时到了，任务走向何方取决于谁设置的超时。`agent_spawn` 的 `timeout_seconds` 决定同步还是后台，但教程层没讲两条路径的**不对称**：LLM 自己传的超时到了，任务 promote 成后台（`timeout_promoted` + `task_id`），子代理继续跑；而应用侧用 `AgentSpawnTool.CTX_FORCE_SYNC` 强制同步时，超时语义截然不同。返回 `timeout` 并**中断子代理**，不会 promote。`AgentSpawnTool` 源码里这三个常量都是普通字符串 key：`CTX_FORCE_SYNC = "agentscope.subagent.force_sync"`、`CTX_FORCE_SYNC_TIMEOUT_SECONDS = "agentscope.subagent.force_sync_timeout_seconds"`、`CTX_EXPOSE_TO_USER = "agentscope.subagent.expose_to_user"`，通过 `RuntimeContext` 传递。

强制同步对 LLM 参数的覆盖规则也值得背下来：设了 `CTX_FORCE_SYNC_TIMEOUT_SECONDS` 就**整体覆盖** `timeout_seconds`（非法值回退 30s，上限 600s）；没设时，LLM 传 `0`（后台意图）会被改写成默认同步超时。即应用说了"这一轮必须同步"，LLM 的异步倾向就被压制。这两个开关是应用侧收编 LLM 行为决策的少数几个官方后门，生产上"编排脚本必须等结果"的场景应该用它而不是靠 prompt 祈祷。

两条路径为什么相反？关键在"结果还要不要"的决定权在谁手里：LLM 传的超时只是它自己的等待耐心，任务有价值、工作已经开始，promote 保护它跑完；`CTX_FORCE_SYNC` 是应用宣告"本轮必须出结果"，后台结果对应用没有意义，中断是诚实的失败。谁的声明代表业务意图，框架就听谁的。应用 > LLM。

### 14.5 后台任务的持久化真源与跨节点语义

同步路径讲完，后台任务落在何处、跨节点怎么读，是它的另一半。`WorkspaceTaskRepository` 的类注释把存储布局写死：`agents/<parentAgentId>/tasks/<sessionId>.json`，一个 `taskId → TaskRecord` 的 JSON map。三个由此而来的语义：共享存储模式下这条路径自动路由到 KV，任意节点都能读到任务状态；任务执行**粘在创建节点**（进程内 future 不可迁移），但终态任意节点可读、可推送回父 agent；`task_cancel` 从任意节点调用，靠执行节点轮询取消标记中止。执行循环里反复 `readTaskRecord` 检查 `isCancelRequested()`，命中就 `markCancelled`。

还有一个教程层没提的落盘差异：沙箱模式下注入的 filesystem 是**每次调用的代理**，调用之间没有活沙箱，所以任务记录持久化在宿主工作区而不是沙箱内（源码注释原话）。这意味着"任务真源"与"沙箱工作区快照"是两套持久化域，恢复一个后台任务靠的是工作区文件系统，不是沙箱快照。`TaskRecord` 本身很薄：taskId / subAgentId / status / result 等字段，`TaskStatus` 从 `PENDING` 起步，本地索引键是 `"<sessionId>:<taskId>"` 复合键以保证同进程多会话隔离。

### 14.6 expose_to_user 的四层优先级与 SubagentExposedEvent

任务跑起来之后，暴露给用户的开关同样分优先级。子代理默认对用户不可见，`expose_to_user` 打开后就变成用户可寻址入口。生效优先级在 `AgentSpawnTool` 源码注释里有完整四层（高到低）：`RuntimeContext` 的 `CTX_EXPOSE_TO_USER` 按调用覆盖 → `SubagentDeclaration.exposeToUser` 按类型策略（三态：TRUE 永远暴露、FALSE 永不暴露、null 不表态）→ LLM 工具参数 → 默认 `false`。三态设计的精妙在 FALSE：LLM 传 `expose_to_user=true` 也会被声明层否决。这是安全侧的硬开关。

事件侧，core 里 `SubagentExposedEvent extends AgentEvent`，携带 `subagentId`（句柄）/ `agentId`（类型）/ `sessionId` / `label` 四个字段。两个边界条件要记住：其一，没绑定 Channel 时 `expose_to_user=true` 被静默忽略。子代理照常工作，只是不暴露，这是"静默降级"而不是报错；其二，默认 `subagentId` 只在创建它的进程内有效，重启即失效，跨副本解析需要 `distributedStore`。

### 14.7 远程流的详细度档位与 HITL 默认拒绝

最终回到远程那条链路：事件过多少、确认请求怎么处置，各有一套默认规则。远程子代理的事件过网络，过多少由 `RemoteStreamDetail` 决定：`STATUS`（生命周期 + 工具边界 + 确认请求）⊂ `FULL`（默认，加文本/思考增量）⊂ `VERBOSE`（加块边界、工具入参与输出增量、带 token usage 的模型调用等）。源码注释说得很直白：VERBOSE 是**仅有**能完整复现本地子代理流的档位，代价是高频运行下明显更多的流量。它不做默认就是怕纯文本渲染方白付流量。配套的 `includes(required)` 用 ordinal 比较，解析未知值回落 `STATUS`，这两个实现细节说明档位契约是被显式建模的，不是注释约定。

HITL 侧，`RemoteAskPolicy` 只有两个值，javadoc 的措辞比教程层更精确：`DENY`（默认）在**父调用没有活跃事件流消费者时也会生效**。不只是显式配置才拒绝，非流式 `call()` 天然走 DENY；`PROPAGATE` 把确认请求经父的 `AgentEventEmitter` 流转发出去。默认 DENY 的理由值得点破：确认请求发到没有消费者的流等于永久悬空。任务停在 `awaitingConfirm`，没有 UI 会弹出确认，这是第 9 章"中断无 TTL"问题的重演；fail-fast 的 DENY 把最危险的故障态变成快速失败，`PROPAGATE` 的适用前提是父侧确有活跃流式消费者。等待确认期间任务保持 `RUNNING`（`awaitingConfirm=true`），所以 `wait_async_results` 这类 barrier 会一直等到 resume 进终态。把"等 barrier"和"等确认"混为一谈会导致以为任务卡死了。另外父的 DENY 权限规则随 `context.deny_rules` 一并转发给远程侧，`inheritParentPermissions(false)` 才能断开。

### 本章关键类型速查

本章关键类型的职责分工如下。`SubagentFactory`：子代理工厂：单次 spawn / session 的创建点。`SubagentDeclaration`：子代理声明：身份 / 工作区 / 能力白名单。`RemoteSubagentStub`：远程子代理占位：禁止同步调用。`RemoteEventCodec`：AgentEvent 与远程线格式的双向映射。`BackgroundTask`：后台任务句柄与状态。`TaskRecord`：后台任务的持久化真源。`TaskRepository`：按会话隔离的任务仓储。`AgentSpawnTool`：agent_spawn / agent_send / agent_list 平台工具，CTX_FORCE_SYNC 等开关的载体。`WorkspaceTaskRepository`：后台任务持久化仓库（agents/<agent>/tasks/<session>.json）。`SubagentExposedEvent`：子代理暴露给用户的事件。`RemoteStreamDetail`：远程流详细度三档：STATUS/FULL/VERBOSE。`RemoteAskPolicy`：远程 HITL 策略：DENY(默认)/PROPAGATE。`AgentSpecLoader`：从 subagents/*.md 解析子智能体声明。`DefaultAgentManager`：纯工厂 + 调用器。`SubagentSpecGenerator`：用 LLM 生成 markdown spec。`WorkspaceMode`：子代理工作区模式：ISOLATED / SHARED。`RemoteAgentEvent`：远程子 Agent 事件 DTO。

完整类索引见附录。

### 本章小结

本章把「多 Agent」落成三件具体的事：委派（本地工厂）、协作（团队任务板）、外派（远程传输）。第 3 篇到此收束：从中间件到子代理，所有机制都共享同一个主题。把横切关注收敛到框架已有扩展点上，而不是自己再造一套。

---

# 第4篇 集成 · 接得上

> **本篇定位** · 阶段 ④ 集成（第 15–19 章）
> **前置**：Agent 本身已能稳定跑多轮（第 11 章）。
> **学完你能**：选对 Web 协议、实现身份注入、把渠道与控制面接进来；指出默认配置里必须补掉的洞。
> **难度**：中。这一篇的坑大多不在 API，而在「默认安不安全」，每读一章都问一次：这个端点默认谁能调？
> **贯穿项目**：让助手能被 Web 页面与 IM 渠道调用，并接入任务下发。

## 第 15 章 Web 协议：AG-UI 与 Chat Completions

> **本章目标**：掌握 AG-UI 事件模型与 Chat Completions 的无状态语义；知道身份注入该替换哪些 Bean，以及两个默认不安全点。

### 本章心智模型：翻译官

**AG-UI 是给前端看的实时字幕组**：Agent 内部跑的是一套事件，AG-UI 把它翻译成前端组件能直接渲染的流式更新（打字机效果、工具调用可视化）。**Chat Completions 是给 OpenAI 兼容体系的万能转接头**：任何按 OpenAI API 写的前端或工具，不改代码就能把请求发到你的 Agent。
两者都只是**协议适配，不是新推理逻辑**：底层仍是同一条事件流。差异在状态语义。AG-UI 可以带会话状态（服务端记忆开启时），Chat Completions 100% 无状态，**每次请求必须自带完整历史**。
身份注入方式因此截然不同：AG-UI 有官方扩展点（请求体解析阶段注入），Chat Completions 必须替换内置 Bean 来做身份替换。两处都有默认不安全点：不接入身份来源时，谁都能代表任何人调用。
**怎么验证**：不带任何身份头 curl 一次两个端点，看返回里 session 归属。落到了匿名或共享身份，就是没接身份扩展点。

Agent 写出来之后，总得有个入口让别人调。AG-UI、Chat Completions、A2A、控制面就是这四个入口。它们最大的差异不在功能，而在"身份怎么注入""默认安不安全"，这一章专讲这些协议层的暗坑。

最该记住的一对反差：AG-UI 把"身份怎么注入运行时上下文"做成了官方扩展点，你只需 `@Component` 实现一个 `AguiRuntimeContextResolver` 就会被自动拾取，不用碰任何 Controller；而 Chat Completions 是 **100% 无状态**，根本没有 resolver 机制，扩展方式是替换整个 `ChatCompletionsController` Bean，服务端会话与身份都得自己在 Controller 里建。另一个上线前必补的洞：默认 CORS 是 `*` 且无鉴权、HITL 中断描述无 TTL，默认配置直接暴露即公网可读写，且未处理的中断永不过期。

### 15.1 AG-UI 事件模型

AG-UI 用 `AguiEvent`（**sealed 接口 + 28 个 record**）与 `AguiEventType`（28 值）构成事件线格式。28 个类型按语义聚成七组：生命周期（RUN_STARTED / RUN_FINISHED / RUN_ERROR / STEP_STARTED / STEP_FINISHED）、文本内容（TEXT_MESSAGE_START / CONTENT / END / CHUNK）、思考内容（REASONING_* 七个，含加密值）、工具调用（TOOL_CALL_START / ARGS / END / CHUNK）、工具结果（TOOL_CALL_RESULT）、状态（STATE_SNAPSHOT / STATE_DELTA）、自定义与特殊（RAW / CUSTOM / MESSAGES_SNAPSHOT / ACTIVITY_SNAPSHOT / ACTIVITY_DELTA）。分组不是装饰：拿到不认识的事件先归组再决定处理策略。内容组要拼接、生命周期组要配对、状态组要做 diff 合并，混着处理是消费侧 bug 的高发区。

终态有一条硬约束：`RUN_ERROR` 与 `RUN_FINISHED` **互斥**。错误路径默认只发 `RUN_ERROR`（`emitRunFinishedAfterError=false`，显式打开才补发 `RUN_FINISHED`），`RUN_FINISHED` 只在正常完成路径出现。消费侧的结论：**别把"没收到 RUN_FINISHED"当成异常**，收到 `RUN_ERROR` 本轮就是终态。

剩下三条机械事实，各有源码依据：`AguiEventEncoder` 线程安全、可跨请求共享。它是无状态纯函数类，只做 event → SSE 文本的 JSON 编码，零实例字段；共享 toolkit 不被改写（并发 run 隔离）；AG-UI 线程执行**有意串行**。同一 `threadId` 上已有活动 run 时 `beginRun()` 直接报错 "Thread already has an active run"，源码注释的理由是：未决中断状态与 AgentScope 会话状态都以 threadId 为作用域，允许并发 run 会让最终中断状态取决于完成顺序。这个约束常被误当成 bug：同一会话第 2 个 run 报错不是缺陷，是串行契约。

### 15.2 身份注入：AG-UI 有官方扩展点

AG-UI 把"身份怎么注入运行时上下文"做成了**官方扩展点**：实现 `AguiRuntimeContextResolver`（`io.agentscope.core.agui.runtime` 包）即被框架自动拾取，`AgentscopeAguiMvcAutoConfiguration` 通过 `ObjectProvider<AguiRuntimeContextResolver>` 自动收集，在请求入口 `AguiRequestProcessor.resolve(request)` 处实际消费并并入 Agent 运行时上下文。

反直觉的是，上层无需替换任何 Controller 或修改适配器，只要 `@Component` 实现一个 `AguiRuntimeContextResolver`，它就会被框架在每次 AG-UI 请求时调用。这是"官方身份归一扩展点"的正面范例。

### 15.3 Chat Completions：100% 无状态，身份须替换 Bean

Chat Completions 的定位是 **100% 无状态**，每次请求独立、无服务端会话、客户端须自带完整 `messages`、服务端每次新建 Agent。它经 `ChatCompletionsController`（`@Component` + `@ConditionalOnMissingBean(ChatCompletionsController.class)`）服务。

反直觉的是，与 AG-UI 的"自动拾取 resolver"不同，Chat Completions 的扩展点是"替换整个 Controller Bean"，因为它没有 resolver 机制；且默认无状态意味着"服务端会话/身份"必须由上层在 Controller 里自建。

### 15.4 两个默认不安全点

1. **CORS 默认 `*` 且无鉴权**：默认配置直接暴露即公网可读写。
2. **HITL 中断描述无 TTL**：未处理中断永不过期（见第 9 章）。

### 15.5 默认配置（P1 / Chat）

配置分两类：**端点形态**（改了变接入方式）与**行为开关**（改了变输出内容）。

端点形态：

| 字段 | 默认 | 语义 |
|---|---|---|
| `pathPrefix` | `/agui` | SSE 端点前缀 |
| `agentIdHeader` | `X-Agent-Id` | 请求头指定目标 Agent 的键名 |
| `sseTimeout` | 600000ms | SSE **HTTP 连接**最长存活时间（WebFlux 侧无对应实现） |
| `runTimeout` | 10m | 声明的 run 业务超时。**当前源码只有声明、未见强制执行点**，超时仅体现在错误码映射；别指望它兜底 |
| `interruptOnDisconnect` | `true` | 客户端断连即中断 Agent（MVC 走 emitter.onTimeout/onError，WebFlux 走 doOnCancel）；设 false 则 Agent 继续跑完 |
| `maxThreadSessions` | 1000 | 仅 `serverSideMemory=true` 时生效；满了**不拒绝请求，而是 LRU 式驱逐最旧会话** |
| `sessionTimeoutMinutes` | 30 | 不活跃会话惰性清理（下次容量检查时才清；0 = 永不超时） |

行为开关：

| 字段 | 默认 | 语义 |
|---|---|---|
| `corsEnabled` / `corsAllowedOrigins` | `true` / `*` | 默认不安全（见 15.4） |
| `emitStateEvents` | `true` | 声明是否发状态事件。**当前源码未见消费点**，状态事件实际不受它门控 |
| `emitToolCallArgs` | `true` | 是否流式发工具调用参数；外部/前端工具**始终**发参数，开关只作用于服务端工具 |
| `emitTokenUsage` | `false` | 把模型调用 token 用量累计成名为 `token_usage` 的 CUSTOM 事件 |
| `enableReasoning` | `false` | 思考块是否转 REASONING_* 事件（默认关：兼容性与隐私考虑，思考内容不默认出网） |
| `serverSideMemory` | `false` | false：每次请求从注册表取共享 Agent，历史来自请求体 `messages`；true：按 threadId 维护服务端会话与 Agent 实例 |

Chat：`enabled=true`、`basePath=/v1/chat/completions`（OpenAI 兼容端点路径）。

**CORS 默认 `*` + 默认无鉴权 = 默认不安全配置**，必须在上层 Spring Security 加鉴权。表里两个「声明了但未生效」的默认值（`runTimeout`、`emitStateEvents`）是核实源码时的意外收获：上线前若对超时兜底或状态事件做了假设，建议改成显式验证。

### 15.6 上层职责（缺口）

协议适配层有意把生产化的末端一公里留给上层，八个缺口按补的紧迫度过一遍：**鉴权/授权**是内核有意不为（传输层不认定身份），15.2–15.3 已给出两条注入路径；**配额/限流**与**审计**确实缺失。审计只有 `log.debug`，生产要把请求日志接进自己的审计管道；**可观测**仅给 `requestId=UUID`，接追踪体系靠 5.7 的关联键约定；**多租户**部分支持（`agentIdHeader` 定位 Agent，租户语义要上层叠）；**会话续接**分两态。AG-UI 默认依赖客户端全量历史重放，Chat 100% stateless，两种协议的"续会话"都是上层的事；**SSE 心跳**缺失，`keepAlive()` 编码方法全仓无生产调用，长时间无事件的连接要自己应对代理层超时。这张清单的价值在于划界：出问题时先分清是内核缺陷还是没补的上层职责，别在错的层里修。

本章出现的类型：`AguiException`（AG-UI 异常基类）、`AguiInterruptConstants`（中断 reason/metadata 常量）、`AguiUtil`（反射探测 HarnessAgent、拆出 ReActAgent，可返回 null）、`AguiAgentAdapter`（Agent↔AG-UI 桥接，运行入口）、`AguiAgentAdapterFactory`（每请求创建 adapter）、`AguiEvent`（28 个事件 record 的密封父接口）、`AguiEventType`（28 个事件类型枚举）、`AguiEvents`（withBaseProperties 复制改基属性）、`AguiEventEncoder`（事件→SSE 文本）。完整类索引见附录。


### 15.7 Agent 注册的两条路：Customizer 与 @AguiAgentId

AG-UI 的请求要落到某个 Agent 上，前提是这个 Agent 先被注册进 `AguiAgentRegistry`。官方提供了两条路：一是声明一个 `AguiAgentRegistryCustomizer` Bean，在回调里调用 `registry.registerFactory("default", this::createAgent)` 用工厂方法按需创建；二是用注解处理器，直接在返回 `Agent` 的 `@Bean` 方法上标 `@AguiAgentId("default")`。这两条路最终都汇入同一个注册表，`AguiRequestProcessor` 再经 `AgentResolver` 按 agentId 取用。

这里有个值得点破的分层事实：`AguiAgentRegistryCustomizer` 和 `AguiAgentId` 注解都住在 agui 的 Spring Boot starter（common 包），而 `AguiAgentRegistry` 本体住在协议核心模块（`io.agentscope.core.agui.registry` 包）。也就是说「Spring 侧的注册便利」与「协议侧的注册表」是分开的两个类。排查「注册了却取不到」时，先分清你写的便利层和真正被查询的核心层。

动手验证：先只写 `@AguiAgentId` 不加注解处理器配置，curl 一次 `/agui/run` 看是否报 agent 不存在；再补上 Customizer 工厂注册，观察两次的差别。这能让你确信注解路径依赖的是编译期生成，而 Customizer 路径是纯运行期装配。

### 15.8 ThreadSessionManager 住在 starter，不在核心模块

本章的类型速查里把 `ThreadSessionManager` 列为「服务端记忆开启时的会话管理」，但没说清它的物理位置。源码核实：它不在 agui 协议核心里，而在 agui Spring Boot starter 的 common 包下。这解释了一个现象：`serverSideMemory=true` 这类配置项之所以是「starter 层的能力」，是因为会话持久化本身依赖 Spring 的生命周期管理，协议核心只负责事件翻译。

推论是：如果你绕过 starter、直接用核心模块的 `AguiAgentAdapter` 自建 Controller，就拿不到服务端记忆。你得自己实现会话管理。这和 15.3 的结论互补：Chat Completions 的无状态是协议设计使然，而 AG-UI 的有状态是 starter 赠送的便利，不是协议核心的承诺。

### 15.9 Chat Completions 可替换的不止 Controller：六个 @ConditionalOnMissingBean

15.3 说扩展方式是「替换整个 `ChatCompletionsController` Bean」，但源码显示可替换面其实更宽。`ChatCompletionsWebAutoConfiguration` 里一共声明了六个 Bean，全部带 `@ConditionalOnMissingBean`：`ChatMessageConverter`、`OpenAIToolConverter`、`ChatCompletionsResponseBuilder`、`ChatCompletionsStreamingAdapter`（框架无关的核心适配器）、`ChatCompletionsStreamingService`（Spring 特有的 SSE 包装）以及 `ChatCompletionsController` 本体。任何一个，只要你先声明同名类型 Bean，自动配置就让位。

另外两个容易被忽略的细节。其一，自动配置的开关条件是 `agentscope.chat-completions.enabled` 且 `matchIfMissing=true`。不配置等于默认开启，这与 15.5 说的 `enabled=true` 是同一件事的另一种表述。其二，`ChatCompletionsController` 持有的是 `ObjectProvider<ReActAgent>`，每个请求取一个 prototype 作用域的新 Agent 实例，这是「100% 无状态」在装配层的实现方式：无状态不是靠清空缓存实现的，而是靠每请求新建。

### 15.10 线格式的判别符：AguiEvent 的 type 属性

`AguiEvent` 是 sealed 接口加 record，15.1 已经说了「28 个事件」。补一条对前端联调有用的事实：这个 sealed 接口同时标注了 `@JsonTypeInfo` 与 `@JsonSubTypes`，判别符是 JSON 对象上的 `type` 属性（如 `"RUN_STARTED"`、`"TEXT_MESSAGE_CONTENT"`）。也就是说线格式是「一个 JSON 对象一条事件」，前端按 `type` 分发，不需要 envelope 包裹。

这也回答了一个联调常见疑问：为什么 `AguiEventEncoder` 很薄（它只负责把事件对象序列化成 SSE 文本）。因为多态分发已经由 Jackson 注解在类型层解决了。如果你的前端拿到了无法识别的 `type`，说明对端版本更新了事件集，28 个 record 的名单要以你实际依赖版本的 `AguiEvent` 源码为准，而不是按协议文档硬编码。

### 15.11 beta2 变化：重发 transcript 的去重从框架搬到了中间件

beta2 改了一处会让老教程失效的行为：`AguiRequestProcessor` 不再自己裁掉重发 transcript，原先的 `extractLatestUserMessage` 分支和公开方法都删了，请求直接把完整输入交给 adapter。理由写在提交说明里。框架不该替应用猜「哪条才是最新用户消息」。

取而代之的是显式的 `InputMessageDeduplicationMiddleware`：它 `implements MiddlewareBase`，`order()=1000`（比默认业务中间件更靠外，保证后续中间件看到的是去重后的输入），激活 `ON_AGENT` / `ON_AGENT_STATE_READY` / `ON_ACTING` 三个点，在 `onAgentStateReady` 里就地替换可变输入副本。一条新用户消息会取消那些还在等结果的工具调用，但这个取消**只在 agent 开了 `enablePendingToolRecovery` 时才发生**；没开的话运行直接失败，那几个调用继续悬着。源码注释还点名了一个边角：重发后什么都没剩、而 agent 正等工具结果时，调用以「挂起」收尾，并在结果里点名等待中的调用。

另一个影响前端联调的格式细节：出站消息 ID 现在用双冒号分隔，形如 `agui::<sourceId>::<uuid>`。源码在 `AguiMessageConverter` 里先判断 `id.startsWith("agui::")` 以免重复加前缀；反向解析取**末尾一个** `::` 之前的部分作为源 ID。前端若按老格式 `agui::<sourceId>-<uuid>` 做字符串切分，beta2 下会解析错。

**怎么验证**：把同一段 transcript 重发两次，不装中间件时观察输入是否整段叠加；装上 `InputMessageDeduplicationMiddleware` 再发，确认输入被就地压缩；再打印出站消息 ID，确认是三段式双冒号格式。

---

### 本章关键类型速查

本章关键类型的职责分工如下。`AguiEvent`：AG-UI 协议事件的密封父接口：28 个事件 record。`AguiEventType`：28 个事件类型枚举。`AguiAgentAdapter`：Agent 与 AG-UI 的桥接运行入口。`AguiEventEncoder`：事件到 SSE 文本的编码器。`AguiMessageConverter`：AG-UI 消息与 Msg 互转（含 resume）。`AguiRequestBodyParser`：AG-UI 请求体解析（身份注入钩子的落点）。`ThreadSessionManager`：服务端记忆开启时的会话管理。`ChatMessageConverter`：OpenAI DTO 与 Msg 的映射（可替换）。`ChatCompletionsResponseBuilder`：非流式响应构建（可替换）。`AguiAgentRegistry`：AG-UI 协议侧的 Agent 注册表（核心模块）。`AguiAgentRegistryCustomizer`：starter 层的注册便利回调（registerFactory）。`AguiAgentId`：@Bean 方法上的 Agent id 标注。`OpenAIToolConverter`：OpenAI tools DTO 到 ToolSchema 的转换（可替换）。`ChatCompletionsStreamingService`：starter 层把 chunk 包装成 SSE 事件的服务（可替换）。

### 本章小结

本章的选择题很清晰：要做实时前端选 AG-UI，要兼容 OpenAI 体系选 Chat Completions。安全结论更重要：协议层只承载事件不承载身份，身份注入必须显式接线。这是第 22 章安全讨论的协议侧一半。


## 第 16 章 A2A 协议

> **本章目标**：理解 A2A client / server 是两个独立子模块；能暴露自己的 Agent 给远端调用，也能调用远端 Agent。

### 本章心智模型：公司间的商务合作

**A2A client / server 是甲方乙方**：一个 Agent 作为客户端发起合作请求，另一个作为服务端接单执行，通过标准协议对接，彼此不必知道对方内部怎么实现。**Agent Card 是名片**：能力清单放在约定路径下，甲方先拿名片再谈业务。
**client 与 server 是两个独立子模块**：只发请求引 client，只接请求引 server，解耦干净。**Agent Protocol 的 /tasks 端点是标准化工单系统**：REST 提交任务、异步处理、返回结果。
服务端的核心是一个执行抽象：框架把 A2A 的 Task 翻译成 Agent 调用，你只需提供「给我一个 Agent」的实现；传输层走 SPI，网关、gRPC 都可以从这里接进去。
**怎么验证**：起两个进程互为甲乙方，A 调 B 成功后，把 B 的名片路径改坏。A 应该在拿名片阶段就失败，而不是发请求后才失败。

### 本章路线

| 小节 | 讲什么 | 回答什么问题 |
|---|---|---|
| 16.1 | A2A 的能力边界与中间件不对称 | 为什么 A2A 远程桩不走中间件链？我要补什么？ |
| 16.2 | client / server 两个子模块各自的组成与扩展点 | 连不上远端查哪边？端点为什么没暴露？ |
| 16.3 | 服务端装配时序：postEndpointReady 分水岭 | 为什么 build 成功了注册中心里却查不到？ |
| 16.4 | 客户端生命周期：Hook 里的 Client 重建与并发约束 | 为什么 A2aAgent 不能并发复用？中断怎么走？ |
| 16.5 | 事件回到 Msg：路由器与「流先于终态」的防御 | 远端成功但本地报错是怎么回事？自定义内容怎么解析？ |

### 16.1 能力边界：远程桩不走中间件链

A2A 的价值是把「Agent 之间的协作」标准化成协议，但它最容易和本地子代理混为一谈，接入时必须先想清楚一个不对称：**`A2aAgent` 是 `AgentBase` 子类，却不覆写 `callInternal`，因此不走任何中间件链**；`RemoteSubagentStub` 同理。

这条事实的实际影响是：你为本地 Agent 建立的统一横切能力（追踪、审计、记忆、权限、技能注入）不会自动覆盖通过 A2A 进来的调用。第 7 章说「`@Component MiddlewareBase` 对所有协议统一生效」，那个结论的前提是调用最终落到 `ReActAgent` 体系里；A2A 远程桩不满足这个前提。

所以接入 A2A 时应当做三件事：确认哪些横切能力是合规或可观测上的硬要求；为不经过中间件链的路径单独补齐；在事件解析层区分本地子代理与远程子代理，避免把两类事件当成同一来源。接入本身由对应扩展/Starter 提供（第 19 章），不需要自己写协议客户端。

另一类常见误解也要在这里纠正：**A2A 远程 Agent 不等于本地子 Agent**。它是跨进程/跨网络的调用，隔离级别、失败模式与可观测路径都不同；规划时另设超时、重试与降级，不要沿用本地子代理的假设。

### 16.2 客户端与服务端是两件事

理解了能力边界，接下来看这个能力由哪些子模块承担：A2A 能力按 client / server 拆成独立子模块，包根是 `io.agentscope.core.a2a`（不是 `io.agentscope.a2a`），底层委托外部协议库。这个拆分先决定排查方向：连不上远端查 client 侧，端点没暴露查 server 侧。

客户端 `A2aAgent` 继承 `AgentBase`，构造走 `A2aAgent.builder()`：可以传 `agentCard`（固定卡片），也可以传 `agentCardResolver`（如 `WellKnownAgentCardResolver` 按 `/.well-known/agent-card.json` 发现）。它不覆写 `callInternal`，因此**不走中间件链**，这是第 3 章把它与 `RemoteSubagentStub` 并列的原因。按 well-known 地址拉取卡片时默认不带鉴权头，暴露到公网前要自己补；接入则走 `agentscope-extensions-a2a` starter（见第 19 章）。

服务端 `AgentScopeA2aServer` **自身不导出任何端点**，端点由集成层挂载；「引了依赖却访问不到」通常不是服务端坏了。`AgentRunner` 是留给上层的扩展点，可自定义「收到任务后由哪个 Agent 执行」，默认有 `ReActAgentWithBuilderRunner` 与 `ReActAgentWithStarterRunner` 两种实现。`TransportWrapperBuilder` 是 SPI，可替换传输层包装；消息转换有 `PartParser` / `ContentBlockParser` 扩展点，可插入自定义内容类型。卡片元信息由 `AgentScopeAgentCardConverter` 生成，默认值需按实际能力校正，别照抄。

### 16.3 服务端装配的时序：postEndpointReady 是分水岭

上一节说服务端自身不导出端点，这里把这个「不导出」拆到时序上看：`AgentScopeA2aServer.build()` 只做装配，**不监听任何端口、不导出任何端点**，甚至注册表登记也被推迟到 `postEndpointReady()` 里。这个方法体只有一行：`agentRegistry.register(agentCard, transportProperties)`。也就是说，`build()` 成功只代表「名片和请求处理器已经备好」，在 Web 容器真正就绪并调用 `postEndpointReady()` 之前，任何 `AgentRegistry`（如 `NacosAgentRegistry`）都不会收到你的登记。「起了服务端但注册中心里查不到」，头一件事就是确认 `postEndpointReady()` 是否在端点就绪回调里被调用。

为什么登记要推迟到端点就绪之后？半就绪实例比不可用实例更危险：提前登记，控制面会把流量路由到一个还没监听的端口。请求黑洞；健康检查对"应用起没起"的判断也会误判。"先就绪后注册"是可用性的基本时序，`postEndpointReady()` 就是这个时序的显式钩子。

装配过程本身也有两个容易被忽略的「静默收缩」：传输实现通过 `ServiceLoader` 加载 `TransportWrapperBuilder` SPI；`withTransport(...)` 声明的传输如果在 SPI 里找不到对应 builder，只打 warn 然后从可用集合中剔除；builder 构建某个 `TransportWrapper` 抛异常时同样剔除。极端情况下这些剔除可以把可用传输清空，此时 `build()` 才抛 `IllegalArgumentException("No one available transport found.")`。所以「声明的传输没生效」在构建期不会报错，要看日志里的 `will ignore this transport`。这个 fail-late 也有理由：声明方不必知道运行环境装了哪些传输模块。SPI 可选依赖下，声明与实现解耦的代价就是错误延迟暴露。

另一个时序细节：不声明任何传输时会回退到默认 JSONRPC，但回退的前提是已传 `deploymentProperties`。两者都缺就直接抛错。默认的 `TaskStore` / `QueueManager` / 推送存储全部是内存实现（如 `InMemoryTaskStore`），重启即丢；需要持久任务状态时必须在 builder 上显式替换，而不是等出错再查。

**怎么验证**：构建 server 后不调 `postEndpointReady()`，观察注册中心里始终没有该 Agent；再调用一次并确认登记出现。这条边界比任何文档描述都直观。

### 16.4 客户端的生命周期藏在 Hook 里：每次调用都重建 Client

看完服务端再看客户端的运行时行为：`A2aAgent` 的真正生命周期管理不在 `doCall` 里，而在一个构造时自动挂上的内部 Hook。`A2aClientLifecycleHook`（priority 固定 500）：`PreCallEvent` 时生成新的 `currentRequestId`、新建 `ClientEventContext`，并调用 `buildA2aClient(...)` 重新构建 a2a-java 的 `Client`；`PostCallEvent` 与 `ErrorEvent` 时关闭并置空 Client。这带来两个直接影响：其一，AgentCard 在**每次调用时重新解析**（`agentCardResolver.getAgentCard(...)`），远端名片变更下一次调用即可感知，但解析失败的成本也落在每次调用上；其二，一次调用结束就关闭底层连接，长连接复用不存在，高频调用场景要自己评估开销。

还有一个更容易踩的约束：字段 `currentRequestId`、`clientEventContext`、`a2aClient` 都是单值字段，源码注释明说「one agent should not be call with multiple threads and tasks at the same time」。`A2aAgent` 不是为并发调用设计的。同一个实例上并发两次 `call()`，第 2 次的 PreCall 会覆盖第 1 次的请求上下文。需要并发调用远端 Agent 时，正确做法是按并发度建多个 `A2aAgent` 实例，而不是共享一个。

中断路径也依赖这套上下文：`handleInterrupt` 从 `clientEventContext.getTask()` 取当前任务 id，再走 `a2aClient.cancelTask(...)`。如果调用尚未建立任务（或上下文已被释放），中断要么拿到异常文本、要么无事可做。所以「发出调用后立刻中断」和「任务已建立后中断」是两种不同的失败形态，排查时要区分。

### 16.5 事件回到 Msg：路由器与「流先于终态」的防御

客户端生命周期之外，还有一条贯穿每次调用的管道。事件流：`doExecute` 用 `Mono.create` 挂 sink，远端每个 `ClientEvent` 先进 `ClientEventHandlerRouter` 按类型分发（`TaskEventHandler` / `TaskUpdateEventHandler` / `MessageEventHandler` 等），由它们决定是否向 sink 递送终态。关键的防御在完成回调里：如果远端流正常结束但从未递送过终态响应（`isTerminalDelivered()` 为 false），客户端会主动 `completeExceptionally("A2A stream completed before final response.")`，而不是挂死或返回空。这条防线意味着「调用返回异常但远端日志显示成功」时，应先核对远端是否真的发出了终态事件。两边的终态定义可能不一致。

内容解析侧是两级路由：`PartParserRouter` 把 A2A Message 的各 Part 分给 `TextPartParser` / `FilePartParser` / `DataPartParser` 等，再由 `ContentBlockParserRouter` 落到 `TextBlock` / `ImageBlock` / `ToolUseBlock` 等 `ContentBlock`。扩展点是真实存在的：实现 `PartParser` 或 `ContentBlockParser` 即可插入自定义内容类型，这与第 5 章讲的「内核事件是完整真相、消息只是投影」呼应。A2A 客户端里，投影由这套解析器链决定，解析器没覆盖的内容会静默缺失而不是报错。

**怎么验证**：给远端发一条带自定义 Part 的消息，观察本地收到的 `Msg` 里少了什么。缺失的那部分就是解析器链没有覆盖的范围；再注册一个自定义 parser 验证补齐。

---

### 本章关键类型速查

本章关键类型的职责分工如下。`A2aAgent`：客户端 Agent 适配：把远端 Agent 包成本地可调用者。`A2aAgentConfig`：客户端配置：传输与 ClientConfig。`AgentCardResolver`：按 agentName 解析远端名片的 SPI。`WellKnownAgentCardResolver`：从约定路径拉取名片。`FixedAgentCardResolver`：固定卡片的解析器实现。`AgentScopeA2aServer`：服务端装配入口：只装配不监听，postEndpointReady 触发注册。`AgentRunner`：服务端执行抽象：由上层提供 Agent 实例。`AgentScopeAgentExecutor`：把 A2A Task 翻译成 Agent 调用。`TransportWrapperBuilder`：传输包装 SPI：ServiceLoader 加载，缺失时静默剔除。`A2aClientLifecycleHook`：A2aAgent 内部 Hook：每次调用重建并释放 a2a Client。`ClientEventContext`：每次调用的事件上下文。`ClientEventHandlerRouter`：客户端事件按类型路由到终态递送。`PartParserRouter`：Part 到 ContentBlock 的两级解析路由。`ContentBlockParserRouter`：内容块解析的二级路由。`Hook`：调用前后横切，A2aAgent 默认加 A2aClientLifecycleHook。

完整类索引见附录。

### 本章小结

本章的边界感最重要：A2A 是跨进程 / 跨服务的协作（与第 14 章的进程内子代理互补），名片获取默认无鉴权头（安全要自己加）。第 17 章的控制面注册会把名片发布交给注册中心，两章连读才完整。

## 第 17 章 控制面集成：总部指令台

> **本章目标**：理解控制面 / 数据面两级架构与三类插件；能接 Starter 让任务从控制面下发，并诊断会话事件流。

### 本章心智模型：连锁店的总部指令台

**控制面（Control Plane）是总部指令台**：管理 Agent 定义、下发任务、汇总状态。**数据面（Data Plane）是各家分店**：真正跑 Agent、执行任务。**Starter 是加盟协议**：分店按协议接入总部，总部才能下发指令。任务下发走 dispatch 而不是直连：总部把工单投到队列，分店接单、跑活、回执。
数据面**自注册**是本章的关键动作：启动时把 Agent 定义与实例信息推给控制面，之后一切按注册关系走。会话事件则是控制面与数据面之间的事件镜像：数据面跑任务，控制面把关键事件镜像回来供审计与前端。
**怎么验证**：任务 dispatch 后观察数据面 ack、心跳、finish 回执三类信号齐全。缺任何一个，链路就断在那一站。

### 本章路线

| 小节 | 讲什么 | 回答什么问题 |
|---|---|---|
| 17.1 | 数据面自注册的协议形态 | 分店怎么向总部报到、缺了哪一步会怎样 |
| 17.2 | 三类插件与访问接口 | starter / service / 集成各提供什么 |
| 17.3 | 控制面 SDK 的分层 | 按 Maven 分层包结构怎么找接口 |
| 17.4 | 事件镜像的事务归属 | 镜像为什么不可靠，可靠语义由谁保证 |
| 17.5 | 会话事件表 | 对账查哪张表、有什么索引 |
| 17.6 | SSE / WebSocket 事件流 | 客户端每轮建一条流时注意什么 |
| 17.7 | 会话命令的审计 | 哪些命令会改会话状态 |

### 17.1 数据面自注册：把 Agent 报到总部

Starter/服务能力先讲清机制入口：数据面自注册由 `DataPlaneSelfRegistration`（`agentscope-service` 的 service-dataplane 模块）承担，启动时把 Agent 与实例信息经 `ControlPlaneClient` 注册到控制面。注册完成后，控制面的任务下发就能找到这份数据面。注册路径上没有心跳兜底语义时，靠注册中心侧的 TTL / 剔除策略兜底（第 20 章的 Redis 后端同理）。

### 17.2 三类插件：starter / service / 集成

控制面接好之后，还需要知道能力以什么形态提供。控制面相关能力以三类 Maven 插件提供，查接口时按类型找：`*-spring-boot-starter`（自动装配与配置绑定）、`agentscope-service-*`（控制面/数据面实现）、`agentscope-integrations-*`（外部集成，如 Nacos）。这个分层与第 19 章的 Starter 体系是一体的。

### 17.3 控制面 SDK 的分层：按模块找接口

知道了插件形态，还要能按模块找到你要的接口。`agentscope-service` 是四平面平台，Maven 分层为：`service-common`（共享契约：JPA 实体/仓储、DTO、错误模型、协调存储、鉴权过滤器，最底层）、`service-dataplane`（数据面：会话轮次、HarnessAgent 运行时、SSE 事件、HITL、工作队列服务端）、`service-gateway` 与 `service-scheduler`（网关面与调度面）。dataplane / scheduler 依赖 common，彼此不依赖；gateway 是独立网关（仅依赖 spring-cloud gateway 与 actuator，不碰共享契约）。数据面连控制面的客户端在 `service-dataplane` 的 `io.agentscope.builder.control.ControlPlaneClient`；extensions 侧的 `agentscope-extensions-controlplane` 提供传输与分布式存储适配（`ControlPlaneHttpClient` / `CollaborationClient` / `OrchestrationClient`、`SessionTurnGate` 等），17.1 的自注册、本节的闸门与镜像经这两层落到共同基础。给自定义控制面实现时的顺序是：先复用 `service-common` 的契约与 `agentscope-extensions-controlplane` 的传输适配，再决定是否重新实现控制面本体。别从零写。

### 17.4 事件镜像：数据面把运行细节送到控制面

SDK 分层到位后，最常被误用的能力是事件镜像：数据面通过 `ControlPlaneSessionEventMirror` 把会话事件投影进控制面的事件存储，事件对象为 `SessionEventDto`（含 `eventSeq` 等字段）。它的实现只有一个方法：`mirror(event, scope)` 调用 `ManagedEventOutbox.enqueue(event, scope)`。镜像的持久化形态是**发件箱（outbox）**：事件先写入 `SessionEventOutboxEntity` 表，再由投递循环按 `DeliveryStatus`（pending / enqueued / delivered）异步推进，而不是边收边直写最终表。

这带来的结论与教程层一致但要更进一步：控制面镜像的可靠性由 outbox 机制保证。入队即落库、投递可重试、状态可观测，不会因为投递循环抖动而丢事件；但**控制面这份副本仍然不是仲裁数据源**。数据面的会话日志（见 11.4–11.7）才是完整真相，跨系统对账时以会话日志为准，outbox 里的镜像适合审计与前端展示。

### 17.5 会话事件表：对账与查询的现实约束

事件镜像进了库之后，落在哪里、怎么查，决定了审计能不能成立。镜像事件的持久化载体是 `SessionEventEntity`（经 `SessionEventEntityRepository` 读写），发件箱则是 `SessionEventOutboxEntity` / `SessionEventOutboxRepository`。在自定义控制面实现时，这套实体与仓库接口是对照基准；数据面的 `seq`（11.6）与 `SessionEventDto.eventSeq` 是对应关系，跨面对账时先统一序号语义。

### 17.6 SSE / WebSocket 事件流

有了事件存储，实时感知是另一半。控制面侧**没有内建的 SSE / WebSocket 推送服务**。实时性由 `SessionEventNotifier` 的唤醒机制承担：`publish(event)` 通知有新事件，订阅方经 `wakeups()` 拿到唤醒信号（`Flux<String>`）后，再通过事件查询端点（如 `AgentSessionEventsController`）拉取增量。也就是说控制面走的是"通知 + 拉取"模型，不是长连接推送；SSE 形态出现在 Chat Completions 协议层（第 15 章），别把两者的推送语义混为一谈。

为什么选"通知 + 拉取"而不是内建长连接推送？推送要求控制面维护每个客户端的连接状态，横向扩容时连接路由成了独立难题；通知 + 拉取把实时性与存储解耦。控制面只发轻量唤醒信号，客户端拿信号自己拉增量，控制面天然无状态、可多副本。这是规模化取向的架构选择，不是功能缺失。协议细节以官方 service 文档的 `sse-events.md` / `session-event-log.md` 为准。

与 15 章共享一个实用结论：SSE 事件流是**每轮调用一条**，而不是每会话一条。客户端（含 `streamEvents()`）每轮新建连接，流结束时断开。原因与 15.3 一样：`replyId`、`callId` 的生命周期都锚定单次调用，把跨轮状态误挂到流上会随连接断开丢失。

### 17.7 会话命令

推送之外还有反向通道：控制面对会话的写操作。控制面对会话的**写命令**以命令实体留痕：`SessionTurnCommandEntity` / `SessionTurnCommandRepository`（回合级命令，带 `@Query` 按 id 查询）与 `SessionActionCommandEntity` / `SessionActionCommandRepository`（操作级命令），由数据面消费后回写结果。把命令表当作审计依据时，先确认你的写入方有没有填审计相关字段。持久化框架只保证留痕，不保证字段完整。

**本章出现的类型**（完整类索引见附录）：`DataPlaneSelfRegistration`（数据面自注册）、`ControlPlaneClient`（控制面客户端）、`SessionBridge`（session 命令桥）、`ControlPlaneSessionEventMirror`（会话事件镜像：投递到 outbox）、`ManagedEventOutbox`（镜像事件发件箱）、`SessionEventDto`（镜像事件载体）、`SessionEventNotifier`（唤醒式实时通知）、`SessionTurnCommandRepository` / `SessionActionCommandRepository`（会话命令留痕）。

---

### 本章关键类型速查

| 类型 | 职责 |
|---|---|
| `ControlPlaneClient` | 控制面客户端 |
| `DataPlaneSelfRegistration` | 数据面自注册 |
| `ControlPlaneSessionEventMirror` | 会话事件镜像：mirror() 投递到 outbox |
| `ManagedEventOutbox` | 镜像事件发件箱：enqueue 落库，投递循环按 DeliveryStatus 推进 |
| `SessionEventDto` | 镜像事件载体（含 eventSeq） |
| `SessionEventEntity` / `SessionEventEntityRepository` | 镜像事件持久化 |
| `SessionEventNotifier` | 唤醒式实时通知：publish + wakeups |
| `SessionTurnCommandRepository` / `SessionActionCommandRepository` | 会话命令留痕与查询 |

### 本章小结

本章把「多实例 Agent 平台」收拢成两级架构：数据面跑任务、控制面管编排，两者只通过注册与 dispatch 交互。第 18 章的 IM 渠道将把这套控制面形态换成另一种入口。不经过 Web，而是直接进入聊天软件。

## 第 18 章 即时通讯渠道

> **本章目标**：掌握渠道接口、生命周期与装配方式；能注册自建渠道、理清七渠道依赖现状并写出 Hello 渠道。

### 本章心智模型：前台窗口

Agent 在屋里干活，**Channel 是前台窗口**：把外部世界的请求（Web、IM 消息、网页表单）翻译成 Agent 的调用，再把结果翻译回去。**Adapter 是翻译官**：两个世界语言不通，它负责互相翻译消息结构。**Registry 是排班表**：消息到了由哪个窗口处理，查表得知。
最容易踩的坑在依赖上：**渠道模块依赖被标记为 optional，不会随你的项目传递**。缺依赖不会在装配期报错，而是在第 1 次真用那条消息通路时炸 `ClassNotFoundException`。另一个认知误区：渠道自带 HTTP server（webhook 端点）就以为可以省掉 Web 服务器。渠道的 webhook 只负责接收回调，业务 API 仍需自己的 Web 层（第 15 章）。
**怎么验证**：只加一个渠道模块的依赖不写任何配置，启动应用。如果它没把你的消息通路接起来，就该意识到 optional 依赖没有传递。

> 读完本章你能回答：为什么新渠道注册了却收不到消息？七种渠道各自该加什么依赖？以及自建渠道的最小代码长什么样。

### 本章路线

| 小节 | 讲什么 | 回答什么问题 |
|---|---|---|
| 18.1 | 渠道在架构中的位置 | 「前台窗口」从哪里接消息 |
| 18.2 | 七种渠道零个 starter | 依赖坐标与 optional 陷阱 |
| 18.3 | 依赖坑的根源 | 为什么缺依赖在装配期不报错 |
| 18.4 | WeCom 渠道 | 回调、token 加密、依赖与事件模型 |
| 18.5 | GitHub 渠道 | webhook 校验、事件与组件链 |
| 18.6 | 钉钉渠道 | Stream 模式、本地隧道与注册表 |
| 18.7 | 其他渠道速览 | chatui / weixin / gitlab / feishu 要点 |
| 18.8 | Hello 渠道 | 写一个最小自建渠道 |

### 18.1 渠道是「前台窗口」

架构里 Channel 的职责清单是：从外界接收消息（回调 / webhook / 消息队列），转交给 Agent；把 Agent 的结果投递回外部世界；必要时维护「哪个会话属于哪个外部用户」的映射。它不做业务逻辑，也不保存业务状态。它是翻译与转接层。

框架在 harness 的 `gateway.channel` 包里给出了渠道的统一契约：`Channel`（`channelId` / `config` / `dispatch` / `deliver`）、`ChannelConfig`（渠道配置载体）、`InboundMessage`（入站消息）、`OutboundAddress`（回复投递地址），由 `ChannelRouter` 按绑定把入站消息路由到渠道。每个渠道扩展模块则自带一套固定的组件模板：`XxxChannel`（渠道实现）+ `XxxChannelProperties`（配置承接）+ `XxxChannelRegistry`（进程级注册表）+ `XxxCallbackController` / `XxxWebhookController`（HTTP 接收层）+ `XxxInboundMapper`（入站翻译）+ `XxxOutboundClient`（回复投递），外加加密 / 验签与令牌类。以企业微信为例，就是 `WeComChannel` / `WeComChannelProperties` / `WeComChannelRegistry` / `WeComCallbackController` / `WeComCrypto` / `WeComInboundMapper` / `WeComOutboundClient` / `WeComAccessTokenProvider`。

### 18.2 七种渠道零个 starter：依赖现状

本章最大的「反直觉」事实：**渠道模块的框架依赖不随你的项目传递**。`agentscope-harness` 在渠道 pom 里标成 `optional=true`，其余多数依赖（Spring / Reactor / Jackson）是 `scope=provided`，两者都不会传给下游。这是框架刻意的解耦设计：渠道模块自身**不捆绑任何厂商 SDK**（钉钉 Stream 连接用模块自研的 JDK WebSocket 客户端），编译期假定宿主已提供 harness 与 Spring 环境。但缺依赖不会在装配期报错，而是**第 1 次调用该渠道的消息通路时才炸 `ClassNotFoundException`**。开发期必须自己引入渠道模块并确认 harness 在运行期 classpath 里。

七种渠道各自的依赖坐标与 starter 情况以官方 channel 文档为准，这里只给排障口径：如果你加了某渠道的模块但消息通路始终不通，先查依赖是否真的进了运行期 classpath（`mvn dependency:tree`），再查自动装配条件。

### 18.3 两个依赖坑的根源

有了清单，再看这两个坑为什么会发生。第 1 个坑是 optional 不传递：渠道模块把 `agentscope-harness` 标成 `optional=true`（渠道代码编译期需要 harness，但假定宿主自己已引入），Maven 不会把 optional 依赖带给下游。你的项目若没显式引 harness，运行期就 `NoClassDefFoundError`。第 2 个坑是 scope 配置：渠道模块对 Spring / Reactor 等的依赖普遍是 `provided`（假定宿主环境提供），而部分示例把渠道依赖写成 `provided` 或只在 test 里引入，运行期同样缺失。两个坑的共同根源是「编译期可见 ≠ 运行期可见」，而渠道的延迟初始化把错误推迟到了首条消息，让排查变得更难。

排查方法：怀疑依赖坑时，直接对运行期 classpath 做检查（`mvn dependency:tree` 或启动后打印 `ClassLoader` 路径），而不是看 pom 里「写了没」。

### 18.4 WeCom 渠道

把方法论落到具体渠道，先看 WeCom（企业微信）。模块为 `agentscope-extensions-channel-wecom`，回调控制器位于 `io.agentscope.extensions.channel.wecom` 包；渠道配置来自 `agentscope.json` 的 `channels.<id>` 块（corpId / agentId / secret，形如 `${WECOM_CORP_ID}` 的环境变量占位由调用方在构造前解析，`WeComChannelProperties` 承接）。

`WeComCallbackController` 的消息链是：接收回调 → `WeComCrypto` 解密验签 → `WeComInboundMapper` 把回调 XML 映射成入站消息（非文本载荷或无内容时直接 ack，让企业微信停止重试）→ `WeComChannel` → Agent；回复经 `WeComOutboundClient` 投递，发送用的 access_token 由 `WeComAccessTokenProvider` 提供。

**access_token 的缓存与刷新**：`WeComAccessTokenProvider` 默认用进程内的 `InMemoryAccessTokenStore` 缓存令牌，并在有效期过约八成时提前刷新（`refreshAt` 按剩余时间计算），保证热路径不会撞上强制刷新；构造器还支持传入共享存储版的 `AccessTokenStore`，让一次刷新对所有实例生效。多实例部署时应换共享存储，避免各节点各自向企业微信侧刷新。回调解密失败通常意味着 encodingAESKey 或 corpId 配置不对，这类错误由加密层抛出、控制器统一处理。

### 18.5 GitHub 渠道

再看另一个典型渠道 GitHub。模块 `agentscope-extensions-channel-github` 同样是纯被动响应：接受 GitHub 的事件 webhook（`X-GitHub-Event` 头为 `issue_comment`、`pull_request_review_comment` 时才处理），回复以 issue comment 形式投递。

组件与 18.1 的模板一一对应：`GitHubWebhookController`（HTTP 层）→ `GitHubSignatureVerifier`（HmacSHA256 校验请求体签名，密钥由渠道 properties 提供）→ `GitHubInboundMapper`（事件 → 入站消息）→ `GitHubChannel` → Agent，回复经 `GitHubOutboundClient` 投递；`GitHubBotIdentityResolver` 负责把 GitHub 身份接到运行时上下文（第 22 章），`GitHubChannelRegistry` 与 `GitHubChannelProperties` 承担注册与配置。

### 18.6 钉钉渠道

钉钉渠道的接入形态与 WeCom/GitHub 不同：默认走 Stream 模式（长连接由 `DingTalkStreamClient` 承担，不用公网回调），也可选 HTTP 回调形态。模块为 `agentscope-extensions-channel-dingtalk`，配置经 `DingTalkChannelProperties` 承接（clientId / clientSecret / robotCode / subscription）；HTTP 回调形态经 `DingTalkCallbackController` → `DingTalkCallbackCrypto` → `DingTalkInboundMapper`，Stream 模式由客户端收事件后走同一 `DingTalkInboundMapper`，回复统一经 `DingTalkOutboundClient` 投递。

Stream 模式的含义要展开：钉钉服务端主动与你的进程建立长连接，所以**不需要公网回调地址**，本机开发也能直接收消息（框架文档原话）。去重不用担心：渠道内置 `InboundEventDeduplicator`，按钉钉侧重发的 `msgId` 去重。另外钉钉渠道无厂商 SDK 依赖：消息拉取由模块自研的 `DingTalkStreamClient`（JDK WebSocket 实现）承担，access_token 由模块自带的 `DingTalkAccessTokenProvider` 提供。

`DingTalkChannelRegistry` 是一个进程级注册表（`ConcurrentHashMap<String, DingTalkChannel>`，线程安全），提供 `register` / `unregister(channelId, expected)` / `get(channelId)` 与单例入口 `instance()`；`DingTalkChannel` 经静态工厂 `fromProperties(...)` 从渠道配置构造。注册以 channelId 为键，语义是 **putIfAbsent 的 fail-fast**：同 id 已存在时 `register` 直接抛 `IllegalStateException`，而不是顶掉旧实例。多套钉钉机器人共存时必须保证 channelId 不重复；要替换实例，先显式 `unregister`（带期望实例参数）再 `register`。`unregister` 的 `expected` 参数是 compare-and-delete 语义，与 fail-fast 的 register 配成一对防误删设计：若只按 channelId 删，多组件共享 registry 时，B 组件一个凭 id 的 unregister 就能删掉 A 刚注册的实例。同 id 冲突在 register 侧报错、在 unregister 侧要求证明"删的确实是我放的那个"。

**怎么验证**：用两个不同 robotCode 的 `fromProperties` 各构造一个渠道注册进同一个 registry，往两个机器人各发一条消息，观察两个渠道各自回复、互不串话；再用两个**不同实例**注册同一个 channelId，确认第 2 次直接抛 `IllegalStateException`（同一实例重复注册则静默 no-op，不抛异常）。

### 18.7 其他渠道速览

其余四个渠道的接入要点集中在一张表里（配置、依赖、文档出处以官方 channel 文档为准）：

| 渠道 | 模块 | 接入形态 |
|---|---|---|
| chatui | harness 内置（`ChatUiChannel`） | 面向网页聊天 UI，不经扩展模块 |
| weixin | extensions-channel-weixin | 登录态与凭据流（`WeixinLoginClient` / `WeixinCredentialProvider`），非 webhook |
| gitlab | extensions-channel-gitlab | webhook（与 GitHub 同模板） |
| feishu | extensions-channel-feishu | 飞书开放平台回调（`FeishuCrypto` / `FeishuAccessTokenProvider`） |

各渠道模块都遵循 18.1 的组件模板：「HTTP 接收层 → 加密 / 验签 → InboundMapper → Channel → OutboundClient」。差异集中在三处：鉴权方式、事件实体类型、回复投递方式。

### 18.8 写一个 Hello 渠道

看完模板，自己写一个最小渠道把整个生命周期走一遍（接口在 harness 的 `gateway.channel` 包）：

```java
package com.example.agent;

import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.harness.agent.gateway.channel.Channel;
import io.agentscope.harness.agent.gateway.channel.ChannelConfig;
import io.agentscope.harness.agent.gateway.channel.InboundMessage;
import reactor.core.publisher.Mono;

public class HelloChannel implements Channel {

    @Override
    public String channelId() { return "hello"; }

    @Override
    public ChannelConfig config() { return ChannelConfig.of("hello"); }

    @Override
    public Mono<Msg> dispatch(InboundMessage message) {
        // 入站消息 → Agent 调用由框架的渠道绑定桥接；这里演示最小回显
        return Mono.just(Msg.builder().role(MsgRole.ASSISTANT).textContent("hello").build());
    }
}
```

一个完整渠道通常还要覆写 `start()` / `stop()` 做资源初始化与清理，并实现投递侧（`deliver` / `dispatchStream`）把 Agent 结果送回外部世界；`ChannelRuntimeContextResolver` 则负责把外部用户身份接进运行时上下文（第 22 章）。把 18.5 的模板抄过来改三处：鉴权方式、事件实体、回复投递。跑通之后再考虑要不要接消息队列、要不要做会话映射持久化。渠道层不要抢着做业务逻辑，那是 Agent 与工具的职责。

---

### 本章关键类型速查

| 类型 | 职责 |
|---|---|
| `Channel` | 渠道统一契约：channelId / config / dispatch / deliver |
| `ChannelConfig` | 渠道配置载体（agentscope.json 的 channels 块） |
| `InboundMessage` / `OutboundAddress` | 入站消息与回复投递地址 |
| `ChannelRouter` | 按绑定把入站消息路由到渠道 |
| `ChannelRuntimeContextResolver` | 渠道身份解析扩展点（见第 22 章） |
| `WeComCallbackController` / `GitHubWebhookController` | HTTP 接收层（回调 / webhook） |
| `WeComInboundMapper` / `GitHubInboundMapper` | 外部消息 → 入站消息翻译 |
| `WeComOutboundClient` / `GitHubOutboundClient` | 回复投递 |
| `GitHubSignatureVerifier` | HmacSHA256 请求体签名校验 |
| `WeComAccessTokenProvider` | access_token 缓存与提前刷新，支持共享存储 |
| `DingTalkStreamClient` | 钉钉 Stream 模式长连接客户端 |
| `DingTalkChannelRegistry` | 进程级 channelId→渠道实例注册表（putIfAbsent，fail-fast） |

### 本章小结

渠道是 Agent 与外部世界的收尾的一块拼图：它不改变 Agent 本身，只改变「谁在哪能找到它」。七种渠道零个 starter 是刻意的解耦设计，代价是依赖必须自己显式引入；接入任何渠道前先跑 18.8 的 Hello 模板，把生命周期吃透再上真实渠道。

## 第 19 章 Spring Boot Starters

> **本章目标**：理解 starter 只是接线不新增逻辑；能按需引依赖并核对自动装配的覆盖面与例外（如渠道无 starter）。

### 本章心智模型：插线板

**每个 starter 是一个插线板**：插上（引入依赖），这个能力就通了电，不用自己拉电线（写装配代码）。starter 只是把前面各章的实现类自动实例化，**本身不含推理或业务代码**。所以引错 starter 不会引入错误逻辑，但漏引会让整条链路静默不通。
自动装配基于 Spring Boot 机制：自动配置类把 Bean 注册进容器，与第 1 章的 SPI 登记处一脉相承。覆盖面要心里有数：模型、协议、持久化、沙箱、控制面都有 starter，**渠道没有**。这就是第 18 章「引了依赖没反应」的结构性原因。
**怎么验证**：引一个 starter 后打印应用上下文里的 Bean 定义，确认自动配置类生效；再注释掉依赖对比。差异就是 starter 帮你做的事。

框架以 Starter 形式提供各扩展能力的自动装配。最容易产生的误解是“引了框架 jar 就有能力”，其实必须引对应 starter（或手动声明 Bean）才会装配，光有 jar 不会自动生效。而 Starter 解决的是「组件进上下文」，不意味着「应用已经生产就绪」。

把 Starter 想成即插即用的插线板：每个 Starter 是一个插线板，引入依赖对应能力就通了电；自动配置类（`@ConditionalOnMissingBean` 留着插座）是插线板里的接线，想覆盖默认实现只需声明同名 Bean。但有两处例外最能说明边界，渠道没有 autoconfiguration starter（第 18 章仍要自己声明 `GatewayBootstrap` 并控制启动顺序），Chat Completions 与 A2A 没有身份 resolver（第 15、22 章仍要替换 Controller 或自建身份）。

### 本章路线

| 小节 | 讲什么 | 回答什么问题 |
|---|---|---|
| 19.1 | 常见 Starter 清单与命名空间 | 各扩展能力对应哪个依赖 |
| 19.2 | 自动装配覆盖了什么 | 引依赖之后，哪些 Bean 会被接进上下文 |
| 19.3 | core starter 的条件注解 | 为什么引了 core starter，ReActAgent Bean 也不出现 |
| 19.4 | AG-UI 的装配链 | 两级条件与 resolver 的「有则注入」是怎么落的 |
| 19.5 | starter 目录与自动配置类的对账 | 怎么用源码和自动配置报告验证覆盖面 |

### 19.1 常见 Starter 清单与命名空间

进入具体机制之前，先看清有哪些插线板可插。常见 Starter（按命名空间组织）：

- `agentscope-spring-boot-starter`：core 自动装配（`ReActAgent` 单例 Bean 等）
- `agentscope-{a2a,admin,agui,nacos,jev}-spring-boot-starter`：协议与注册发现（agui 含 common/mvc/webflux 三个自动配置，nacos 含三个自动配置）
- `agentscope-chat-completions-web-starter`：Chat Completions 协议
- `agentscope-{dashscope,openai,openai-official,anthropic,gemini,ollama}-spring-boot-starter`：各模型提供方
- `agentscope-durable-{webmvc,webflux}-spring-boot-starter`：beta2 新增的 Durable 路由构建器（第 25 章）
- **不带 starter 的扩展模块**（直接引 `agentscope-extensions-*` 依赖）：控制面集成（controlplane）、RAG 后端（simple/bailian/haystack/dify/ragflow）、沙箱后端（k8s/e2b/agentrun/daytona）、渠道（dingtalk/wecom 等）、调度（quartz/common）

> 注意：beta2 下各扩展与 BOM 一并发布，接入时仍应确认版本一致性；若随 BOM 解析失败，检查是否引了旧版构件。

### 19.2 自动装配覆盖了什么

有了清单，接下来看这些 starter 装上之后究竟把什么接进了上下文。Starter 的意义是把扩展能力的装配从手写代码变成条件化 Bean：引入对应依赖，autoconfiguration 就把 Controller、Resolver、模型实现等接进上下文。按命名空间区分，core starter 负责基础装配，协议与模型各有自己的 starter，RAG / 沙箱 / 调度 / 渠道按后端拆成不带 starter 的扩展模块。

接入前确认版本一致，比启动后追 `NoClassDefFoundError` 便宜得多。企微渠道的 `spring-webflux` 依赖缺口（第 18 章）就是这类问题的具体形态。

本章出现的类型：`AgentscopeA2aAutoConfiguration`（a2a starter）、`AgentscopeAdminAutoConfiguration`（admin starter）、`AguiAgentRegistryAutoConfiguration` / `AgentscopeAguiWebFluxAutoConfiguration` / `AgentscopeAguiMvcAutoConfiguration`（agui starter）、`ChatCompletionsWebAutoConfiguration`（chat-completions-web starter）、`AgentscopeNacosReActAgentAutoConfiguration` / `AgentscopeNacosPromptAutoConfiguration` / `AgentscopeA2aNacosAutoConfiguration`（nacos starter）、`DurableWebMvcAutoConfiguration` / `DurableWebFluxAutoConfiguration`（beta2 新增，durable starter）。完整类索引见附录。

### 19.3 反直觉结论：引了 core starter 就有 Agent Bean，但没模型就没有

覆盖面之外，还有一处「插线板自带总闸」的反直觉设计。教程层说 starter 是插线板，但有一块插线板自带「总闸」：core starter 的 `AgentscopeAutoConfiguration` 在类上叠 `@ConditionalOnClass(ReActAgent.class)`，Bean 方法上再叠三道条件。`@ConditionalOnMissingBean`、`@ConditionalOnBean(Model.class)`、`@ConditionalOnProperty(prefix = "agentscope.agent", name = "enabled", havingValue = "true")`。关键在于 `AgentProperties.enabled` 的默认值是 **`true`**：所以只要 classpath 上有 `ReActAgent`、上下文里有 `Model` Bean、且你没有显式关闭开关，`agentscopeReActAgent` 这个单例 Bean 就会自动出现。真正会让它「消失」的是缺模型 Bean。**模型 Bean 不存在，Agent Bean 就整个不装配**，且不报错。模型 Bean 由各提供商 starter（如 dashscope starter）提供，core starter 的 javadoc 自己写明了这一点。这解释了一个经典症状：引了依赖、应用照常启动，但上下文里就是没有 Agent。先查有没有引模型 starter，别先查装配顺序，也别把 `agentscope.agent.enabled=true` 当成必填项。

这几道闸不是过度防御，而是装配哲学：模型选型必须由 provider starter 或用户显式给出，框架不替你猜、不静默创建昂贵对象。模型选错，错得无声无息。`enabled` 默认开、`Model` 必需，意味着「开箱即用」与「显式选型」同时成立：依赖在场、模型指定，缺后者就没有。

还有一处容易被当成 bug 的设计：`Memory` 与 `Toolkit` 的默认 Bean 标了 `@Scope(SCOPE_PROTOTYPE)`，源码注释的理由是「Memory is stateful and not thread-safe」。所以 `@Autowired Memory` 拿到的每次都是新实例，期望「单例共享记忆」的写法会静默失效；`ReActAgent` 反而是单例，注释明确「ReActAgent in 2.0 is thread-safe」。三者的生命周期策略不一致，是有意为之。

**怎么验证**：启动后打印 `ApplicationContext` 里 `Memory`/`Toolkit`/`ReActAgent` 三类 Bean 的存在性与 scope；再把 `agentscope.agent.enabled=false` 与「注释掉模型 starter 依赖」分别做一次，对比哪些 Bean 消失。前者关掉 Agent，后者让它因缺 `Model` 而无法装配。

### 19.4 AG-UI 的装配链有两级条件，resolver 是「有则注入」

core starter 的条件逻辑之后，协议侧还有更细的装配链。AG-UI 的 WebFlux 侧自动配置 `AgentscopeAguiWebFluxAutoConfiguration` 不是独立的：`@ConditionalOnBean(AguiAgentRegistry.class)` 意味着它必须排在 `AguiAgentRegistryAutoConfiguration` 之后且 Registry 已就位，否则整块静默跳过。Handler 组装时用 `ObjectProvider<AguiRuntimeContextResolver>`，`getIfAvailable()` 取不到就是 `null`。这正是第 22 章「身份 resolver 有则用、无则不装」的装配层证据：resolver 从来不是必配项，框架不会因为没有它而拒绝启动，安全责任在应用层。

另一个实用细节：`AguiRequestBodyParser` 也是 `@ConditionalOnMissingBean` 的可覆盖 Bean，且它的默认实现注释写明用 Jackson 2 codec 解码请求体，避免 Spring Boot 的 Jackson 3 转换器碰 AG-UI 的 Jackson 2 注解模型。如果你的自定义 parser 换了 JSON 栈，注意保持这个约定，否则注解模型反序列化会出问题。

**怎么验证**：写一个实现 `AguiRuntimeContextResolver` 的 Bean 与一个不写的两个应用各启动一次，对比 `AguiWebFluxHandler` 的 `runtimeContextResolver` 字段；再临时删掉 Registry Bean，观察 WebFlux 自动配置是否整体消失（打印 Bean 定义即可）。

### 19.5 starter 目录与自动配置类的对账

上面讲的都是单个 starter 的行为，最终把整张清单跟源码目录对一遍账。以源码为准，starter 模块为：core、a2a、admin、agui、chat-completions-web、nacos、jev、dashscope、openai、openai-official、anthropic、gemini、ollama，以及 beta2 新增的 durable-webmvc / durable-webflux。对应 19 个 `@AutoConfiguration` 类（agui 一个模块含 common/mvc/webflux 三个包，nacos 一个模块含三个自动配置，durable 两个模块各一个）。渠道、RAG、沙箱、调度等扩展模块**不在**这个清单里，也没有 `*AutoConfiguration` 类。教程层「渠道没有 starter」的说法在目录结构上就能验证。

对账方法是自动配置报告：Spring Boot 启动加 `--debug`（或 `debug: true`），看 CONDITIONS EVALUATION REPORT 里哪些 `Agentscope*AutoConfiguration` 在 matched 列表、哪些在 excluded；比逐个打 Bean 定义更快。

### 项目进度 · 阶段 ④

- [ ] 通过 AG-UI 调一次助手，并实现 `AguiRuntimeContextResolver` 注入用户身份。
- [ ] 检查 CORS 与鉴权是否已补，默认是 `*` 且无鉴权。
- [ ] 若接了 A2A 远程子代理，单独确认它的横切能力没有依赖中间件链。
- [ ] 若接了 IM 渠道，确认 `GatewayBootstrap` 的启动时机晚于 Agent 装配完成。

到这一步助手已经「能被别人调用」，但还不能「被放心地放到生产」，那是第5篇的事。

### 本章关键类型速查

| 类型 | 职责 |
|---|---|
| `AgentscopeA2aAutoConfiguration` | A2A starter 的自动配置类：装配服务端与端点 |
| `AgentCardController` | 名片端点：约定路径暴露能力清单 |
| `A2aJsonRpcController` | JSON-RPC 入口 |
| `ReActAgentWithStarterRunner` | starter 版服务端执行器：取 ReActAgent Bean |
| `AgentscopeAutoConfiguration` | core starter 自动配置：Memory/Toolkit 原型、ReActAgent 单例（需 Model Bean + enabled 开关） |
| `AguiWebFluxHandler` | AG-UI WebFlux 请求处理器：resolver 与 parser 均可覆盖 |
| `AguiProperties` | AG-UI starter 配置属性（pathPrefix/runTimeout 等） |

### 本章小结

本章清单不长，但它是把全书装配知识收口的地方：能力 = 机制（前面各章） + 接线（starter 或手动 Bean）。判断一个能力要不要 starter，先查这张接线表；没有 starter 的能力，回到第 10 章的装配核对表手动接。

---

# 第5篇 精通 · 设计得出

> **本篇定位** · 阶段 ⑤ 精通（第 20–25 章）
> **前置**：助手已能被 Web 页面与 IM 渠道调用，并接入任务下发（第 4 篇）。
> **学完你能**：选对状态存储后端、补齐可观测与安全治理；对框架没有的能力做归属裁决；独立完成一整套 Agent 应用的设计。
> **难度**：高。这一篇不再问「怎么用」，而是问「怎么裁决」。框架没给的每块能力，都要回答：该接线、该下沉、还是该自建？
> **结业题**：独立完成 24.6 的结业设计题，并从源码核实至少一条框架默认行为。

## 第 20 章 配置与持久化后端：版本化才是冲突策略生效的前提

> **本章目标**：理解状态后端与冲突策略的关系：版本化是 CAS 生效的前提；能按一致性与成本选后端，并避开默认配置的成本陷阱。

### 本章心智模型：云盘与防撞策略

**AgentStateStore 是云盘接口**：规定「存一份、取一份、版本校验」的标准动作。**各家后端是云盘厂商**：内存、JSON 文件、Redis 三种客户端、MySQL、PostgreSQL、MongoDB、对象存储。底层不同，接口相同，换存储不改 Agent 代码。
**CAS 与 LWW 是两种防撞策略**：CAS（乐观锁，靠版本号，撞了报错让你处理）与 LWW（后写覆盖，后到的直接覆盖）。决定了多实例同时改同一会话会发生什么。**但前提是后端支持版本化**：不支持版本化的后端上，FAIL 策略形同虚设。
**默认配置里有成本陷阱**：文件实现按全量写、某些后端保留策略无上限。生产前逐条核对保留与清理配置。
**怎么验证**：对同一会话并发写两次，在版本化后端上应见 CAS 冲突（FAIL 时抛异常）；换到不版本化的后端复测，冲突静默消失。差异即前提。

> 读完本章你能回答：为什么你配了 `conflictPolicy=FAIL` 却仍然后写覆盖前写？怎么选状态后端才真的安全？以及哪些默认配置会悄悄吃掉你的 LLM 成本。

### 本章路线

| 小节 | 讲什么 | 回答什么问题 |
|---|---|---|
| 20.1 | `AgentStateStore` SPI 与 12 个实现的全景 | 状态后端的接口长什么样、实现散在哪些模块 |
| 20.2 | 版本化能力的真相：default 方法与哨兵常量 | 为什么配了 `FAIL` 仍然后写覆盖前写 |
| 20.3 | CAS 语义的三段式：0、UNVERSIONED 和其他值 | `saveIfVersion` 各分支的精确行为 |
| 20.4 | 谁在消费版本化：不止 ReActAgent 一家 | 哪些写入路径会随版本化能力改变语义 |
| 20.5 | 12 个实现按版本化分两拨 | 怎么选状态后端才真的安全 |
| 20.6 | 非版本化四兄弟的结构性原因与文档口径 | 为什么介质形态决定了版本化能力 |
| 20.7 | 默认配置里的成本陷阱 | 哪些默认配置会悄悄吃掉你的 LLM 成本 |
| 20.8 | 动手：让冲突策略真正生效 | 你该怎么把前提配齐 |
| 20.9 | 你该怎么用 | 一页清单收束本章 |

### 20.1 状态后端不是"云盘厂商"，而是冲突策略的地基

先把接口本身看清楚，后面的版本化与冲突语义才有落脚点。`AgentStateStore` 是一组 KV 状态存储 SPI：`save` / `get` / `getVersioned` / `saveIfVersion`(CAS) / `list` / `delete`。框架提供了 12 个实现，分散在 core、extensions-redis、extensions-mongodb、extensions-jdbc/mysql/postgresql、extensions-oss/cos、service-common 各模块。但它们真正重要的区分不是"用哪个数据库"，而是一个布尔值，`supportsVersioning()`。

### 20.2 版本化能力的真相：一个 default 方法与一个哨兵常量

这个布尔值为什么能决定 `FAIL` 的生死？读一遍源码胜过任何文档。`conflictPolicy=FAIL` 的语义建立在 CAS 之上：它要求底层走 `saveIfVersion`，靠版本号检测冲突、撞了才报错。但**当后端不支持版本化时，`saveIfVersion` 会退化为无条件写**，于是 `FAIL` 实际变成了 last-writer-wins，冲突被静默吞掉。

`AgentStateStore` 接口的版本化能力由两段 default 代码决定：`supportsVersioning()` 默认返回 `false`；`saveIfVersion(...)` 默认实现是**直接调用 `save` 并返回 `UNVERSIONED`**。不是抛异常、不是跳过写，而是无条件落盘后报告一个"没有版本"的哨兵值。`UNVERSIONED = -1L` 同时承担两重语义：非版本化后端的常态返回值，以及版本化后端 CAS 冲突时的信号值（冲突时不写、返回它）。`getVersioned` 的 default 同理：包装普通 `get`，报告 `UNVERSIONED`。所以"配了冲突策略就安全"是个错觉的源码根源，就是这短短几行 default 方法。上层（`ReActAgent` 的 CAS 写路径、harness 的 `StateStoreActionObserver` 与 `VerificationService`）都会先判 `supportsVersioning()`，为假就走无条件 `save`，`conflictPolicy` 配什么都不会再被问到。**后端支不支持版本化，才是 `FAIL` 是否生效的地基**。这也是第 11 章"跨实例三件套"里最容易漏掉的一件。

逐个实现核对 `supportsVersioning()` 覆写的结果，每个都点名到了模块：**覆写为 `true` 的 8 个**。`InMemoryAgentStateStore`（core 的 state 包）、`RedisAgentStateStore` / `RedissonAgentStateStore` / `JedisAgentStateStore`（redis 扩展，一个模块三种客户端）、`MongoAgentStateStore`（mongodb 扩展）、`JdbcAgentStateStore`（jdbc 扩展）、`MysqlAgentStateStore`（mysql 扩展）、`PostgresAgentStateStore`（postgresql 扩展）；**未覆写、走 default `false` 的 4 个**。`JsonFileAgentStateStore`（core）、`OssAgentStateStore`（oss 扩展）、`CosAgentStateStore`（cos 扩展）、`JpaAgentStateStore`（service 层公共模块的 persistence 包）。core 里还有一个契约测试（`AgentStateStoreVersioningContractTest`）把这组语义钉死成测试用例：expectedVersion 为 0 表示 create-if-absent，为 `UNVERSIONED` 表示无条件覆盖写但仍递增版本。

default 方法讲完了"有没有版本"这个开关，接下来看开关打开时 CAS 的精确行为。

### 20.3 CAS 语义的三段式：0、UNVERSIONED 和其他值

`saveIfVersion` 的参数语义值得单独展开，因为"防撞策略"的精确行为全在这三个分支里：`expectedVersion == 0` 是**建键即加锁**。键不存在则写入版本 1，键已存在且存储版本仍为 0（典型场景是 schema 迁移回填的行）则 CAS 仍满足，仅当键存在于非零版本时报冲突；`expectedVersion == UNVERSIONED` 是**无条件覆盖**，与 `save` 等价但版本化后端会返回本次写入分配的新版本号；其余值是标准 CAS。存储版本相等才写，不等则返回 `UNVERSIONED` 且什么都不写。注意第 3 个分支的返回约定：**冲突时不抛异常，而是用返回值表达**，调用方（`ReActAgent`）据此把写入计入状态冲突统计，再交给 `ConflictPolicy` 决定 FAIL 还是合并。

还有一个容易忽略的读写配合细节：`ReActAgent` 在加载新鲜状态时，用 `supportsVersioning()` 决定报告的初始版本。版本化后端报 `0`（键不存在），非版本化后端直接报 `UNVERSIONED`。这意味着非版本化后端上**连"第 1 次写也该 CAS 失败"的保护都不存在**：`UNVERSIONED` 版本号天然满足"无条件覆盖"分支。所以"换到 JsonFile 后冲突静默消失"不是丢了一次检测，而是从读取那一刻起，整条 CAS 链路就已经被短路成 LWW 了。验证方法与 20.8 一致：同一 `(userId, sessionId)` 并发写两次，版本化后端 + FAIL 应见异常，非版本化后端两次都成功且后写覆盖。先查 `supportsVersioning()`，再怀疑并发代码。

CAS 的语义说完了，还有一个值得追问的问题：框架里除了 `ReActAgent`，还有谁在依赖这套开关。

### 20.4 谁在消费版本化：不止 ReActAgent 一家

把源码引用铺开看，`supportsVersioning` 的消费方有三个，理解它们能解释不少"为什么这里写状态没冲突"的疑问。其一是 `ReActAgent` 的状态持久化路径，前面已述。其二是 harness 的 `StateStoreActionObserver`（观测动作落库）：它显式分叉。后端不支持版本化就直接 `save`，支持才走 `saveIfVersion`；也就是说**同一份观测数据，换后端会改变落库语义**，这本身就是"后端决定防撞策略"的又一处证据。其三是 harness 的 `VerificationService`（验证报告写入）：它不仅判断布尔值，还用测试钉死了行为。`supportsVersioning()` 为真时才调 `saveIfVersion` 并处理 `UNVERSIONED` 冲突返回。另外 `WorkspaceManager` 的 javadoc 明确把路径级 `ReentrantLock` 与 `saveIfVersion` 的乐观并发区分开：进程内锁管文件路径互斥，CAS 管状态版本互斥，两者不互替。

这些消费方的共同点是：**没有一个消费方在版本缺失时抛错**。框架的态度是"优雅降级到 LWW"，这对单机开发是正确的宽容，对多实例生产则是第 11 章警告的根源。本章主干可以浓缩成一句话：版本化不是后端的"附加能力"，而是整个写入链路的**分路开关**。开关一断，`ConflictPolicy`、冲突统计、CAS 语义三样东西同时失效。

机制部分到此走完，接下来把这张 8/4 分界表变成可操作的选型依据。

### 20.5 选后端：12 个实现按版本化分两拨

有了 20.2 那份逐模块的核对结果，选型就变成按表查人：**支持版本化（8 个）**：`InMemoryAgentStateStore`(core)、`RedisAgentStateStore` / `RedissonAgentStateStore` / `JedisAgentStateStore`(extensions-redis)、`MongoAgentStateStore`(extensions-mongodb)、`JdbcAgentStateStore` / `MysqlAgentStateStore` / `PostgresAgentStateStore`(extensions-jdbc/mysql/postgresql)。**不支持、走 LWW（4 个）**：`JsonFileAgentStateStore`(core)、`OssAgentStateStore` / `CosAgentStateStore`(extensions-oss/cos)、`JpaAgentStateStore`(service-common)。

一个会坑人的细节：**`InMemory` 支持版本化，而 `JsonFile` 不支持**，光看类名恰恰猜反，必须查 `supportsVersioning()`。生产环境应选 Postgres / MySQL / Redis 这类支持版本化的后端，并配合 `SessionTurnGate` 与分布式状态配置（第 11 章）。

为什么会有这样一组反直觉的分界？四个"不支持"的实现背后有一个共同的结构性原因。

### 20.6 非版本化四兄弟的相似之处与文档的口径

四个未覆写版本化的实现（`JsonFileAgentStateStore` / `OssAgentStateStore` / `CosAgentStateStore` / `JpaAgentStateStore`）有一个共同的结构性原因值得指出：它们都把状态当成**不可版本化的整体对象**。文件是整个 JSON 文档、对象存储是一个 object、JPA 是一行实体，缺少一个天然的原子"版本列"来承载 compare-and-swap。反观 8 个版本化实现，`version` 都是存储介质的一等公民：JDBC/MySQL/Postgres 的表里有 `version` 列支撑乐观锁，Redis 的键上有版本计数，Mongo 的文档带版本字段。**介质有没有原子版本位，决定了实现能不能诚实地回答 `supportsVersioning()`**。这也解释了 20.5 那个反直觉观察：内存实现反而比文件实现"更先进"，因为 `InMemoryAgentStateStore` 给每个槽位维护了版本计数器，而 JSON 文件没有。

另一个与文档口径相关的发现：v1 的英文配置文档通篇只讲 Agent 构造参数（`maxIters`、`checkRunning`、`ExecutionConfig` 默认值等），对 `AgentStateStore` 的版本化语义只字未提；v2 的分布式集成文档倒是明确写了 `version` 列支撑 CAS、且控制面不托管 `AgentStateStore`、需自备一个后端。两份文档合起来读，恰好印证本章的判断：**状态后端的版本化能力是选型决策，不是配置细节**。文档不会替你查 `supportsVersioning()`，这张 8/4 分界表就是查完之后的结果。

选型之外还有另一类坑：不坑架构、坑钱包的默认配置。

### 20.7 默认配置里的成本陷阱

- `sessionTurnGate()` 默认 `null`：**仅进程内互斥**，跨实例并发写不挡。
- `MemoryConfig.flushTrigger=ALWAYS`：**每次调用都抽一次 LLM** 做记忆抽取，成本不可控。
- `ReactConfig`（record）`DEFAULT_MAX_ITERS=20`，但**裸 `ReActAgent.Builder` 的 `maxIters` 初值才是 10**，两个不是一回事，别混。
- `CompactionConfig.triggerMessages=50`、`keepTokensRatio=0.25`、`prune` 默认开启。
- `ModelConfig.maxRetries=3`，`ExecutionConfig` 里模型重试 3 次、工具不重试。

高频配置的完整字段字典见附录 B。

陷阱核对完了，动手环节把本章最核心的一件事真正跑通。

### 20.8 动手：让冲突策略真正生效

只把 `conflictPolicy` 设成 `FAIL` 不够，还必须满足「版本化状态后端」这个前提（`InMemoryAgentStateStore` 与 `ConflictPolicy` 在 `io.agentscope.core.state`，`ReActAgent` 在 `io.agentscope.core`）：

```java
// ProdAssistant.java
ReActAgent agent = ReActAgent.builder()
        .name("prod-assistant")
        .model("dashscope:qwen-plus")
        .stateStore(new InMemoryAgentStateStore())   // 支持版本化
        .conflictPolicy(ConflictPolicy.FAIL)
        .build();
```

`InMemoryAgentStateStore` 的 `supportsVersioning()` 覆写为 `true`，CAS 写入与 `FAIL` 分支都能走到；换成 `JsonFileAgentStateStore` 时，`saveIfVersion` 退化为无条件写，`FAIL` 就形同虚设。验证方法：用同一个 `(userId, sessionId)` 并发发起两次调用，若两次都成功且后写覆盖前写，**先查 `supportsVersioning()`，别先怀疑并发代码**。

### 20.9 你该怎么用

- 要 `conflictPolicy=FAIL` 真生效：选支持版本化的后端，否则它只是 LWW 的马甲。
- 跨实例安全：`sessionTurnGate()` 默认只挡进程内，分布式场景自己补。
- 控成本：留意 `flushTrigger=ALWAYS` 每次都抽 LLM；`maxIters` 看清是 record 的 20 还是 Builder 的 10。
- 别按类名猜版本化能力，以 `supportsVersioning()` 源码为准。

**本章出现的类型**（完整类索引见附录）：`AgentStateStore`（KV 状态 SPI，含 `saveIfVersion` CAS）、`InMemoryAgentStateStore` / `JsonFileAgentStateStore`（前者版本化、后者 LWW）、`ConflictPolicy`（OVERWRITE/FAIL/APPEND_MERGE）、`AgentState`（单 agent 运行时状态）。

---

### 本章关键类型速查

| 类型 | 职责 |
|---|---|
| `AgentStateStore` | 状态存储 SPI：save / get / saveIfVersion（CAS） |
| `ConflictPolicy` | OVERWRITE / FAIL / APPEND_MERGE |
| `InMemoryAgentStateStore` | 内存实现：支持版本化，适合测试 |
| `JsonFileAgentStateStore` | 文件实现：本地开发用，注意全量写 |
| `SessionKey` | 逻辑身份到存储路径的映射 |
| `UNVERSIONED` | 哨兵常量 -1：非版本化常态值与 CAS 冲突信号 |
| `VersionedState` | 值+版本的读取结果载体 |
| `AgentStateStoreVersioningContractTest` | 钉死 CAS 三段式语义的契约测试 |
| `StateStoreActionObserver` | 观测落库，按 supportsVersioning 分叉写入路径 |
| `VerificationService` | 验证报告写入，版本化时处理 UNVERSIONED 冲突 |

### 本章小结

本章是第 3 章「状态落库」与第 11 章「跨实例安全」的答案页：冲突策略不是配置项而是架构决策。先确认后端版本化能力，再选策略，再谈多实例。12 个实现按版本化分两拨的完整清单，是选型时的首张表。

## 第 21 章 可观测性

> **本章目标**：理解内建 OTel 追踪的三个 span 与观测的「已确认持久化边界」语义；知道哪些可观测能力是上层职责。

### 本章心智模型：仪表盘、快递单号与草稿纸

**observation 是设备仪表盘**：调用次数、耗时等指标实时显示，异常报警。**tracing 是快递物流单号**：一次对话像一票快递，下单到签收每个环节都有记录，凭 traceId 查全流程。关联键选对，跨组件才不断链。**workspace 是临时草稿纸**：运行期临时文件用完即清。
内建追踪只有三个 span：一次 Agent 调用（invoke_agent）、一次模型调用（chat）、一次工具执行（execute_tool）。这个粒度是刻意的：**观测是「确认过的持久化边界」**。工具执行完成并落库后才记录，而不是执行前乐观记录，因此观测数据不会撒谎。
上层职责的边界也在此划清：指标聚合、告警规则、成本核算、面板搭建都不内建。框架给的是可信的原始事件，不是现成的仪表盘。
**怎么验证**：给 Agent 挂上 OTel 导出，跑一次带工具调用的对话，数一数 span 树。三层结构齐了，说明内建链路通了。

可观测性最容易被当成"加几行日志"。但跨组件的问题要靠 `traceId` 一类的稳定关联键串起来，单点日志查不了全貌，而 `AgentEvent.id` 是每事件独立 UUID，恰恰不能充当这个键。框架其实已经内建了完整的追踪链路，生产要补的是三类边界外的缺口。

### 本章路线

| 小节 | 讲什么 | 回答什么问题 |
|---|---|---|
| 21.1 | 内建 OTel 追踪：三类 span 与不可绕过的产出点 | 框架给了哪些观测、从哪里产出 |
| 21.2 | span 稳定关联键 | 跨组件串链路该用哪把钥匙 |
| 21.3 | 可观测缺口（上层职责）与「确认过的持久化边界」 | 哪些要自己补、观测数据为何可信 |
| 21.4 | span 命名是一次基数控制决策 | 为什么按 span 名统计会失真 |
| 21.5 | Reactor 链路上的上下文传播 | 跨线程后 span 父子关系为何会断 |
| 21.6 | AgentTraceMiddleware 是日志观测 | 日志与 span 两种观测物如何分工 |

### 21.1 内建 OTel 追踪

先看框架已经给了什么。框架内建 OpenTelemetry 追踪：`OtelTracingMiddleware`（core 中间件）与 harness 的 `AgentTraceMiddleware` 负责 span 产出。`ChatModelBase.stream()` 被声明为 `final` 并统一包裹 `TracerRegistry.get().callModel(...)`，因此任何模型实现都绕不开这一层。这也是「`stream()` 是 final、子类只能实现 `doStream()`」这个设计的用意，把可观测做成不可绕过的约束。

`OtelTracingMiddleware` 产出三类 span：`invoke_agent <name>`（整轮回复）、`chat <model>`（模型调用，带 token 与缓存/推理用量）、`execute_tool <name>`（单次工具执行）。排查「链路断在哪」，先看这三类是否齐全，比翻日志快。

> **断代提示**：`Tracer` / `TracerRegistry` / `NoopTracer` 自 2.0.0 起标注 `@Deprecated(forRemoval = true)`，官方替代就是 `OtelTracingMiddleware`。`ChatModelBase.stream()` 仍通过 `TracerRegistry.get()` 走这层 hook（这是 `final` 方法不可绕过的约束），但新代码**不要实现或注册自定义 `Tracer`**：观测逻辑放进 `MiddlewareBase`，或直接使用 `OtelTracingMiddleware`。

span 产出的出口清楚了，接下来是把这些 span 缝回一次调用的关联键。

### 21.2 span 稳定关联键

出口之外，键的选择决定链路会不会断。追踪关联务必使用 `replyId` / `blockId` / `toolCallId`（见第 5.7 节）。`AgentEvent.id` 是每事件独立 UUID，不可作关联键。

键选对了，剩下的缺口就是上层自己的事了。

### 21.3 可观测缺口（上层职责）与「确认过的持久化边界」

框架给了产出与键，但边界之外仍有三类东西生产必须自己补：

- **降级可见性**：控制面不可达时跨节点闸门静默回落进程内，必须靠 `getStateConflictCount()` 状态冲突计数指标 + 探活控制面告警才能发现。
- **成本统计**：压缩与长期记忆抽取会调用 LLM，框架没有统一的次数/成本出口；`flushTrigger=ALWAYS` 时尤其需要。
- **协议层可观测**：默认只有 `requestId=UUID`，没有 traceId 传递与 metrics，跨系统链路要自己串。

判断标准还是那条：能挂在 `MiddlewareBase` 上的观测能力，就不要在业务代码里散落埋点。

不过「框架给的是可信的原始事件」这句话有一个源码级的依据，值得单独看清。观测是「确认过的持久化边界」。`ActionObserver` 的注释只有一句，但很重：**Acknowledged persistence boundary, not a best-effort telemetry callback**。`CONTEXT_KEY = "agentscope.action.observer"` 与 `EVENT_NAME = "action_observation"` 是把它挂进上下文与事件流的固定键。

`ActionObservation` 有六态：STARTED / RETURNED / FAILED / DENIED / SUSPENDED / INTERRUPTED。源码特别写明 **RETURNED is not a business success verdict**，它只表示工具返回了结果，业务是否成功要另判；把 RETURNED 当成功计数，会把拒绝、挂起与错误一起算进成功率。映射在 `ActionObservations` 里：挂起→SUSPENDED，DENIED→DENIED，INTERRUPTED→INTERRUPTED，ERROR→FAILED，其余→RETURNED。`ActionObservationException` 更明确要求不要把它转成可重试的工具结果。

本章出现的类型：`ActionObserver`（工具执行生命周期的"已确认持久化边界"；record(ActionObservation, ToolResultBlock)）、`ActionObservation`（单次执行尝试的生命周期事实，六态 + evidenceBinding）、`ActionObservations`（框架工具路径自动调用的观测装配器）、`ActionObservationException`（观测未被确认，明确不可转成可重试工具结果）、`Tracer` / `TracerRegistry` / `NoopTracer`（旧全局追踪接口，2.0.0 起 forRemoval，改 OtelTracingMiddleware）、`OtelTracingMiddleware`（正式 OTel 追踪中间件：invoke_agent / chat / execute_tool 三个 span）。完整类索引见附录。

机制与缺口都交代完，下面三节是三个反直觉的实践结论。第 1 个关于 span 命名。

### 21.4 span 命名是一次基数控制决策

反直觉的一点：`execute_tool` 的 span 名并不等于工具名。`OtelTracingMiddleware` 的 `onActing` 里，span 名取的是**第 1 个**工具名，多工具批次追加 `"(+N more)"`。源码注释写明这是为了封顶基数（cap cardinality），完整的工具名列表放进 `gen_ai.tool.name` 属性、逐个 `toolCallId` 汇总进 `gen_ai.tool.call.id`。如果你在监控里按 span 名统计每个工具的耗时，并行批次会被合并计数；要按工具拆分，得基于属性而不是 span 名聚合。

三类 span 的属性都遵循 GenAI 语义约定：`invoke_agent` 带 `gen_ai.agent.name` / `gen_ai.agent.id` / `gen_ai.request.messages.count`，并在事件流中出现顶层 `AgentStartEvent`（`source == null` 且有 `replyId`）时补一个 `agentscope.agent.reply_id`。这正是第 5 章的 `replyId` 关联键被写进 span 属性的入口，也就是说「按模型回复分组」在 OTel 后端可以直接用这个属性做。`chat` span 从 `ModelCallEndEvent` 的 usage 提取六个 token 属性：输入、输出、缓存创建、缓存读取、推理输出，外加一个 GenAI 约定尚未定义、框架自定义的 `agentscope.usage.tool_use_prompt_tokens`。21.3 说的「成本核算无统一出口」在这里要修正一半：**单次模型调用的 token 数是有 span 属性出口的**，缺的是跨轮聚合与压缩/记忆抽取这类框架内部调用。

怎么验证：给 span 导出配一个 OTLP 后端，跑一次多工具并行请求，观察 `execute_tool` 的名字是否出现 `(+N more)` 后缀，再核对 token 属性与模型返回的 usage 是否一致。

### 21.5 Reactor 链路上的上下文传播：构造时机决定生效范围

第 2 个反直觉结论：`OtelTracingMiddleware` 挂上中间件链不等于 span 父子关系就对了。跨 Reactor 异步跳线程时，OTel 的 ThreadLocal 上下文会丢，父子 span 可能全部变成孤儿。框架的解法是借助 OpenTelemetry 的 Reactor instrumentation（`ContextPropagationOperator`）：中间件构造时向 Reactor 注册一次 JVM 级 hook（`hookRegistered` 用 volatile + synchronized 保证只注册一次），让后续装配的每个操作符都携带 OTel 上下文。注意代价：**注册前已装配的链路不会被包裹**。所以它必须尽早构造，放在应用启动路径上而不是第 1 次请求时。

每个 hook 里先 `Flux.deferContextual` 拿到 Reactor ContextView，再调 `ContextPropagationOperator.getOpenTelemetryContextFromContextView` 解析父上下文，解析失败回落 `Context.current()`（ThreadLocal）。这解释了「先看 Reactor Context、再看 ThreadLocal」的双保险设计。另一个实用细节：无参构造走 `GlobalOpenTelemetry` 且是**惰性**读取。SDK 可以在中间件构造之后才注册；而传 SDK 实例的构造函数不注册全局、生命周期归调用方所有。当没有配置任何 OTel SDK 时，每个 hook 直接短路，开销接近于零。也就是说默认挂着它不配导出器，不会有可感知成本。

怎么验证：在 `onAgent` hook 内打日志对比 `Context.current()` 是否为有效 span 上下文；或故意把中间件改成请求时才 new，观察 chat 与 invoke_agent 是否失去父子关系。

### 21.6 AgentTraceMiddleware 是日志观测，别当 span 用

第 3 个反直觉结论：harness 的 `AgentTraceMiddleware` 与 `OtelTracingMiddleware` 是**两种不同的观测物**，不是重复实现。前者不产出 span，而是 SLF4J 结构化日志：INFO 档打简明摘要（输入消息数、模型名、工具 id/name；工具结果只报长度 `result_len`，模型文本与最终回复截到 120 字符），DEBUG 档才追加完整输入文本（200 字符）、工具参数与结果文本（各 500 字符）。它的价值在于人读：排查「模型为什么没调工具」时，POST_REASONING 会显式打出 `empty completion (no text, no tool call) — ReAct loop will terminate`，把一个容易误读成「正常无输出」的情况点名。

一个值得借鉴的实现决策：POST_ACTING 不是从上下文尾部反查，而是从流经中间件的 `ToolResultStartEvent` / `ToolResultTextDeltaEvent` / `ToolResultEndEvent` 逐个累积。源码注释解释了原因：上下文的 append 发生在流完成**之后**，反查会漏掉成功执行的工具；观察事件则每个工具都能确定性捕获。这再度印证第 5 章的结论：事件流是完整真相，事后查状态只是投影。POST_CALL 也有一个防误报逻辑：若末尾一条 assistant 消息携带 `ToolUseBlock`（回合终止在工具调用轮），不把它当作最终回复，而是显式打出「ended on a tool-call turn with no final text reply」。

两者怎么配合：`OtelTracingMiddleware` 给机器（后端检索、告警），`AgentTraceMiddleware` 给人（临时排障、DEBUG 档看细节）。生产可以同时挂，但别把日志当 trace 检索源。日志没有稳定的树形结构。

---

### 本章关键类型速查

| 类型 | 职责 |
|---|---|
| `OtelTracingMiddleware` | 正式追踪方案：invoke_agent / chat / execute_tool |
| `ActionObserver` | 工具执行生命周期的已确认持久化边界 |
| `ActionObservation` | 单次执行尝试的事实：六态状态 + 证据绑定 |
| `ActionObservations` | 框架工具路径自动调用的观测装配器 |
| `Tracer` | 旧全局追踪接口：已废弃 |
| `TracerRegistry` | 旧全局注册器：已废弃，影响全 JVM Reactor |
| `ContextPropagationOperator` | OpenTelemetry Reactor instrumentation：OTel 上下文跨 Reactor 操作符传播，被 OtelTracingMiddleware 使用 |
| `AgentTraceMiddleware` | harness 日志型观测：INFO/DEBUG 两档、事件触发的 POST_ACTING |
| `ModelCallEndEvent` | chat span 的 token usage 属性来源 |

### 本章小结

本章两个结论值得画线：其一，追踪的正确姿势是中间件而非全局注册器（旧接口已废弃且影响全 JVM）；其二，观测语义是「确认过的持久化边界」。宁可晚一点、不可假数据。第 23 章体检表的「可观测」一条，验收标准就来自这里。

## 第 22 章 安全与身份：身份和鉴权是两个词、两层实现

> **本章目标**：分清身份注入与鉴权两层：知道框架在哪些入口有官方扩展点、哪些没有，以及缺失项该落在哪一层。

### 本章心智模型：工牌与安检

**身份是工牌**：证明「你是谁」。来自渠道登录态、协议请求头或控制面注册信息。**鉴权是安检**：决定「你能做什么」。权限模式、工具白名单、资源边界。两个词、两层实现，混谈会把安全方案做漏。
身份注入有**三个官方扩展点**：AG-UI 的请求体解析、渠道的身份解析器、控制面的框架适配契约。**Chat Completions 与 A2A 名片获取没有**。要么替换内置 Bean，要么在网关层做，框架不会替你做。
缺失项的归属判断用第 24 章的二分法：框架有意不为的（身份来源与业务形态强相关）落上层；框架确实缺失且任何 Agent 应用都需要的（如统一鉴权钩子）才考虑下沉。先二分，再动手。
**怎么验证**：对每个入口回答「无凭据请求会以什么身份执行」。答不出或答出「共享身份」，该入口就没接身份。

> 读完本章你能回答：为什么 Chat Completions / A2A 没有官方身份扩展点？把"框架没做鉴权"当成缺陷去框架里找替代，会犯什么错？以及多租户/配额/限流/审计该谁来做。

### 本章路线

| 小节 | 讲什么 | 回答什么问题 |
|---|---|---|
| 22.1 | 工牌（身份）与安检（鉴权）的区分 | 两层各自的职责边界在哪？ |
| 22.2 | 身份注入的三个官方扩展点 | 哪些入口有 resolver？ |
| 22.3 | 鉴权与缺失项的归属二分 | 「框架没做鉴权」是缺陷吗？ |
| 22.4 | resolver 契约的真实形状 | 这个接口到底承诺了什么？ |
| 22.5 | 权限引擎的六层判定与不可变快照 | `PermissionEngine` 是白名单吗？ |
| 22.6 | Chat Completions 无身份扩展点的源码证据 | 口子是难找还是不存在？ |
| 22.7 | 你该怎么用 | 接身份、做鉴权、补缺失各怎么做？ |

### 22.1 工牌与安检是两回事

先建立本章的全部分类骨架。后面每一节都挂在这条分界线上。**身份注入**解决"这次调用是谁"，由 resolver 或 Controller 解析出来交给框架；**鉴权/授权**解决"他能不能做"，是框架**有意不为**，由应用侧安全层决定。多租户 / 配额 / 限流 / 审计则是内核**确实缺失**，只能上层实现。默认 `CORS *` 意味着"大门敞开"：所有 starter 的自动配置都没有 Security 条件。这个默认同样可以读作有意为之：框架定位是嵌入任意宿主应用的库，若默认带 Spring Security 强约束，每个宿主都被迫接受框架的安全策略。安全归应用栈，代价是默认端点不设防。它属于第 24 章"有意不为"而非缺陷。

### 22.2 身份注入：三个官方扩展点，Chat / A2A 没有

分清了两层，先看身份层框架在哪些入口留了口子、哪些没留：

- **AG-UI**：`AguiRuntimeContextResolver`，被 `ObjectProvider.getIfAvailable()` 自动消费，每次请求入口解析。
- **IM 渠道**：`ChannelRuntimeContextResolver`，同构于 AG-UI。
- **Chat Completions / A2A**：**无 resolver**，只能替换 `ChatCompletionsController` Bean 或换 Controller，在其中自建用户上下文。

### 22.3 鉴权与缺失项：先二分，别乱找

身份层看完了口子在哪，现在看鉴权层与缺失项怎么归位。一句话判据：需求是"把已有身份传给框架"→ 找 resolver；需求是"决定谁能调用"→ 去上层安全层，别在中间件里临时塞鉴权。

最易踩的误判，是把"框架没做鉴权"当成待补缺陷。它其实是**明确移交应用层的有意不为**；当成"确实缺失"去框架里找替代实现，会白等，或自研一套本不该有的平行机制。所有 Web 协议 starter 的 autoconfig 无任何 Security 条件，交给上层 Spring Security 补齐；叠加 AG-UI 默认 `corsAllowedOrigins="*"`，直接暴露默认端点等于公网可读写。多租户、配额、限流、审计则属于**确实缺失**（内核无 token / 请求计数、无审计事件），只能上层实现，对照第 24 章的归属二分，每一项都要归到正确的一侧。

### 22.4 resolver 契约的真实形状：可返回 null 的函数式接口

上面列了两个官方 resolver，现在拆开看它们的契约到底承诺了什么。两个 resolver。AG-UI 的 `AguiRuntimeContextResolver` 与渠道侧的 `ChannelRuntimeContextResolver`。共同契约比「身份解析器」这个名字暗示的更窄也更诚实：它是一个 `@FunctionalInterface`，方法签名是「请求上下文 → `RuntimeContext` 或 **null**」。返回 null 不是错误而是合法路径，表示「本次请求没有要附加的东西」。这个形状决定了它的定位：resolver 只做**附加**（tenant 信息、追踪数据、工具依赖），不做裁决。它没有「拒绝这个请求」的出口，拒绝属于上层安全层，这正是「工牌与安检分离」在接口设计上的体现。

还有一个容易被忽略的优先级规则写在 `AguiRuntimeContextResolver` 的注释里：AG-UI 的运行时元数据由协议适配器提供，**优先于 resolver 返回的冲突值**。也就是说 resolver 不能用来改写协议层已经确定的会话归属，只能补充协议看不见的东西。另一个设计细节是请求参数用通配符类型 `AguiRuntimeContextRequest<?>`。原生请求类型与传输层绑定，resolver 需要原生对象时要通过 `getNativeRequest()` 取出再 `instanceof` 窄化。接口本身不知道你用的是 WebFlux 还是 MVC，这份知识被刻意推给了实现者。

怎么验证：写一个永远返回 null 的 resolver 挂到 starter 上，请求应正常执行且不报错；再写一个返回带自定义属性的 `RuntimeContext` 的实现，在工具里通过上下文读出该属性。两个用例通过，说明你挂在正确的扩展点上。

### 22.5 权限引擎不是白名单：六层判定顺序与不可变快照

身份层讲完了，转到鉴权层的核心实现。把 `PermissionEngine` 当「工具白名单」实现是常见误读。它的 `checkPermission` 是一条**固定优先级的六层流水**：工具级 deny 规则最高；然后是 ask 规则；第 3 层是绕不开（bypass-immune）的工具自身检查。EXPLORE/ACCEPT_EDITS 模式下的只读判定、危险路径检查、以及工具自己的 `checkPermissions`；第 4 层才是 allow 规则；第 5 层 `BYPASS` 模式兜底放行；末尾默认 ASK。注意在 `DONT_ASK` 模式下这个默认会转成 **DENY**，因为没有用户可问。顺序本身就是语义：deny 压倒一切、工具安全检查压倒 allow 规则。你不能用一条 allow 规则越过危险路径检查。第 3 层还有一个细节：工具返回 ASK 且理由含 "safety" 时会附上 `generateSuggestions` 生成的建议规则，供确认界面引导用户。

第 2 个源码事实回应了并发顾虑：引擎构造时把 `PermissionContextState` 里的 allow/deny/ask 三张规则表**深拷贝**为自己的可变内部表，原上下文永不被修改；运行期扩展用 `addRule`，按 `PermissionBehavior` 路由进对应表，`PASSTHROUGH` 不存储（它只表示「交给引擎继续判」）。对外读取则全部返回不可变快照。这意味着两个引擎实例互不干扰，规则修改不会泄漏回上下文。但也意味着引擎创建后对原上下文的规则变更不感知，长生命周期引擎要自己处理刷新。

怎么验证：构造一个带 deny 规则和 allow 规则、指向同一工具的 `PermissionContextState`，调 `checkPermission` 断言得到 DENY；再在 `DONT_ASK` 模式下对一个无规则工具断言得到 DENY 而非 ASK。

### 22.6 Chat Completions 无身份扩展点：源码里没有留口子，不是口子难找

22.2 里说过 Chat Completions 没有官方身份扩展点，现在给出源码级的证明。这在源码里是可验证的**结构事实**而非文档省略：对照 AG-UI starter，`ChatCompletionsController` 的构造器注入清单里只有 `ObjectProvider<ReActAgent>`、消息转换器、响应构建器、流式服务、工具转换器。**没有任何 resolver 类型的 `ObjectProvider`**。AG-UI 自动配置会在运行时 `getIfAvailable()` 消费一个 resolver Bean，Chat 侧的自动配置里根本不存在这个消费点。想注入身份，单一路径是整体替换这个 Controller Bean 或自己写 Controller。这正是「替换内置 Bean」的准确含义：不是配置项缺失，是扩展点在代码结构上就不存在。

这与它的「100% 无状态」契约（第 15 章）互为因果：服务端不存会话、每次请求由客户端携带完整历史、每请求新建 agent 实例，身份没有可挂靠的会话概念，只能随请求重解析。框架不猜测你的身份来源在哪，于是干脆不提供猜测的钩子。与之相对，服务层文档里的 Vault 是**另一类**东西：它保存 Agent 访问外部工具（MCP 连接）的凭据，按 `defaultVaultIds` 或 Session 级 `vaultIds` 挂载，凭据类型含 bearer、OAuth、环境变量替换与通用密钥，且明确与调用 Service API 的用户 token 分开管理。一句话区分：**Vault 解决「Agent 以什么凭据访问外部系统」，resolver 解决「这次调用以什么用户身份进入框架」**。把 Vault 当成用户身份注入点，会同时漏掉两层安全。

怎么验证：在 Chat Completions 自动配置类里搜 resolver 相关注入（不会有）；再检查无凭据请求的执行身份。如果每次请求都以共享 agent 实例的身份执行且无法区分调用者，就是没接身份，按第 24 章二分这是应用层职责。

### 22.7 你该怎么用

机制全部讲完，最终落到动手路径上。

- 接身份：AG-UI / IM 用官方 resolver；Chat / A2A 替换 Controller 自建上下文。
- 做鉴权：上层 Spring Security 补，别在中间件里塞。
- 补缺失：多租户 / 配额 / 限流 / 审计在应用侧实现，框架不提供。
- 对照 24.1 二分：每项都归到"有意不为"还是"确实缺失"的正确一侧。

**本章出现的类型**（完整类索引见附录）：`CredentialBase` / `ChannelRuntimeContextResolver`（身份扩展点）、`AguiRuntimeContextResolver` / `ThreadSessionManager`（AG-UI 侧）、`FrameworkAdapter`（控制面侧）、`PermissionMode` / `PermissionBehavior` / `PermissionContextState`（鉴权侧）。

---

### 本章关键类型速查

| 类型 | 职责 |
|---|---|
| `AguiRequestBodyParser` | AG-UI 请求体解析（身份注入钩子的落点） |
| `ChannelRuntimeContextResolver` | 渠道侧身份解析扩展点（与 AG-UI 同构） |
| `FrameworkAdapter` | 控制面侧的身份与适配契约 |
| `ThreadSessionManager` | AG-UI 服务端会话归属 |
| `PermissionMode` | 鉴权侧：权限模式 |
| `PermissionBehavior` | 鉴权侧：判定行为 |
| `AguiRuntimeContextResolver` | AG-UI 请求级 RuntimeContext 附加点，可返回 null，协议元数据优先 |
| `PermissionContextState` | 权限规则与模式的会话级持久化状态 |

### 本章小结

本章把散落在第 15、17、18 章的身份话题收拢成一张两层的表：工牌（身份）三个官方扩展点 + 两处缺口，安检（鉴权）挂在权限引擎与工具白名单上。安全方案从这张表开始，才不会漏入口。

## 第 23 章 可靠性陷阱与最佳实践：上线前先逐条体检

> **本章目标**：把全书十大反直觉事实当作上线体检表；能按症状反查根因，而不是按章节顺序翻书。

### 本章心智模型：上线体检

本章不是零散补丁，是**一次体检**：把前面各章的反直觉事实收拢成两张表。十大事实（每条都标注了出处在哪一章）与生产实施清单（按优先级排序：先 CAS，再跨实例，再超时 / 鉴权 / 成本 / 可观测）。
体检的用法是**按症状反查**：状态被静默覆盖回第 3 章、跨实例并发回第 11 章、挂起项丢不回来回第 9 章、记忆无限膨胀回第 6 章、观测缺位回第 21 章。症状到章节的映射就是全书的索引。
清单的顺序也是修复顺序：CAS 不先做，跨实例闸门做了也白做；身份不先接，鉴权配得再严也拦不住冒名请求。
**怎么验证**：拿清单逐条过自己的应用，能给出「已做 / 未做 / 不适用」三态结论并附证据的条目过半，才算体检完成。

> 读完本章你能回答：哪些默认不安全项是"编译不报错、规模上来才暴雷"？出问题时怎么不按章节、按症状反查？以及生产清单的优先级到底是什么。

### 本章路线

| 小节 | 讲什么 | 回答什么问题 |
|---|---|---|
| 23.1 | 体检总述：三类默认风险与静默降级 | 为什么"跑通"不等于"可以上线" |
| 23.2 | 优雅停机的两个反直觉默认 | SIGTERM 之后系统到底怎么停 |
| 23.3 | 装配校验的两档强度 | 哪些漏配在启动就炸，哪些只打 warn |
| 23.4 | CAS 的生效条件 | 配了 `FAIL` 为什么还在 LWW |
| 23.5 | 溢出恢复与压缩失败的静默路径 | 记忆膨胀的早期症状长什么样 |
| 23.6 | 十大反直觉事实（体检指标） | 全书哪些默认行为最反直觉 |
| 23.7 | 生产实施清单 | 上线前按什么优先级逐项配 |
| 23.8 | 按症状反查 | 出了问题怎么不翻书直接定位 |
| 23.9 | 本章的使用方法 | 怎么把体检表用进结业设计 |

### 23.1 不是零散补丁，是一次体检

先看体检在查什么：默认不安全项大多"编译不报错、测试不报错、只有规模上来才暴雷"，必须主动配，不能等测试发现。三个默认值正好对应三类风险：`OVERWRITE`（状态）、`sessionTurnGate()` 默认 `null`（并发）、`flushTrigger=ALWAYS`（成本）。

最隐蔽的是**静默降级**：控制面不可达、后端不支持版本化时，系统不会报错，只会悄悄退回不安全的行为。这类问题只能靠指标发现，不能等异常。所以"功能跑通 = 可以上线"是个错觉，跑通证明链路通，不证明并发正确、身份可信、成本可控，这几项都要单独验收。接下来四节把四个最容易漏验的机制点逐一展开。

### 23.2 优雅停机：默认是"无限等待"，中断信号只在阶段边界生效

第 1 个机制点是停机。官方上生产文档只给了 `GracefulShutdownManager`（默认注册 JVM hook）一句话，但默认配置里藏着一个反直觉点：`GracefulShutdownConfig.DEFAULT` 的 `shutdownTimeout` 是 `null`。语义是**无限等待**，不是"给个合理默认值"。也就是说，容器编排发出 SIGTERM 后，`GracefulShutdownManager` 进入 `SHUTTING_DOWN` 状态，`awaitTermination` 会一直阻塞到所有活跃请求自然结束；如果有一个请求卡在慢工具调用上，pod 会一直杀不掉，直到被强制 SIGKILL。生产体检时这条要单独验收：显式 `setConfig(...)` 设一个正的 `shutdownTimeout`（构造器校验必须大于零或为 null），并且把编排的 `terminationGracePeriodSeconds` 配成大于这个超时。为什么默认无限等待？语义是"宁可被编排强杀，也不主动丢进行中的请求"：短超时意味着框架主动打断未完成请求，输出与状态都成残次品；无限等待把打断权交给编排层（SIGKILL + 宽限期），该等多久由更懂业务的运维决定。这也解释了为什么体检项要求两个超时成对配置。框架的超时必须小于编排宽限期才有意义。

第 2 个反直觉点在信号传播链上。`GracefulShutdownMiddleware` 对 `onReasoning` / `onActing` 的处理是 `doOnComplete` 里才调 `interruptIfShuttingDown`。即**推理和执行阶段允许完整跑完，中断发生在阶段边界的安全点**，输出 token 不浪费。只有当监控线程发现超过 `shutdownTimeout` 时，`enforceTimeoutAndInterrupt` 才会发出 `shutdownTimeoutSignal` 并对每个活跃请求强制打断，随后逐个 `saveState()`（`AgentState` 上带 `shutdownInterrupted` 标记）。此外，活跃请求按每次调用的 `requestId`（UUID）登记而不是按 agent id，一个 agent 实例并发服务多个 `(userId, sessionId)` 时各自独立追踪、独立打断。按 agent id 登记会让一次调用的完成注销另一次进行中的调用。恢复侧靠 `checkAndClearShutdownInterruptedForState` 读标记并对输入去重。

**怎么验证**：发一次 SIGTERM 看日志里是否出现 "Graceful shutdown initiated, N active request(s), timeout=..."；不设超时时 timeout 应打印 "infinite"；再人为挂住一个工具调用，观察 pod 是否无限期不退出。这个现象本身就是体检未通过的信号。

### 23.3 装配校验的两档强度：有的抛 IllegalStateException，有的只打 warn

停机之外，另一类隐患藏在装配阶段的校验强度里。上生产文档提到 builder 会"在你漏配时直接抛 `IllegalStateException`"，但没说清校验是**分档**的。源码里关键判定是 `HarnessAgent.isLocalSession`：状态后端是 `JsonFileAgentStateStore` 或 `InMemoryAgentStateStore` 即视为"本地会话"。首档是 fail-fast：`filesystem(RemoteFilesystemSpec)` 配合本地后端时，`build()` 直接抛 `IllegalStateException`，错误信息明确要求换 `RedisAgentStateStore` 之类的分布式实现或用 `.distributedStore(...)`。在多副本部署里这是故意设计，防止 agent 状态被留在单个 pod 的本地磁盘。次一档是静默降级：`SandboxFilesystemSpec` 配本地后端时 `build()` 正常通过，只打一条 "[harness] Sandbox mode is using a local AgentStateStore..." 的 warning。分档的依据是数据性质：会话状态是生产数据、丢了不可重建，所以 fail-fast；沙箱内容被框架视为可重建的临时产物（依赖重装、文件重生成），所以只 warn。强度跟着数据价值走，不是任意分档。

这个分档本身就是体检项：抛异常的配置会被 CI / 启动冒烟测试拦住，而**只打 warn 的配置会一路进生产**。沙箱状态不跨 JVM 恢复、不跨实例共享，pod 重启后依赖安装和生成文件全部丢失，且没有任何运行时报错。上线体检时对沙箱模式要专门去看启动日志里有没有这条 warning，而不能依赖"能启动 = 配置正确"。这也呼应 23.1"静默降级只能靠日志/指标发现"的判断。

**怎么验证**：本地起一个沙箱模式 + 默认状态后端的实例，确认启动日志含这条 warning；再切 `distributedStore` 后重启动确认 warning 消失。把该 warning 加进部署巡检的正则检查，就是最便宜的验收。

### 23.4 CAS 不是总在生效：supportsVersioning() 决定整个冲突策略是否存在

校验过了启动关，另一类隐患在运行期的状态写路径上。23.7 的清单第 1 条说"后端不支持版本化时 CAS 整体退化成 LWW"，源码依据在 `ReActAgent` 的状态 CAS 写路径：首行就是 `if (!stateStore.supportsVersioning() || expectedVersion == UNVERSIONED)`。不满足时走**无条件直写**，`ConflictPolicy` 的整个 switch（含 `FAIL` / `APPEND_MERGE` 分支）根本不会到达。也就是说，`conflictPolicy=FAIL` 只在"后端支持版本化 **且** 本地持有期望版本"两个条件同时成立时才有效；换了一个不支持版本化的后端，配置读起来还是 `getConflictPolicy()==FAIL`，行为却已经是 last-writer-wins，且不抛任何异常。

冲突真正发生时，计数走 `stateConflictCount.incrementAndGet()`，然后按策略分支：`OVERWRITE` 用 `UNVERSIONED` 版本号强制覆盖；`APPEND_MERGE` 重新读基线做合并，合并写再冲突才抛 `ConcurrentSessionModificationException`。注意官方文档的一个细节：支持 versioning CAS 的后端包括 Redis / Postgres / MySQL / **InMemory**，而文件系统后端不在其中。所以"本地开发一切正常"和"上了 Redis 才开始有 CAS"是同一份代码的两种行为，本地测试根本覆盖不到冲突分支。优雅停机时的状态保存也有独立的 CAS 检查：保存因并发修改被跳过时打 warn 日志（"Shutdown state save skipped due to concurrent modification"）并计数。

**怎么验证**：调用 `getStateConflictCount()` 做告警指标（23.7 的清单里已有这条）；更根本的是在启动时断言 `getStateStore().supportsVersioning()` 为 true。这个断言一行就能把"配了 FAIL 却在 LWW"的整类问题拦在部署前。

### 23.5 溢出恢复靠错误字符串匹配，压缩失败被吞成空结果

末尾一个机制点是记忆侧的静默失败。第 6 章讲了压缩触发，但上生产真正会踩到的是**压缩没来得及救场**的路径。`CompactionMiddleware` 有一个 `overflowRecovery()` 包装：模型调用抛错时若 `isContextOverflowError` 判定为上下文溢出，就用 `triggerMessages(1)` / `keepMessages(1)` 的强制配置在同一执行内重压缩重试。反直觉点有两个。其一，判定方式是**对 `error.getMessage()` 的小写串做子串匹配**。`context_length_exceeded`、`token limit`、`too many tokens`、`reduce the length` 这类短语。换一家 provider、或者 provider 改了报错措辞，匹配落空，溢出错误原样上抛，恢复机制等于不存在。框架为什么只能靠字符串匹配？各家 provider 的溢出错误没有标准化错误码，仅有的跨 provider 共同点是错误消息措辞。没有协议标准时的兜底手段，脆弱是它的天性。其二，这套恢复只在 `agent.sessionLogEnabled()` 时启用；会话日志关掉的应用，溢出兜底也跟着关了。

另一个静默点在压缩主路径：`compactIfNeeded` 的 `onErrorResume` 会把压缩失败吞成 `Optional.empty()`，只打一条 warn（"Compaction failed; final request budget validation still applies"），然后拿未压缩的原始历史继续请求。直到最终的预算校验把它拦下或 provider 报错。所以"记忆无限膨胀"的早期症状不是异常，而是日志里反复出现的这条 warn；等它升级成用户可见的错误，往往已经错过了最好排查的时机。体检时把这条 warn 纳入日志告警，比等 `ContextBudgetExceededException` 更早发现问题。

**怎么验证**：在测试里 mock 模型返回消息里含 "context_length_exceeded" 的异常，确认触发强制压缩重试；再改成不含这些短语的报错文案，确认恢复不触发。两个用例都过，才算理解了这套机制的边界。

### 23.6 十大反直觉事实（本书全篇的体检指标）

四个机制点走完，机制层的认知就齐了。把它们连同全书各章的反直觉默认值收拢成一张体检指标表：

1. 默认 `OVERWRITE` 静默吞并发冲突：`supportsVersioning()=false` 时 CAS 整体退化成 LWW。
2. 串行闸门无超时/上限/信号：慢调用让同会话后续在框架内无限排队。
3. `maxIters` 触顶是降级摘要而非失败：编排层勿误判异常。
4. 中间件只对 ReActAgent 体系生效：`UserAgent` / `A2aAgent` / `RemoteSubagentStub` 不走中间件链。
5. schema 每轮实时生成，非构造期快照：依赖快照会得过期工具面。
6. `SchemaOnlyTool` 永远 suspend：无外部接管必然挂起。
7. MCP 无自动重连：断线需上层重建。
8. core 记忆 / RAG 已标待移除：`AutoContextMemory` 整体移除、压缩走 harness；RAG 仍以可选扩展提供但标记 `forRemoval`，新代码不应再依赖。
9. `sessionTurnGate()` 默认 `null`：不装配跨实例互斥不成立。
10. CORS 默认 `*` 且无鉴权：必须上层加 Security。

### 23.7 生产实施清单（优先级：先 CAS，再跨实例，再超时/鉴权/成本/可观测）

有了指标表，接下来是按修复顺序排好的实施清单：

- [ ] 接入**支持版本化**的状态后端（Postgres / MySQL / Redis），使 CAS / 冲突策略真正生效。
- [ ] 装配 `SessionTurnGate` 并设 `conflictPolicy=FAIL`（跨实例会话并发正确性）。
- [ ] 自建设备超时 / 限流，兜住串行闸门"无限排队"。
- [ ] 把 `MemoryConfig.flushTrigger` 从 `ALWAYS` 改为阈值触发，控制 LLM 抽取成本。
- [ ] 实现 `AguiRuntimeContextResolver` / `ChannelRuntimeContextResolver` 注入身份；Chat Completions / A2A 自建身份。
- [ ] 上层 Spring Security 对所有协议端点加鉴权，关闭 `corsAllowedOrigins=*`。
- [ ] 为关键中间件（记忆 flush、技能策展、HITL 中断）补充超时与监控。
- [ ] 多实例部署下，确认控制面可达性监控 + `getStateConflictCount()` 告警。

### 23.8 按症状反查，而不是按章节顺序

清单配完之后，真正的体检用法是上线后出问题时按症状反查。读者往往不记得"这是第几章"，按症状反查比顺着目录翻更快，下面每条都给出该查的默认值与出处，也可以当作读 24.6 结业设计题之前的收尾自检。

- **两个请求互相覆盖状态**：查 `supportsVersioning()` 是否为 true、`conflictPolicy` 是否设成 FAIL（第 20 / 11 章）。
- **跨实例并发没被拦**：查 `sessionTurnGate()` 是否仍为 null、控制面有没有静默降级（第 11 / 17 章）。
- **工具「看起来没执行」**：排除权限第 3 层短路与 `SchemaOnlyTool` 挂起（第 9 章）。
- **事件拼不成一回合**：多半误把 `AgentEvent.id` 当成了关联键（第 5 章）。
- **追踪链路缺一段**：查是否走了不经过中间件链的远程桩、`Tracer` 是否用了废弃实现（第 3 / 16 / 21 章）。
- **成本突然升高**：看 `flushTrigger` 是否仍是 ALWAYS、模型重试有没有叠加（第 20 / 6 章）。
- **模型配置不生效**：按扩展是否在 classpath、provider 前缀与环境变量是否一致排查（第 2 / 6 章）。

七条症状指向同一处：出问题的都是没改的默认值，不是调错的 API。这也解释了本章为什么反复强调主动配置，跑通只证明链路可用，不证明默认行为适合你的部署规模。

### 23.9 你该怎么用

收尾是把体检表用起来：把本章当体检表，而不是补丁清单。拿 24.6 的结业设计题逐问写出"依据哪条默认行为"，**答不出依据的那一问，就是还没验到的项目**。第 24 章会把这些项归到同一条装配主线上。

**本章出现的类型**（完整类索引见附录）：`ConflictPolicy`、`PeriodicGate` / `LocalPeriodicGate` / `StoreBackedPeriodicGate`、`ActionObservation`（含 `ActionObservationException`）、`OtelTracingMiddleware`、`SandboxException`、`CompositeAgentException`。

---

### 本章关键类型速查

| 类型 | 职责 |
|---|---|
| `AgentStateStore` | 体检第 1 条：版本化后端与 CAS |
| `ConflictPolicy` | 体检第 1 条：冲突策略 |
| 自建 `SessionTurnGate` | 体检第 2 条：跨实例闸门由应用实现并接线 |
| `CompactionConfig` | 体检第 4 条：记忆膨胀 |
| `OtelTracingMiddleware` | 体检第 5 条：可观测 |
| `PermissionMode` | 体检第 6 条：鉴权 |
| `GracefulShutdownManager` | 全局停机生命周期与活跃请求追踪（单例，JVM hook） |
| `GracefulShutdownConfig` | 停机超时配置，默认无限等待 |
| `ConcurrentSessionModificationException` | APPEND_MERGE 合并再冲突时抛出的并发修改异常 |
| `ContextBudgetExceededException` | 最终请求预算校验失败的异常 |

### 本章小结

本章是全书的应用层收口：机制都在前面讲完了，这里只剩纪律。建议把十大反直觉事实打印出来贴在工位。它们中的每一条，都对应一类生产事故。下一章讲怎么从「避开这些坑」走向「设计出自己的平台」。

## 第 24 章 精通：从使用者到框架设计者

> **本章目标**：具备裁决能力归属、从源码核实默认行为、独立设计一套 Agent 应用的能力。

### 本章心智模型：从修车的人，到设计车的人

- **会用 = 会开车**：知道怎么调 API、怎么配参数，能在正常路径上跑通。
- **用对 = 会修车**：知道默认值是什么、哪里会静默降级、出问题时按症状反查。
- **精通 = 会设计车**：面对一个新能力，先裁决它该放框架还是应用层，再决定仅有的实现位置，并能从源码核实每一条断言。

前 23 章把前两层补齐，这一章只做第3件事：**把"怎么判断"变成可复用的判据**，而不是再教一遍"怎么用"。

**最该先懂的三件事**

1. 归属判断必须先二分："框架有意不为"（接线/配置）与"框架确实缺失"（上层自持）用反了，后面四条裁决全会走偏。
2. 同一个横切关切全仓只允许一个实现位置；产品平面永远只做声明、翻译、薄适配三件事。
3. 结论要能写成可证伪的断言，写不出证据位置的，就别写成断言。

**最易误解的一件事**：以为"精通 = 记住更多 API"。API 会随版本变，判断力不会；24.2 给的源码核实方法比任何一份配置清单都耐用。

**怎么验证**：独立完成 24.6 的结业设计题，每一问都写出"依据哪条默认行为"；再用 24.5 的自检清单逐条对。答不出的地方，回到对应章节补，而不是翻 API 文档。

前面 23 章回答的是"框架是什么、怎么用、哪里会踩坑"。这一章回答的是收尾的问题：**当你需要的能力框架里没有，或者你要在框架之上做一套自己的智能体平台时，该怎么想、怎么裁决、怎么不把系统做成两份真相**。这是"会用框架"与"精通智能体框架"的分界线。

### 本章路线

| 小节 | 讲什么 | 回答什么问题 |
|---|---|---|
| 24.1 | 能力归属裁决：先二分，再四问 | 一个框架里"没有"的能力，到底该放框架还是应用层 |
| 24.2 | 读源码：把"默认行为"变成证据 | 每条结论怎样自己核实，而不必轻信 |
| 24.3 | 封装框架：三件事，不多一件 | 长在框架之上的平台该长成什么样 |
| 24.4 | 陷阱与封装纪律的对应 | 第 23 章的陷阱如何在结构上整体消除 |
| 24.5 | 精通自检清单 | 我是否真的达到了"精通" |
| 24.6 | 结业设计题：把文档助手送上生产 | 能否独立完成一次全书的总验收 |

### 24.1 能力归属裁决：先二分，再四问

按路线表的顺序，先解决最上游的问题：一个能力到底归谁。

"框架里没有这个能力"是一句太粗的判断。动工前必须先把它分成两类，**分错类，后面的归属裁决全会用反**：

| 判断 | 判据 | 上层该做什么 |
|---|---|---|
| **框架有意不为** | 框架在 javadoc / 注释里明确声明该能力交由应用层，或它本质属于业务语义 | **接线 / 配置**，绝不自研平行实现 |
| **框架确实缺失** | 框架里没有对应代码路径，且未声明移交 | 上层**自持**，但仍要走下面的归属四问 |

误判代价是双向的：把"有意不为"当成"缺失"，会自研一套本该接线即可的能力，制造另一份真相，例如自己写身份解析而不实现 `AguiRuntimeContextResolver`，自己写分布式互斥而不装配 `sessionTurnGate()`；把"缺失"当成"有意不为"，就会空等框架，功能迟迟上不了线，例如多租户、配额、限流、审计。第 15 章的「上层职责」清单正是这两类的具体对照。

**先二分，再走归属四问**：

1. 框架里已有同名词 / 同义能力 → 直接用框架的，删除上层平行实现。
2. 框架缺、且该能力"任何 Agent 应用都需要" → 下沉到框架仓增强，而不是在每个应用里各写一份（若你的组织不允许改框架，这一档一律落到产品平面永久适配层）。
3. 框架缺、且仅本产品需要 → 留产品平面，表现为原生 `Middleware` / `Tool` / `ModelProvider` / `Store` / `Formatter`。
4. 其余才允许临时兼容层，且必须登记删除条件。

底线是：**同一个横切关切，全仓只允许有一个实现位置**。若在运行时内，必须是原生 Middleware；若在运行时外，必须是传输层，且不得携带推理语义。切忌"本仓有模型 + 外部执行 + 无法回读校验"这种双份真相放大器，中间层仅有的正当的形态，是把外部私有协议挡在门外（薄适配层）。

衡量这套纪律是否生效，看两个数：**胶水指数**（新增一个横切关切要改几处，目标 1）与**装配集中度**（新增能力是否必须动统一装配入口）。

### 24.2 读源码：把"默认行为"变成证据

裁决要站得住脚，还得回到源码取证。

这本书里最值钱的不是 API 清单，而是那些"默认是什么"的结论。它们可以按同一套方法自己复现，不必等别人写书：

1. **先找装配入口，不要先找实现类。** 从 Builder / AutoConfiguration / SPI 注册处入手，看框架把哪个默认值塞进去、把哪个 Bean 标成 `@ConditionalOnMissingBean`。多数"我配置了却没生效"都断在这一层。
2. **顺着一条调用链读到落库。** 入口 → 串行闸门 → 中间件链 → 状态加载 → 推理循环 → 事件流 → CAS 写回（2.1 节那条主线）。任何一层只看一半，都会得出"框架应该帮我兜底"的错觉。
3. **对废弃与断代保持警觉。** 接口被 `@Deprecated(forRemoval)`、父接口整体退场、按抽象父类做静态扫描会漏掉装饰器实现，这类地方最容易把"不存在"误判成"没找到"。
4. **把结论写成可证伪的断言。** 例如"`sessionTurnGate()` 默认 null"要能对应到具体字段与默认值；"只有版本化后端才让 `FAIL` 生效"要能对应到 `supportsVersioning()` 的分支。写不出证据位置的，就别写成断言。
5. **升级后重跑核实。** 框架在演化，具体数值与类名以你手上那份源码为准（附录 C 给出 2.0 → 2.1.0 的迁移清单作为范例）。

### 24.3 封装框架：三件事，不多一件

裁决和取证都齐了，接下来看上层平台本身应该长成什么样。

先给"上层"一个准确定位，否则很容易把它写成一层薄薄的转发壳。一个长在框架之上的应用框架，同时是两种角色：

- **产品平面**：只保留框架源码里查不到同名词的资产，统一入口、声明式定义、模型路由、权限上下文、控制面接线。
- **增强者**：在框架原生扩展点（Middleware / Tool / ModelProvider / Store / Formatter）上增强通用能力。框架缺的由产品平面适配层兜住，**绝不修改框架本体**。

由此形成三层，而不是"谁包着谁"：

| 层 | 归属 | 典型资产 |
|---|---|---|
| 运行时 | 框架 | `ReActAgent` / `HarnessAgent` / `MiddlewareBase` / `DistributedStore` |
| 增强层 | 上层，经原生扩展点挂载 | 协议无关横切中间件链、动态工具注册、自进化元工具 |
| 产品平面 | 上层，框架无同名概念 | 统一入口、声明式 Spec、模型路由、身份归一、控制面接线 |

判据只有一句：**每个概念只在一层有定义**。同一件事既在框架里有、又在产品里写一份，就是双份真相的开始。

把前面各章的能力拼起来，就是一个完整的 Agent 应用装配主线：

- **入口**：四协议（web / A2A / AG-UI / Chat Completions）经统一传输层收口，身份由单一 resolver 归一（第 15、22 章）；
- **装配**：声明式配置（Spec）→ 仅有的装配点 → `HarnessAgent`，并挂上协议无关中间件链（第 3、7、10 章）；
- **能力**：模型路由与主备、MCP 工具目录、自进化技能、记忆参数翻译（第 4、6、8 章）；
- **运行**：按 `(userId, sessionId)` 串行，跨实例靠分布式闸门 + `conflictPolicy(FAIL)` + 版本化状态后端（第 11、20 章）；
- **集成与可观测**：控制面只调一个入口，渠道复用框架适配器；追踪 / 审计 / 度量全部挂中间件（第 17、18、21 章）。

整张图里**没有任何一处重造了框架已有的语义**。产品平面永远只做三件事：**声明**（配置 / Spec）、**翻译**（声明 → 框架构建器参数）、**薄适配**（框架明确缺口的兜底）。判断自己有没有越界，只需问一句：这段代码能不能换成框架原生扩展点？能，就删掉重写。

### 24.4 陷阱与封装纪律的对应

有了结构与纪律，第 23 章的陷阱清单在一个设计良好的应用里都有整体对应，而不是零散补丁：

| 陷阱 | 应用侧的结构性应对 |
|---|---|
| 迭代触顶不报错 | 不依赖 `maxIters` 兜底正确性，靠分布式闸门 + `conflictPolicy(FAIL)` |
| 跨实例并发静默覆盖 | 版本化后端 + `FAIL`，而非默认 `OVERWRITE` |
| MCP 断线不自愈 | 重连适配层，只在缺口处出现 |
| 沙箱误开 | 装配期 fail-closed 断言 |
| 重复实现 | 全局仅有的装配点 + 协议无关中间件链 |

同一条主线贯穿：**框架给能力与原生扩展点，产品平面只做声明、翻译与薄适配。**

### 24.5 精通自检清单

理论与结构都走完了，动手之前，先用一张清单检查自己。

- [ ] 能在源码里定位任意一条"默认行为"的证据位置，并说清它的生效条件。
- [ ] 面对一个"框架没提供"的能力，能先分清是有意不为（接线）还是确实缺失（自持），并说出误判的代价。
- [ ] 面对一个新横切关切，能先裁决归属再动手，且给出单一实现位置。
- [ ] 能解释为什么装饰器实现（`HarnessAgent`）要走具体类型枚举，而不是按抽象父类扫描。
- [ ] 能把一份声明式配置翻译成框架构建器参数，且构建期一次注入、运行期不再改动。
- [ ] 能说清 `SessionTurnGate`、`conflictPolicy=FAIL`、版本化状态后端三者各自负责什么，缺一会发生什么。
- [ ] 能识别"平台里又写了一份框架已有能力"的坏味道，并把它删回原生扩展点。
- [ ] 能独立走完 2.2 节的三级练习，并说出每一级分别验证了哪一层心智模型。

### 24.6 结业设计题：把文档助手送上生产

自检通过之后，收尾一站：用一道真实的结业题做全书总验收。请盖住正文，用不超过一页写出设计说明，回答六个问题。

**场景**：第 2 章那个「技术文档助手」要面向公司内 500 人开放，多实例部署。要求保留多轮会话、能查内部文档、能被 Web 与 IM 调用，并对每次工具调用留审计。模型提供方有两家，需要主备切换。

1. **归属裁决**：主备切换、审计、鉴权、限流这四项，哪些属于框架已有能力（接线即可）、哪些是框架有意不为、哪些是确实缺失？各落到哪一层实现？
2. **装配**：你会把哪些参数收进仅有的 builder？为什么 `conflictPolicy` 与 `sessionTurnGate` 必须成对出现？
3. **状态**：选哪个 `AgentStateStore`？如果换成对象存储，`FAIL` 会发生什么？
4. **入口**：Web 与 IM 各用哪个身份扩展点？Chat Completions 那条线怎么办？默认 CORS 与鉴权要改什么？
5. **可观测与成本**：哪些 span 关联键可用？压缩 / 记忆抽取的成本从哪里观测？`flushTrigger` 要不要改？
6. **失败演练**：控制面不可达、模型返回 429、MCP 断线、`maxIters` 触顶这四种情况，系统分别会怎样？其中哪些会**静默降级**？

**自评口径**：每一问都要能说出「依据哪条默认行为」，而不只是「我会怎么做」。第 1 问若把「有意不为」当成「缺失」，就会自研一套本该接线即可的能力，这正是 24.1 讲的误判代价；第 6 问答不出「静默降级」，说明第 11 章与第 17 章还没真正读透。答完再翻 24.5 的自检清单逐条对。

### 收尾

回到开头那句话：框架的复杂度，往往不在"能做什么"，而在"默认行为是什么、边界在哪、归属归谁"。本书前 23 章每个能力，终究都落回这三个问题；这一章给你的不是新 API，而是一套拿它们做裁决的动作。

记住四条底线：① 「框架有意不为」与「框架确实缺失」必须先二分，误判会让归属整体用反；② 归属裁决之后，同一横切关切全仓只有一个实现位置；③ 产品平面与增强者是两种角色，声明、翻译、薄适配是它仅有的三件事；④ 读源码的结论要能写成可证伪的断言，框架升级后重跑核实。

合上这本书之前，先盖住正文做一遍 24.6 的结业设计题，答不出"静默降级"的那几问，说明第 11、17 章还没真正读透。能独立走完，你就不只是"会用 AgentScope-Java"，而是真的懂一个智能体框架该怎么长在它之上。

## 第 25 章 Durable：被持久化的不是 Agent，是工作

> 本章对应 beta2 新增的能力平面。读完你能回答：进程重启后为什么可以少调一次模型却仍算同一个任务；为什么"可重试"不等于"可以再发一封邮件"；为什么官方 Starter 给了路由却不肯替你挂载端点。

## 25.1 一次断连暴露的错位

前 24 章把 Agent 的推理、工具、事件、状态、装配讲透了，但都有一个隐含前提：进程还活着。用户关掉浏览器、Pod 被调度、模型请求发出后连接断了，这套机制只能保证"状态不丢"，保证不了"工作接着做"。

Durable 补的就是这一段。`agentscope-durable/README.md:5` 把它定义成跨断连、跨重启、跨执行宿主替换运行 Agent 任务的框架：给每个接收的任务一个持久身份，记录进度与等待条件，让兼容宿主从已确认状态继续。它不接管推理。`README.md:37` 的分工写得很清楚：Core/Harness 拥有原生推理循环、上下文、中间件、工具、权限；Durable 协调循环之外的生命周期，哪些输入被接收、哪个宿主可以推进、原生执行从哪恢复、哪些外部结果还在等待、用户能观察什么。

心智模型要换一次：不要想"更可靠的 Agent"，要想"更可靠的工作"。Agent 是可重建的执行体，工作是必须保住身份的那条账。

## 25.2 五层身份与两个正交角色

Durable 把一次任务拆成五层身份（`README.md:79`）。Session 是应用的稳定身份，下面挂多个 Thread；Thread 是绑定了 Agent 定义与有序 Turn 队列的上下文；Turn 是一个持久的逻辑任务；Run 是推进 Turn 的一次原生调用；Step 是 Run 内的执行步骤。恢复时保留原 Turn，把新调用记成新的 Run，所以重启不会凭空多出一个用户任务（`README.md:86`）。

角色也分成两个正交面。`README.md:61` 用 Brain 与 Hands 作比：Brain 推进 Agent 的推理与上下文，Hands 管理工具执行，工具自带身份、进度和结果生命周期。四个实现类各守一角：`DurableRuntime.java:81` 是装配、业务入口与生命周期的拥有者；`SessionBackend.java:77` 提供阻塞式原子命令，宿主必须把它们放到 worker 线程；`HarnessAdapter` 解释原生状态并把 Agent 调用接成 durable 提交；`Executor` 独立负责工具的启动、查询、取消与输出，且对未确认的结果说实话。

这里最容易踩的坑是把 Durable 当第 2 套调度器。它不是。`BackendThreadJournal.java:77` 的类注释只有一句：原生 journal 与 durable 效果共享同一个带 fencing 的后端事务，没有第 2 个调度器。原生 journal 条目、checkpoint、工具意图、公共事件在同一次 `context.commit` 里落盘（`BackendThreadJournal.java:600`）。它只是给第 11 章那套 `ThreadJournal` SPI 换了一个后端实现。

## 25.3 一条事务线：从 claim 到幂等回执

并发正确性集中在一处。`SessionBackend.java:242` 定义 ClaimPosition，claim 成功时冻结 journal head 与资源版本；随后任何写入若发现 `journalHead` 漂移，直接抛 `Code.FENCED`。这是单写者的根：`AtomicThreadJournal.java:35` 描述的是不可变提交链，靠一次带 fence 的头 CAS 可见，不存在基于列举的恢复；`acquire` 最多重试 32 次抢头指针（`AtomicThreadJournal.java:107`）。

重放靠幂等回执。`ThreadJournal.java:145` 的 `commit(writer, batchId, expectedSeq, events)` 要求调用方给出批次 ID 与期望序号；同一 batchId 重放返回原回执，内容变了就报错（`AtomicThreadJournal.java:186`）。事件格式版本是 2（`ThreadJournal.java:25`）。

恢复的边界由适配器能力决定。`AgentScopeAdapter.java:393` 返回 `RecoveryBoundary.TOOL_BOUNDARY`，不是任意 Java 栈快照。checkpoint 只覆盖已冻结的基线，`AgentScopeCheckpointCodec.java:111` 写死 `coverage=baseline_only`；fork 生成 `state/initialized`，restore 生成 `state/restored`。

读到这里可以回答本章第 1 个问题：模型请求已发出但结果没提交时，重放的是原调用而不是新请求，所以可能少一次模型调用；身份仍是同一个 Turn。

## 25.4 反直觉的默认：框架明确不做的事

Durable 的价值一半在它做了什么，另一半在它拒绝做什么。

未确认的外部效果保留为 `UNKNOWN`（`DurableTypes.java:675`），它是终态之一。`ThreadRecovery.java:28` 的类注释写明"显式运维对账，绝不自动重放不确定的副作用"，对账要求提供与未决调用一模一样的结果集合，并给出非空理由。理由很实在：没有幂等键的邮件发送，重试可能真的再发一封。`DurableTypes.java:168` 把 `retryable` 标成宿主分类，而不是"可以重复未知外部操作"的许可。

默认重试是 3 次，1 秒起、30 秒封顶的指数退避，第 1 次失败就把策略冻结给这个 Turn（`DurableTypes.java:145`）。Runtime 的租约默认 30 秒，并行度 4、观察者 2，轮询间隔 100 毫秒（`DurableRuntime.java:1501`）；观察间隔在后端有通知时是 2 秒，否则退回 100 毫秒。Worker 侧默认租约同为 30 秒，但 `authorizeStart` 默认是空函数，即不鉴权（`WorkerRuntime.java:713`）。

通知只是提示。`Wakeups.java:24` 写明提示可丢、可重、可只到一个宿主，回调只能调度工作，不能做数据库 I/O；读写方与运行时始终把轮询当真相源。存储不执行工具，通知不执行业务，这两条把记忆负担压回应用侧。

## 25.5 最小装配与 Starter 的边界

最小形态不需要外部服务（`README.md:111`）：

```java
// agentscope-durable/README.md 的 quickstart 形态
var adapter = AgentScopeAdapter.forReAct(
        binding -> ReActAgent.builder().name("assistant").model(model), Map.of());
try (var backend = LocalBackend.open(Path.of("./durable-data"));
     var runtime = DurableRuntime.builder()
             .backend(backend).harness("assistant", "v1", adapter).build()) {
    runtime.start();
}
```

`LocalBackend` 用 SQLite 加进程内通知，`JdbcRecordStore.java:259` 设了 `busy_timeout=10000` 与 `synchronous=FULL`；PostgreSQL 的 schema 初始化默认关闭，要显式 opt-in。Agent 工厂每次调用返回新的 builder，`README.md:129` 提醒别在响应式事件循环线程上跑阻塞等待和数据库操作。

两个 Web Starter 只给路由构建器。`DurableWebMvcAutoConfiguration.java:27` 的类注释是"提供路由构建器，应用自己挂载并授权每个端点"，条件为 Servlet 环境加 `@ConditionalOnMissingBean`；WebFlux 侧同理，只是默认阻塞调度器换成 `Schedulers.boundedElastic()`。它们不会自动挂端点，也不会自动鉴权。

生产前先调用 `DurableRuntime.executionCapabilities()`（`DurableRuntime.java:426`），核对后端是否跨主机共享、能否原子提交 checkpoint 与意图、是否支持事件重放，再选部署形态。要补齐的清单不短：外部操作的幂等键与查询接口、workspace 与外部资源留存、端点授权与 Worker 鉴权、连接池与凭证、宿主拉起者、broker 的 topic 与 ACL，以及别的 Harness 的适配器与恢复验证。

## 25.6 本章小结

Durable 让"工作"可恢复，代价是你得承担它明确不做的那一半。三句话带走：恢复不等于重跑，未知结果保留 `UNKNOWN`；可重试不等于可重放，外部副作用要自己给幂等键；Starter 给路由不给挂载，安全与运维归属仍在应用层。到第 24 章的归属裁决里，Durable 属于"框架提供机制、应用补齐边界"的典型形态。

---

# 附录

## 附录 A 32 个 AgentEvent 速查

`AgentEvent` 是抽象基类，其 `@JsonSubTypes` 显式声明 **32 个具体子类**，每个子类对应一个 `type` 判别值。下表是完整的 32 个，按语义分组：

| 组 | 类 → type |
|---|---|
| 生命周期 | `AgentStartEvent`→`AGENT_START`、`AgentEndEvent`→`AGENT_END`、`AgentResultEvent`→`AGENT_RESULT` |
| 模型调用 | `ModelCallStartEvent`→`MODEL_CALL_START`、`ModelCallEndEvent`→`MODEL_CALL_END` |
| 文本块 | `TextBlockStartEvent`→`TEXT_BLOCK_START`、`TextBlockDeltaEvent`→`TEXT_BLOCK_DELTA`、`TextBlockEndEvent`→`TEXT_BLOCK_END` |
| 思考块 | `ThinkingBlockStartEvent`→`THINKING_BLOCK_START`、`ThinkingBlockDeltaEvent`→`THINKING_BLOCK_DELTA`、`ThinkingBlockEndEvent`→`THINKING_BLOCK_END` |
| 数据块 | `DataBlockStartEvent`→`DATA_BLOCK_START`、`DataBlockDeltaEvent`→`DATA_BLOCK_DELTA`、`DataBlockEndEvent`→`DATA_BLOCK_END` |
| 工具调用 | `ToolCallStartEvent`→`TOOL_CALL_START`、`ToolCallDeltaEvent`→`TOOL_CALL_DELTA`、`ToolCallEndEvent`→`TOOL_CALL_END`、`ToolProgressEvent`→`TOOL_PROGRESS`（工具执行进度上报） |
| 工具结果 | `ToolResultStartEvent`→`TOOL_RESULT_START`、`ToolResultTextDeltaEvent`→`TOOL_RESULT_TEXT_DELTA`、`ToolResultDataDeltaEvent`→`TOOL_RESULT_DATA_DELTA`、`ToolResultEndEvent`→`TOOL_RESULT_END` |
| 人在回路 | `RequireUserConfirmEvent`→`REQUIRE_USER_CONFIRM`、`UserConfirmResultEvent`→`USER_CONFIRM_RESULT`、`RequireExternalExecutionEvent`→`REQUIRE_EXTERNAL_EXECUTION`、`ExternalExecutionResultEvent`→`EXTERNAL_EXECUTION_RESULT` |
| 控制与终止 | `RequestStopEvent`→`REQUEST_STOP`、`AllToolsDeniedEvent`→`ALL_TOOLS_DENIED`、`ExceedMaxItersEvent`→`EXCEED_MAX_ITERS`、`HintBlockEvent`→`HINT_BLOCK` |
| 子代理与扩展 | `SubagentExposedEvent`→`SUBAGENT_EXPOSED`、`CustomEvent`→`CUSTOM`（框架原生不生产） |

> 稳定关联键 = `replyId` / `blockId` / `toolCallId`；`AgentEvent.id` 是每事件独立 UUID，不可作关联键；`source` 是来源代理路径（顶层为 `null`）。
>
> 命名规律：流式内容一律是 `XxxBlockStart / Delta / End` 三段式。看到「一段式」的短名字要警惕，它多半是旧稿遗留的简称而非源码类名；按三段式找类型，比按直觉猜快得多。

## 附录 B 配置项速查

本表是**核查索引**而非教程：查"某字段默认值是什么"用本表；查"为什么是这个值、生产该不该改、怎么改"去说明列指向的章节。

| 配置类 | 字段 | 默认 | 说明 |
|---|---|---|---|
| `ModelConfig` | `maxRetries` | `3` | 模型重试（`ModelConfig(maxRetries, fallbackModel)`，fallback 共享同一预算） |
| `ExecutionConfig` | `MODEL_DEFAULTS.timeout` | `5min` | 模型执行 |
| `ExecutionConfig` | `MODEL_DEFAULTS.maxAttempts` | `3` | 模型尝试 |
| `ExecutionConfig` | `TOOL_DEFAULTS.maxAttempts` | `1` | 工具不重试 |
| `ReactConfig` | `DEFAULT_MAX_ITERS` | `20` | record `ReactConfig(maxIters, stopOnReject)`；`defaults()` = 20 |
| `CompactionConfig` | `triggerMessages` | `50` | 条数保险丝，与动态 token 阈值先到先触发（§6.4） |
| `CompactionConfig` | `keepTokensRatio` | `0.25` | 动态保留比例。主流长窗下实际被 Max 钳制（§6.4） |
| `CompactionConfig` | `keepTokensMin/Max` | `2000/8000` | 保留 token 区间 |
| `CompactionConfig` | `flushBeforeCompact` | `true` | 压缩前先 flush |
| `CompactionConfig` | `pruneConfig` | 默认开启 | 会改写旧工具结果 |
| `MemoryConfig` | `consolidationMinGap` | `30min` | 首播立即，间隔只管后续两跑之间（§6.4） |
| `MemoryConfig` | `dailyFileRetentionDays` | `90` | 日流水账归档；旧 `sessionRetentionDays` 已移除 |
| `MemoryConfig` | `flushTrigger` | `ALWAYS` | 每次调用抽 LLM（成本不可控）；生产改 `throttled(间隔)`（§6.4） |
| `DistributedStore` | `agentStateStore()` | 必需 | 非空 |
| `DistributedStore` | `baseStore()` | 必需 | 非空 |
| `DistributedStore` | `sessionTurnGate()` | `null` | 跨实例互斥须显式装配 |
| `SkillCuratorConfig` | `enabled` | `true` | 自进化 |
| `SkillCuratorConfig` | `staleAfterDays` | `30` | 过期 |
| `SkillCuratorConfig` | `archiveAfterDays` | `90` | 归档 |
| `SkillCuratorConfig` | `umbrellaPassMode` | `DRY_RUN_ONLY` | 不写盘仅报告 |
| AG-UI | `pathPrefix` | `/agui` | 端点前缀 |
| AG-UI | `corsAllowedOrigins` | `*` | **默认不安全** |
| AG-UI | `serverSideMemory` | `false` | 默认依赖客户端历史 |
| Chat | `basePath` | `/v1/chat/completions` | 端点 |
| Chat | `enabled` | `true` | 默认开启 |

## 附录 C 版本迁移与核实口径

> 全书的版本相关提示收拢在此：升级时的行为差异、迁移检查清单，以及核实口径。正文不再逐章插入版本说明；核实一条框架结论的方法见 24.2 节。
>
> **核实口径**：本书结论对照 AgentScope-Java 2.1.0-beta2 发布分支源码逐文件核实，基线为 `release/2.1.0-beta2`。凡涉及具体默认值、类名与包路径，一律以你手上那份源码为准；框架升级后按 24.2 节的方法重跑核实，不要沿用本书的数字。

### C.1 从 2.0 到 2.1.0 的迁移

| 主题 | 2.0 行为 | 2.1.0 变更 |
|---|---|---|
| 控制面集成 | `Aistio.instrument` / `AistioConfig` / `AistioFrameworkAdapter` | 重命名为 `ControlPlane` / `ControlPlaneConfig` / `FrameworkAdapter` |
| conflictPolicy | `HarnessAgent.Builder` 未暴露，`fromAgent` 丢弃该字段 | **已暴露**并传播，可显式设 `FAIL` |
| 中间件 | `TranscriptMiddleware` | **重命名为 `ContextConventionsMiddleware`**（其余不变） |
| 身份注入 | AG-UI resolver 已有 | 仍为正例；Chat/A2A 仍无 resolver（须换 Bean） |
| 会话日志包 | `io.agentscope.core.session` | 重命名为 `io.agentscope.core.journal`，类型同步改名（`SessionLog`→`ThreadJournal` 等） |

### C.2 2.1.0-BETA1 → 2.1.0-beta2 的行为差异

| 主题 | BETA1 | beta2 |
|---|---|---|
| 跨节点闸门 | 提供 `ControlPlaneSessionTurnGate` | **类被移除**；`SessionTurnGate` 只剩 `LocalSessionTurnGate` 一个内置实现，跨节点由应用自行实现 |
| 会话日志类型 | `SessionLog` / `JournalSessionLog` / `SessionRecorder` | 已改名为 `ThreadJournal` / `AtomicThreadJournal` / `InvocationRecorder`（改名在 beta1 前已完成，旧名在 beta2 不存在） |
| ReAct 主循环 | reasoning 与 acting 递归互调 | 栈安全扁平循环：`LoopState` sealed 接口 + `runLoop` 的 `repeat` 推进 |
| `MiddlewareBase` 扩展点 | 6 个 | 8 个，新增 `ON_AGENT_EVENT` / `ON_AGENT_FINISH` 观察者钩子 |
| harness 中间件 | 18 个 | 19 个，新增 `RepeatedFailureGuard`（走 `onAgentEvent`） |
| 沙箱生命周期 | `Sandbox` 只有基础方法 | 新增 `SandboxReleasePolicy`（`DELETE`/`RETAIN`）、`onRetained()` / `cleanupAfterStartFailure()`；E2B 支持跨调用保留 |
| AG-UI 重发 transcript | 请求处理器裁剪为最新用户消息 | 不再裁剪；显式注册 `InputMessageDeduplicationMiddleware` |
| AG-UI 出站消息 ID | `agui::<sourceId>-<uuid>` | `agui::<sourceId>::<uuid>`（双冒号，反向解析取末尾一个 `::`） |
| AgentEvent 子类 | 32 个（含 `ToolProgressEvent`） | 同，beta2 未变；早期文档写 31 已过时 |
| Durable | 无独立平面 | **新增** `agentscope-durable` + 两个 Web Starter（见第 25 章） |
| MCP 结果元数据 | 无定制钩子 | 新增 `McpToolResultCustomizer`；服务端原始 `_meta` 不自动外露 |
| OpenAI 传输 | 通用重试 + 默认 transport | 只对 HTTP 429 重试；HTTP/2 keepalive 10s；不完整 SSE 流报错 |
| Anthropic SDK | 2.x | Java SDK 3.16.0，默认协议 `2026-10-21`，改用 `ModelSchedulers` |

### 迁移检查清单

- [ ] 把 `Aistio*` 引用全部改为 `ControlPlane*`。
- [ ] 在 HarnessAgent 装配处显式加 `conflictPolicy(ConflictPolicy.FAIL)`。
- [ ] 把 `TranscriptMiddleware` 引用改为 `ContextConventionsMiddleware`；`onAgentStateReady` 不再是仅有的通知式钩子。
- [ ] 把旧 `SessionLog` / `JournalSessionLog` / `SessionRecorder` 引用改为 `ThreadJournal` / `AtomicThreadJournal` / `InvocationRecorder`。
- [ ] 跨节点互斥改为自己实现 `SessionTurnGate`，不要引用 `ControlPlaneSessionTurnGate`。
- [ ] 自动装配域若依赖 ReActAgent Bean，检查是否引入了 `Model` Bean（`agentscope.agent.enabled` 默认 true）。
- [ ] AG-UI 重发 transcript 若需去重，显式注册 `InputMessageDeduplicationMiddleware`；前端按双冒号解析出站 ID。
- [ ] 复核 MCP 客户端是否有断线重建逻辑（框架仍无自动重连）。
- [ ] 复核 `MemoryConfig.flushTrigger=ALWAYS` 的成本，按需改为阈值触发。
- [ ] 用到跨断连/重启的任务时，按第 25 章核对 Durable 的幂等键与能力自省。

---

## 结语

框架的复杂度，往往不在"能做什么"，而在"默认行为是什么、边界在哪"。AgentScope-Java 把大量推理语义收进了内核，这本是好事，但也意味着：你以为框架帮你兜底的那些事（并发安全、状态不丢、记忆成本可控），很多其实只在你正确装配之后才成立。

所以这本书反复在讲同一句话，**先弄清楚每个能力的默认行为和归属，再决定要不要自己写代码**。能复用框架原生扩展点（`Middleware` / `Tool` / `ModelProvider` / `Store`）的，绝不自建；框架明确"有意不为"的（鉴权/授权），"确实缺失"的（多租户、配额、限流、审计），老老实实在上层补。守住这条线，你的 Agent 平台才不会在扩展时突然玩不转。

从跑通第1个 Agent，到能读源码裁决归属、能把框架封装成自己的平台，这中间没有捷径，但有顺序：先跑通，再懂原理，再管生产，最终做设计。按这个顺序走完，你就不再只是"会用 AgentScope-Java"，而是真的懂智能体框架该怎么用、该怎么长。

框架在演化，2.1.0-beta2 不是终点。书里的具体数值和类名请以你手上那份源码为准；如果升级后某条结论对不上了，那通常不是你错了，是框架变了，按 24.2 节的方法去源码里再核实一遍就好。

---

*本书事实均对照 AgentScope-Java 2.1.0-beta2 源码逐文件核实。任何对框架行为的判断，应以框架源码当前版本为准；框架升级后请重跑核实。*

