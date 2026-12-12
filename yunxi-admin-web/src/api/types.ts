export interface Application {
  appId: string
  tenantId: string
  displayName: string
  status: ApplicationStatus
  createdAt?: string
}

export type ApplicationStatus = 'ACTIVE' | 'SUSPENDED' | 'ARCHIVED'

export interface ApplicationCredential {
  appId: string
  keyId: string
  keyPrefix: string
  status: CredentialStatus
  rotatedTo?: string
  expiresAt?: string
}

export type CredentialStatus = 'ACTIVE' | 'GRACE' | 'REVOKED'

export interface CredentialCreateResult {
  credential: ApplicationCredential
  plaintext: string
}

/** 管理操作审计事件（后端 AdminAuditEvent，与运行时审计事件分离）。 */
export interface AdminAuditEvent {
  at: string
  operator: string
  tenantId: string
  action: string
  target: string
  outcome: 'SUCCESS' | 'DENIED' | 'FAILURE'
  payload?: Record<string, unknown>
}

/** 平台指标快照：指标均为平台级聚合值（不含租户明细），无需 tenantId 过滤。 */
export interface MetricSnapshot {
  counters: Record<string, number>
  gauges: Record<string, number>
  capturedAt: string
}

/** 轨迹记录（一次用户轮次）。spans 为结构化字段列表，详情视图按需展开。 */
export interface TraceRecord {
  traceId: string
  userId: string
  tenantId: string
  sessionId: string
  createdAt: string
  spans: Array<Record<string, unknown>>
}

/** 轨迹列表项：不含 spans 正文，仅携带 span 计数；正文经单条详情按需获取。 */
export interface TraceSummary {
  traceId: string
  userId: string
  tenantId: string
  sessionId: string
  createdAt: string
  spanCount: number
}

/** 轨迹回放事件：span 按发生顺序投影，offsetNanos 是相对最早有效起始时间的偏移。 */
export interface TraceReplayEvent {
  sequence: number
  offsetNanos: number
  span: Record<string, unknown>
}

/** 轨迹回放响应：事件列表 + 终态汇总。 */
export interface TraceReplayResult {
  events: TraceReplayEvent[]
  done: { traceId: string; status: string; spanCount: number }
}

/** 租户（控制面生命周期管理）。可显式注册，并支持 ACTIVE / SUSPENDED / ARCHIVED 状态迁移。 */
export interface TenantRecord {
  tenantId: string
  status: TenantStatus
  displayName: string
  createdAt?: string
  updatedAt?: string
}

export type TenantStatus = 'ACTIVE' | 'SUSPENDED' | 'ARCHIVED'

/** 租户被授权取用的 Agent 身份（框架 AgentSpec.Identity 投影，只读）。 */
export interface AgentIdentity {
  agentId: string
  name: string
  description: string
}

/** 渠道身份绑定：把第三方渠道原始用户标识归一到平台统一身份。 */
export interface IdentityLink {
  tenantId: string
  channel: string
  externalUserKey: string
  canonicalUserId: string
  status: 'ACTIVE' | 'DISABLED'
  updatedAt?: string
  version: number
}

export interface IdentityLinkBindRequest {
  tenantId: string
  channel: string
  externalUserKey: string
  canonicalUserId: string
  status?: 'ACTIVE' | 'DISABLED'
  version?: number
}

/** 批量导入结果分类计数（服务器侧来源导入与 CSV 上传共用同一绑定语义）。 */
export interface IdentityLinkImportResult {
  source?: string
  total: number
  created: number
  rebound: number
  unchanged: number
}

/** 在线创建 Agent 的定义头（与发布包物理隔离，agentId 强制 runtime.<tenantId>.<localName>（点分命名空间））。 */
export interface RuntimeAgentDefinition {
  agentId: string
  spec: AgentSpecSummary
  status: 'DRAFT' | 'PUBLISHED' | 'ARCHIVED'
  source: 'ONLINE_CREATED'
  createdBy: string
  tenantId: string
  version: number
  createdAt?: string
  updatedAt?: string
}

