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

/** 在线创建 Agent 的定义头（与发布包物理隔离，agentId 强制 runtime:<tenantId>:<localName>）。 */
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
  /** 创建者由后端强制必填（审计追溯），前端不提供空值。 */
  createdBy: string
}

export interface OperationRequest {
  operator?: string
  note?: string
}

export interface HealthResponse {
  status: string
  components?: Record<string, { status: string }>
}
