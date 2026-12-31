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

/** 第三方应用自助接入申请单（独立于已注册应用，审批后才产生正式注册）。 */
export interface ApplicationRegistrationRequest {
  requestId: string
  appId: string
  displayName: string
  contact: string
  purpose: string
  status: 'PENDING' | 'APPROVED' | 'REJECTED'
  tenantId?: string | null
  createdAt: string
  updatedAt: string
  decisionAt?: string | null
  decisionReason?: string | null
}

export interface ApplicationApprovalResult {
  request: ApplicationRegistrationRequest
  claimToken: string
}

export interface ClaimTokenResult {
  claimToken: string
}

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
  status: string
  errorCount: number
  durationMs: number
  rootError: string
  entryName: string
  source: string
}

export interface TraceSolutionItem {
  title: string
  detail: string
  actionType: string
  targetRoute: string
  riskLevel: string
  steps: string[]
}

export interface TraceDiagnosisResult {
  traceId: string
  tenantId: string
  mode: string
  cached: boolean
  fallbackReason: string
  problemLocation: string
  summary: string
  rootCause: string
  confidence: number
  evidenceSpanIds: string[]
  ruleFindings: { code: string; finding: string; evidenceSpanIds: string[] }[]
  solutions: TraceSolutionItem[]
  modelId: string
  inputTokens: number
  outputTokens: number
  costMicros: number
  createdAt: string
}

export interface DiagnosisProblemItem extends TraceSummary {
  diagnosed: boolean
  diagnosisMode: string
  problemLocation: string
  diagnosedAt: string
}