/** AgentSpec 在列表/详情中需要的部分（纯展示，不构造完整定义）。 */
export interface AgentSpecSummary {
  identity: { agentId: string; name: string; description: string }
}

export interface RuntimeAgentVersion {
  agentId: string
  version: number
  spec: AgentSpecSummary
  status: 'DRAFT' | 'PUBLISHED' | 'ARCHIVED'
  createdBy: string
  createdAt?: string
  note?: string
}

export interface RuntimeAgentDeriveRequest {
  templateAgentId: string
  tenantId: string
  localName: string
  displayName?: string
  description?: string
  skills?: string[]
  /** 已审核能力片段的版本引用；编译器按引用从配置中心读取不可变片段。 */
  fragmentRefs?: Array<{ fragmentId: string; version: number }>
  /** 创建者由后端强制必填（审计追溯），前端不提供空值。 */
  createdBy: string
}

/** 调度触发的执行终态记录（后端 ScheduledRunRecord，只读查询）。 */
export interface ScheduledRunRecord {
  agentId: string
  userId: string
  sessionId: string
  tenantId: string
  status: ScheduledRunStatus
  errorCode?: string
  description: string
  text?: string
  startedAt: string
  finishedAt: string
}

export type ScheduledRunStatus =
  | 'OK'
  | 'BUSY'
  | 'NO_AGENT'
  | 'REJECTED'
  | 'OVERLOAD'
  | 'EXECUTION_ERROR'
  | 'STATE_CONFLICT'

/** 调度执行记录分页查询响应（统计为当前页范围内的成功 / 失败计数）。 */
export interface ScheduledRunsPage {
  total: number
  ok: number
  failed: number
  runs: ScheduledRunRecord[]
}

export interface OperationRequest {
  operator?: string
  note?: string
}

/** 租户配额覆盖（唯一存储是 ConfigCenter；null 维度不限额，全 null 等价不限额）。 */
export interface TenantQuotaConfig {
  tenantId: string
  dailyRequestLimit?: number | null
  concurrentSessionLimit?: number | null
  storageBytesLimit?: number | null
  dailyTokenLimit?: number | null
}

/** 用户级配额覆盖（在租户配额之外按单个用户再限每日 token）。 */
export interface UserQuotaConfig {
  tenantId: string
  userId: string
  dailyTokenLimit?: number | null
}

export interface HealthResponse {
  status: string
  components?: Record<string, { status: string }>
}

/** 模型目录条目（管理端掩码投影：maskedApiKey，绝不含明文 key）。 */
export interface ModelCatalogView {
  logicalName: string
  provider: string
  modelName: string
  baseUrl?: string | null
  /** 端点来源环境变量名（env-based 条目；与 baseUrl 二选一）。 */
  baseUrlEnv?: string | null
  apiKeyEnv?: string | null
  type: string
  costTier: string
  contextWindow: number
  maskedApiKey: string
}

/** 模型目录保存请求（创建与覆盖同形，同逻辑名最新胜出）。 */
export interface ModelCatalogUpsertRequest {
  logicalName: string
  provider: string
  modelName: string
  baseUrl?: string | null
  /** 端点来源环境变量名（与 baseUrl 二选一）。 */
  baseUrlEnv?: string | null
  apiKey?: string | null
  apiKeyEnv?: string | null
  type: string
  costTier: string
  contextWindow: number
}

/** 租户级模型绑定（每租户一条，绑定优先于平台静态路由）。 */
export interface ModelBinding {
  tenantId: string
  modelLogicalName: string
}

/** 连通性测试请求：候选配置未入库，测试通过后由管理员另行保存。 */
export interface ModelProbeRequest {
  modelName: string
  baseUrl: string
  apiKey?: string | null
  /** 候选 provider：连通性测试仅支持 openai-compatible（OpenAI 兼容端点）。 */
  provider?: string
}

/** 连通性测试结果：真实最小调用成败与耗时。 */
export interface ModelProbeResult {
  ok: boolean
  latencyMs: number
  error: string
}