export interface DiagnosisProblemPage {
  items: DiagnosisProblemItem[]
  count: number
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

/** 租户配额覆盖（唯一存储是 ConfigCenter；null 维度不限额，全 null 等价不限额）。金额字段单位为微元（1e-6 元）。 */
export interface TenantQuotaConfig {
  tenantId: string
  dailyRequestLimit?: number | null
  concurrentSessionLimit?: number | null
  storageBytesLimit?: number | null
  dailyTokenLimit?: number | null
  dailyCostLimit?: number | null
  dailyCostReserve?: number | null
}

/** 用户级配额覆盖（在租户配额之外按单个用户再限每日 token / 金额）。金额单位为微元。 */
export interface UserQuotaConfig {
  tenantId: string
  userId: string
  dailyTokenLimit?: number | null
  dailyCostLimit?: number | null
}

/** 机构聚合配额（该机构下所有用户之和的上限，桶键不含 userId）。金额单位为微元。 */
export interface OrgQuotaConfig {
  tenantId: string
  orgId: string
  dailyRequestLimit?: number | null
  dailyTokenLimit?: number | null
  dailyCostLimit?: number | null
}

/** 计费指标（单价单位量由指标决定：每百万 token / 每千次调用）。 */
export type PriceMetric = 'INPUT_TOKENS' | 'OUTPUT_TOKENS' | 'CALLS'

/** 价目版本行（append-only，validTo 为 null 表示当前生效版本；modelId 空串 = 租户默认兜底价）。 */
export interface PriceVersion {
  tenantId: string
  modelId: string
  priceMetric: PriceMetric
  pricePerUnit: string
  validFrom: string
  validTo?: string | null
  createdAt: string
}

/** 用量账本行（计费唯一真相源，一行即一次模型调用；modelId 为本次调用路由决策的模型）。 */
export interface UsageRecord {
  tenantId: string
  appId: string
  orgId: string
  regionId: string
  siteId: string
  userId: string
  modelId: string
  requestPreview: string
  inputTokens: number
  outputTokens: number
  occurredAt: string
  traceId: string
  replyId: string
  actorType?: string
  sceneCode?: string
  costBearerType?: string
  costBearerId?: string
  chargeMode?: string
}

/** 场景预算配置：平台自耗内部预算桶或场景附加预算桶，金额单位为微元。 */
export interface AiBudgetConfig {
  budgetKey: string
  sceneCode: string
  costBearerType: 'TENANT' | 'ORG' | 'PLATFORM' | string
  tenantId: string
  costBearerId: string
  dailyTokenLimit?: number | null
  dailyCostLimitMicros?: number | null
  dailyCostReserveMicros?: number | null
}

/** AI 场景归因策略覆盖。 */
export interface AiScenePolicy {
  sceneCode: string
  costBearerType: string
  chargeMode: string
  actorType?: string | null
}

/** AI 成本汇总：客户可计费与平台自耗分列，金额单位为微元。 */
export interface AiCostSummary {
  customerBillableTokens: number
  customerBillableCostMicros: number
  platformAbsorbedTokens: number
  platformAbsorbedCostMicros: number
  totalTokens: number
  unpricedRows: number
  byScene: { sceneCode: string; totalTokens: number; amountMicros: number }[]
  byCostBearer: { costBearerType: string; costBearerId: string; totalTokens: number; amountMicros: number }[]
}

/** 账单行（按 org/site/user/model 分组，可逐行对账）。 */
export interface BillLine {
  billId: number
  orgId: string
  siteId: string
  userId: string
  modelId: string
  inputTokens: number
  outputTokens: number
  callCount: number
  amount: string
  priceVersion: string
}

/** 金额账单（不可变快照，含逐行明细）。 */
export interface Bill {
  id: number
  tenantId: string
  orgId: string
  periodFrom: string
  periodTo: string
  currency: string
  totalAmount: string
  unpricedRows: number
  createdAt: string
  lines: BillLine[]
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

/** 租户技能视图（框架 AgentSkillRepository 的只读投影）。 */
export interface WorkspaceCapabilities {
  skillsWritable: boolean
}

export interface SkillView {
  name: string
  description: string
  source: string
  content: string
  readOnly: boolean
}

export interface SkillRequest {
  tenantId: string
  name: string
  description: string
  content: string
}

/** MCP 目录视图：headers/env 已由服务端掩码。 */
export interface McpServerView {
  name: string
  transport: string
  url?: string | null
  command?: string | null
  args?: string[]
  headers: Record<string, string>
  env: Record<string, string>
  timeout?: number | null
  enabled: boolean
  description?: string | null
  group?: string | null
  toolNamePrefix?: string | null
  status?: string | null
}

/** 工具目录条目：name 为注册名；title 为框架透传的展示名（MCP 工具来自服务器声明，可为 null）。 */
export interface ToolCatalogItem {
  name: string
  title?: string | null
}

export interface ToolCatalogView {
  tools: ToolCatalogItem[]
  agentCount: number
}

export interface McpServerRegisterRequest {
  name: string
  transport: string
  url?: string
  command?: string
  args?: string[]
  headers?: Record<string, string>
  env?: Record<string, string>
  timeout?: number
  description?: string
  group?: string
  toolNamePrefix?: string
}

/** 工作区规则视图。ON_DEMAND / MANUAL 仅登记，不自动注入。 */
export interface AgentRuleView {
  tenantId: string
  name: string
  type: 'ALWAYS' | 'ON_DEMAND' | 'MANUAL'
  description: string
  enabled: boolean
  content: string
  updatedAt: string
}

export interface AgentRuleRequest {
  tenantId: string
  name: string
  type: string
  description: string
  enabled: boolean
  content: string
}

/** 自定义 Agent head（spec 以 YAML 文本在编辑态呈现）。 */
export interface CustomAgentView {
  agentId: string
  spec: Record<string, unknown> | null
  status: 'DRAFT' | 'PUBLISHED'
  tenantId: string
  version: number
  createdBy: string
  createdAt: string
  updatedAt: string
  /** 原始 YAML 文本（含注释与排版）；旧数据为 null，编辑回填时回退 spec 序列化。 */
  rawYaml?: string | null
}

export interface CustomAgentVersionView {
  agentId: string
  version: number
  spec: Record<string, unknown>
  status: string
  operator: string
  createdAt: string
  note: string
}

// ---- 数据库连接池管理 ----

/** 连接池运行态指标（HikariCP MXBean）。 */
export interface PoolRuntimeStats {
  poolName: string
  maximumPoolSize: number
  minimumIdle: number
  activeConnections: number
  idleConnections: number
  totalConnections: number
  threadsAwaitingConnection: number
}

/** 连接池参数现状：片段配置值 + 运行时生效值。 */
export interface PoolTuningView {
  poolName: string
  configuredMaximumPoolSize: number | null
  configuredMinimumIdle: number | null
  effectiveMaximumPoolSize: number
  effectiveMinimumIdle: number
}

/** 池参数调整请求体。 */
export interface PoolTuningRequest {
  maximumPoolSize: number
  minimumIdle: number
}

/** 池运行态与数据库侧统计；非 PostgreSQL 时 database 为 'unavailable'。 */
export interface DatabaseStats {
  pools: PoolRuntimeStats[]
  database: Record<string, unknown> | 'unavailable'
}

export interface PoolConfigView {
  pools: PoolTuningView[]
}

// ---- resilience 阈值管理 ----

export interface ResilienceThresholds {
  slidingWindowSize: number
  failureRateThreshold: number
  limitForPeriod: number
  limitRefreshSeconds: number
  waitOpenSeconds: number
}

export interface ResilienceConfigView {
  effective: ResilienceThresholds
  configured?: ResilienceThresholds
  source: 'fragment' | 'fallback'
}

// ---- JEV 内容安全策略管理 ----

export interface JevHazardSpec {
  id: string
  question: string
  action: 'BLOCK' | 'REVIEW' | 'SUPPORT'
}

export interface JevPolicy {
  enabled: boolean
  checkInput: boolean
  checkOutput: boolean
  checkTrace: boolean
  blockEnabled: boolean
  reviewThreshold: number
  actionThreshold: number
  severityBlockThreshold: number
  hazards: JevHazardSpec[]
}

export interface JevPolicyConfigView {
  configured?: Record<string, unknown>
  source: 'fragment' | 'default'
  effective: JevPolicy
}

// ---- 模型路由 defaults 管理 ----

export interface FineRankingInfo {
  enabled: boolean
  impl: string
  modelId: string
  readOnly: boolean
}

export interface ModelCatalogItem {
  logicalName: string
  type: string
}

export interface ModelRoutingConfigView {
  defaults: Record<string, string>
  configured?: Record<string, string>
  source: 'fragment' | 'fallback'
  auto: FineRankingInfo
  catalog: ModelCatalogItem[]
}

// ---- 部署配置（bootstrap-only，只读） ----

export interface BootstrapConfigItem {
  key: string
  label: string
  value: string
  /** 来源：environment（环境变量注入）/ default（片段默认值）。 */
  source: string
  masked: boolean
}

export interface BootstrapConfigGroup {
  title: string
  items: BootstrapConfigItem[]
}

export interface BootstrapConfigView {
  groups: BootstrapConfigGroup[]
  /** 未解析到租户时的回落租户（与后端 TenantConfig.defaultTenant 同源）。 */
  defaultTenant: string
  /** 多租户轴是否启用。 */
  tenantEnabled: boolean
  note: string
  /** 平台自耗与管理端自观测轨迹的运维租户 ID（旧版本后端未返回时前端回退 yunxi-platform）。 */
  platformTenantId?: string
}

// ---- 灰度切流（durable cutover） ----

/** 切流策略：allTenants 或显式租户集合，决定哪些租户走 Durable 执行内核。 */
export interface DurableCutoverPolicy {
  allTenants: boolean
  tenantIds: string[]
}

/** 切流现状：生效策略、片段配置值与来源。 */
export interface DurableCutoverConfigView {
  effective: DurableCutoverPolicy
  configured?: DurableCutoverPolicy
  source: 'fragment' | 'fallback'
}

// ---- 模型 Provider 白名单（只读） ----

/** 启动期固定的可注册 providerId 集合；目录条目只能引用白名单内的 id。 */
export interface ModelProviderWhitelistView {
  allowedProviderIds: string[]
  spiProviderIds: string[]
}

// ---- 调用身份观测与机构目录 ----

/** 身份候选项：value 始终是原始 ID；展示名按权威 > 自报 > 原始叠加。 */
export interface IdentityCandidate {
  id: string
  displayName: string
  /** DIRECTORY=目录权威名 / REPORTED=第三方自报(未验签) / RAW=无展示名回退原始 ID。 */
  source: 'DIRECTORY' | 'REPORTED' | 'RAW'
}

/** 身份候选查询结果：机构候选 + 用户候选。 */
export interface IdentityCandidates {
  orgs: IdentityCandidate[]
  users: IdentityCandidate[]
}

/** 机构目录条目（管理端维护的权威机构元数据）。 */
export interface OrgDirectory {
  tenantId: string
  orgId: string
  parentOrgId: string
  nature: string
  displayName: string
  updatedAt: string
}

/** 机构目录写入请求（tenant 取路径、updatedAt 服务端生成）。 */
export interface OrgWriteRequest {
  orgId: string
  parentOrgId?: string
  nature?: string
  displayName?: string
}

export type AdminAccountStatus = 'ACTIVE' | 'DISABLED'
export type AdminTenantScope = 'ALL' | 'LIST'

/** 平台管理员账号摘要（列表回显；不携带口令哈希）。 */
export interface AdminUserView {
  username: string
  status: AdminAccountStatus
  updatedAt: string
  menuPermissions: string[]
  tenantScope: AdminTenantScope
  allowedTenantIds: string[]
}

/** 当前登录管理员的授权信息（/v1/admin/users/me，不含口令哈希）。 */
export interface AdminMe {
  username: string
  status: AdminAccountStatus
  menuPermissions: string[]
  tenantScope: AdminTenantScope
  allowedTenantIds: string[]
}

/** 授权表单提交体：菜单权限码 + 租户数据域。 */
export interface AdminGrantRequest {
  menuPermissions: string[]
  tenantScope: AdminTenantScope
  allowedTenantIds: string[]
}
