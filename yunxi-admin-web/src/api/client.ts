import type {
  AgentIdentity,
  AgentRuleRequest,
  AdminGrantRequest,
  AdminMe,
  AdminUserView,
  Bill,
  OrgQuotaConfig,
  PriceMetric,
  PriceVersion,
  UsageRecord,
  AgentRuleView,
  Application,
  ApplicationApprovalResult,
  ApplicationCredential,
  ApplicationRegistrationRequest,
  ClaimTokenResult,
  CredentialCreateResult,
  CustomAgentVersionView,
  CustomAgentView,
  BootstrapConfigView,
  DatabaseStats,
  DurableCutoverConfigView,
  DurableCutoverPolicy,
  HealthResponse,
  AdminAuditEvent,
  IdentityCandidates,
  IdentityLink,
  IdentityLinkBindRequest,
  IdentityLinkImportResult,
  JevPolicyConfigView,
  McpServerRegisterRequest,
  McpServerView,
  MetricSnapshot,
  ModelBinding,
  ModelCatalogUpsertRequest,
  ModelCatalogView,
  ModelProbeRequest,
  ModelProbeResult,
  ModelProviderWhitelistView,
  ModelRoutingConfigView,
  OperationRequest,
  OrgDirectory,
  OrgWriteRequest,
  PoolConfigView,
  PoolTuningRequest,
  ResilienceConfigView,
  ToolCatalogView,
  ResilienceThresholds,
  ScheduledRunsPage,
  SkillRequest,
  SkillView,
  TenantRecord,
  TenantStatus,
  TenantQuotaConfig,
  TraceDiagnosisResult,
  DiagnosisProblemPage,
  AiBudgetConfig,
  AiScenePolicy,
  AiCostSummary,
  TraceRecord,
  TraceReplayEvent,
  TraceReplayResult,
  TraceSummary,
  UserQuotaConfig,
  WorkspaceCapabilities,
} from './types'
import { authorizationHeader } from '../composables/useAdminSession'

export class ApiError extends Error {
  constructor(
    readonly status: number,
    message: string,
    readonly traceId: string | null = null,
  ) {
    super(message)
    this.name = 'ApiError'
  }
}

function extractResponseTraceId(response: Response): string | null {
  const direct = response.headers.get('x-yunxi-trace-id')
  if (direct && direct.trim()) return direct.trim()
  const tp = response.headers.get('traceparent')
  if (tp) {
    const parts = tp.split('-')
    if (parts.length >= 4 && parts[1].length === 32) return parts[1]
  }
  return null
}

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  let response: Response
  try {
    response = await fetch(path, {
      credentials: 'same-origin',
      ...init,
      headers: {
        // FormData 由浏览器自带 boundary，不能手动设 JSON Content-Type。
        ...(init?.body instanceof FormData
          ? {}
          : init?.body
            ? { 'Content-Type': 'application/json' }
            : {}),
        ...init?.headers,
        ...(authorizationHeader() ? { Authorization: authorizationHeader()! } : {}),
      },
    })
  } catch (cause) {
    throw new ApiError(0, `网络错误: ${cause instanceof Error ? cause.message : String(cause)}`)
  }
  if (!response.ok) {
    const detail = await response.text().catch(() => '')
    if (response.status === 401 && typeof window !== 'undefined') {
      window.dispatchEvent(new CustomEvent('yunxi-admin-unauthorized'))
    }
    throw new ApiError(response.status, `${response.status} ${detail}`.trim(), extractResponseTraceId(response))
  }
  if (response.status === 204) {
    return undefined as T
  }
  const body = await response.text()
  if (!body.trim()) {
    return undefined as T
  }
  return JSON.parse(body) as T
}

async function requestText(path: string, init?: RequestInit): Promise<string> {
  let response: Response
  try {
    response = await fetch(path, {
      credentials: 'same-origin',
      ...init,
      headers: {
        ...init?.headers,
        ...(authorizationHeader() ? { Authorization: authorizationHeader()! } : {}),
      },
    })
  } catch (cause) {
    throw new ApiError(0, `网络错误: ${cause instanceof Error ? cause.message : String(cause)}`)
  }
  if (!response.ok) {
    const detail = await response.text().catch(() => '')
    if (response.status === 401 && typeof window !== 'undefined') {
      window.dispatchEvent(new CustomEvent('yunxi-admin-unauthorized'))
    }
    throw new ApiError(response.status, `${response.status} ${detail}`.trim(), extractResponseTraceId(response))
  }
  return response.text()
}

const enc = encodeURIComponent

/** 解析后端完整生成的轨迹回放 SSE：每个 span 一个事件，末尾一个 done 汇总。 */
function parseTraceReplaySse(text: string): TraceReplayResult {
  const events: TraceReplayEvent[] = []
  let done: TraceReplayResult['done'] | null = null
  for (const block of text.replace(/\r/g, '').split('\n\n')) {
    const lines = block.split('\n').filter(Boolean)
    const event = lines.find((line) => line.startsWith('event: '))?.slice(7)
    const data = lines.find((line) => line.startsWith('data: '))?.slice(6)
    if (!event || !data) continue
    const payload = JSON.parse(data) as Record<string, unknown>
    if (event === 'span') events.push(payload as unknown as TraceReplayEvent)
    if (event === 'done') {
      done = {
        traceId: String(payload.traceId ?? ''),
        status: String(payload.status ?? ''),
        spanCount: Number(payload.spanCount ?? 0),
      }
    }
  }
  if (!done) throw new ApiError(0, '轨迹回放响应缺少结束事件')
  return { events, done }
}

/**
 * 管理面 API 客户端。按域分组而非单一扁平对象：新增一组管理能力时只加一个域对象，
 * 不改动既有域，符合"高内聚、显式契约"的前端分层。
 */
export const adminApi = {
  applications: {
    list: () => request<Application[]>('/v1/admin/applications'),
    register: (dto: { appId: string; tenantId: string; displayName?: string }) =>
      request<Application>('/v1/admin/applications', { method: 'PUT', body: JSON.stringify(dto) }),
    changeStatus: (appId: string, status: string) =>
      request<Application>(`/v1/admin/applications/${enc(appId)}/status`, {
        method: 'PATCH',
        body: JSON.stringify({ status }),
      }),
  },

  applicationRequests: {
    list: () => request<ApplicationRegistrationRequest[]>('/v1/admin/application-requests'),
    approve: (
      requestId: string,
      dto: { tenantId: string; newTenantDisplayName?: string; endUserAssertionEnabled?: boolean },
    ) =>
      request<ApplicationApprovalResult>(
        `/v1/admin/application-requests/${enc(requestId)}/approve`,
        { method: 'POST', body: JSON.stringify(dto) },
      ),
    reject: (requestId: string, reason: string) =>
      request<ApplicationRegistrationRequest>(
        `/v1/admin/application-requests/${enc(requestId)}/reject`,
        { method: 'POST', body: JSON.stringify({ reason }) },
      ),
    reissueClaim: (requestId: string) =>
      request<ClaimTokenResult>(`/v1/admin/application-requests/${enc(requestId)}/reissue-claim`, {
        method: 'POST',
      }),
  },

  credentials: {
    list: (appId: string) =>
      request<ApplicationCredential[]>(`/v1/admin/application-credentials/${enc(appId)}`),
    create: (dto: { appId: string; keyId: string }) =>
      request<CredentialCreateResult>('/v1/admin/application-credentials', {
        method: 'POST',
        body: JSON.stringify(dto),
      }),
    rotate: (appId: string, keyId: string) =>
      request<CredentialCreateResult>(
        `/v1/admin/application-credentials/${enc(appId)}/${enc(keyId)}/rotate`,
        { method: 'POST' },
      ),
    revoke: (appId: string, keyId: string) =>
      request<void>(`/v1/admin/application-credentials/${enc(appId)}/${enc(keyId)}`, {
        method: 'DELETE',
      }),
  },

  tenants: {
    list: () => request<TenantRecord[]>('/v1/admin/tenants'),
    /** 注册新租户：tenantId 已存在时服务端返回冲突。 */
    create: (tenantId: string, displayName: string) =>
      request<TenantRecord>('/v1/admin/tenants', {
        method: 'POST',
        body: JSON.stringify({ tenantId, displayName }),
      }),
    /** 状态迁移：ACTIVE / SUSPENDED / ARCHIVED。 */
    changeStatus: (tenantId: string, status: TenantStatus) =>
      request<TenantRecord>(`/v1/admin/tenants/${enc(tenantId)}/status`, {
        method: 'PATCH',
        body: JSON.stringify({ status }),
      }),
    /** 只读：某租户被授权取用的 Agent 身份（与运行时授权同一来源）。 */
    listAgents: (tenantId: string) =>
      request<AgentIdentity[]>(`/v1/admin/tenants/${enc(tenantId)}/agents`),
  },

  identityLinks: {
    list: (filter?: { tenantId?: string; channel?: string }) => {
      const params = new URLSearchParams()
      if (filter?.tenantId) params.set('tenantId', filter.tenantId)
      if (filter?.channel) params.set('channel', filter.channel)
      const qs = params.toString()
      return request<IdentityLink[]>(`/v1/admin/identity-links${qs ? `?${qs}` : ''}`)
    },
    bind: (dto: IdentityLinkBindRequest) =>
      request<IdentityLink>('/v1/admin/identity-links', {
        method: 'PUT',
        body: JSON.stringify(dto),
      }),
    unbind: (tenantId: string, channel: string, externalUserKey: string) =>
      request<{ removed: boolean }>(
        `/v1/admin/identity-links/${enc(tenantId)}/${enc(channel)}/${enc(externalUserKey)}`,
        { method: 'DELETE' },
      ),
    /** 上传 CSV 文件批量导入绑定（列序与模板一致，逐条走与单条绑定相同的写入语义）。 */
    uploadCsv: (file: File) => {
      const form = new FormData()
      form.append('file', file)
      return request<IdentityLinkImportResult>('/v1/admin/identity-links/upload', {
        method: 'POST',
        body: form,
      })
    },
  },

  /** 管理审计查询：tenantId 必填（后端红线，不提供跨租户全量）。 */
  audit: {
    query: (params: {
      tenantId: string
      action?: string
      operator?: string
      from?: string
      to?: string
      offset?: number
      limit?: number
    }) => {
      const qs = new URLSearchParams()
      qs.set('tenantId', params.tenantId)
      if (params.action) qs.set('action', params.action)
      if (params.operator) qs.set('operator', params.operator)
      if (params.from) qs.set('from', params.from)
      if (params.to) qs.set('to', params.to)
      if (params.offset !== undefined) qs.set('offset', String(params.offset))
      if (params.limit !== undefined) qs.set('limit', String(params.limit))
      return request<AdminAuditEvent[]>(`/v1/admin/audit?${qs.toString()}`)
    },
  },

  /** 轨迹查询：tenantId 必填；单条读取也带 tenantId，后端校验归属防越权。 */
  traces: {
    query: (params: {
      tenantId: string
      userId?: string
      sessionId?: string
      from?: string
      to?: string
      offset?: number
      limit?: number
      status?: string
      hasErrorOnly?: boolean
    }) => {
      const qs = new URLSearchParams()
      qs.set('tenantId', params.tenantId)
      if (params.userId) qs.set('userId', params.userId)
      if (params.sessionId) qs.set('sessionId', params.sessionId)
      if (params.from) qs.set('from', params.from)
      if (params.to) qs.set('to', params.to)
      if (params.offset !== undefined) qs.set('offset', String(params.offset))
      if (params.limit !== undefined) qs.set('limit', String(params.limit))
      if (params.status) qs.set('status', params.status)
      if (params.hasErrorOnly) qs.set('hasErrorOnly', 'true')
      return request<TraceSummary[]>(`/v1/admin/traces?${qs.toString()}`)
    },
    get: (traceId: string, tenantId: string) =>
      request<TraceRecord>(`/v1/admin/traces/${enc(traceId)}?tenantId=${enc(tenantId)}`),
    diagnose: (traceId: string, tenantId: string, forceRefresh = false) =>
      request<TraceDiagnosisResult>(
        `/v1/admin/traces/${enc(traceId)}/diagnosis?tenantId=${enc(tenantId)}&forceRefresh=${forceRefresh}`,
        { method: 'POST' },
      ),
    replay: (traceId: string, tenantId: string) =>
      requestText(`/v1/admin/traces/${enc(traceId)}/replay?tenantId=${enc(tenantId)}`).then(
        parseTraceReplaySse,
      ),
  },

  diagnostics: {
    problems: (params: {
      tenantId: string
      status?: string
      hasErrorOnly?: boolean
      offset?: number
      limit?: number
    }) => {
      const qs = new URLSearchParams()
      qs.set('tenantId', params.tenantId)
      if (params.status) qs.set('status', params.status)
      if (params.hasErrorOnly) qs.set('hasErrorOnly', 'true')
      qs.set('offset', String(params.offset ?? 0))
      qs.set('limit', String(params.limit ?? 50))
      return request<DiagnosisProblemPage>(`/v1/admin/diagnostics/problems?${qs.toString()}`)
    },
  },

  /** 平台管理员账号：修改口令（成功后旧口令立即失效，须同步更新本地会话凭据）。 */
  account: {
    changePassword: (currentPassword: string, newPassword: string) =>
      request<{ changed: boolean }>('/v1/admin/account/password', {
        method: 'POST',
        body: JSON.stringify({ currentPassword, newPassword }),
      }),
  },

  /** 平台管理员账号全生命周期管理。 */
  users: {
    me: () => request<AdminMe>('/v1/admin/users/me'),
    list: () => request<{ users: AdminUserView[] }>('/v1/admin/users'),
    menuCatalog: () => request<{ codes: string[] }>('/v1/admin/users/menu-catalog'),
    create: (username: string, password: string) =>
      request<{ created: boolean }>('/v1/admin/users', {
        method: 'POST',
        body: JSON.stringify({ username, password }),
      }),
    changeStatus: (username: string, status: 'ACTIVE' | 'DISABLED') =>
      request<{ changed: boolean }>(`/v1/admin/users/${enc(username)}/status`, {
        method: 'POST',
        body: JSON.stringify({ status }),
      }),
    remove: (username: string) =>
      request<{ deleted: boolean }>(`/v1/admin/users/${enc(username)}`, { method: 'DELETE' }),
    grant: (username: string, grant: AdminGrantRequest) =>
      request<{ granted: boolean }>(`/v1/admin/users/${enc(username)}/grant`, {
        method: 'PUT',
        body: JSON.stringify(grant),
      }),
  },

  /** 平台指标快照（全局聚合值，无租户维度）。 */
  metrics: {
    snapshot: () => request<MetricSnapshot>('/v1/admin/metrics'),
  },

  /** 配额覆盖（唯一存储 ConfigCenter）：租户维度四项限额 + 用户维度每日 token。 */
  quota: {
    listTenantQuotas: () => request<TenantQuotaConfig[]>('/v1/admin/quota/tenants'),
    getTenantQuota: (tenantId: string) =>
      request<TenantQuotaConfig>(`/v1/admin/quota/tenants/${enc(tenantId)}`),
    putTenantQuota: (tenantId: string, limits: TenantQuotaConfig) =>
      request<TenantQuotaConfig>(`/v1/admin/quota/tenants/${enc(tenantId)}`, {
        method: 'PUT',
        body: JSON.stringify(limits),
      }),
    deleteTenantQuota: (tenantId: string) =>
      request<{ removed: boolean }>(`/v1/admin/quota/tenants/${enc(tenantId)}`, { method: 'DELETE' }),
    listUserQuotas: (tenantId: string) =>
      request<UserQuotaConfig[]>(`/v1/admin/quota/tenants/${enc(tenantId)}/users`),
    putUserQuota: (tenantId: string, userId: string, limits: { dailyTokenLimit?: number | null; dailyCostLimit?: number | null }) =>
      request<UserQuotaConfig>(`/v1/admin/quota/tenants/${enc(tenantId)}/users/${enc(userId)}`, {
        method: 'PUT',
        body: JSON.stringify(limits),
      }),
    deleteUserQuota: (tenantId: string, userId: string) =>
      request<{ removed: boolean }>(
        `/v1/admin/quota/tenants/${enc(tenantId)}/users/${enc(userId)}`,
        { method: 'DELETE' },
      ),
    /** 机构聚合配额：该机构下所有用户之和的上限（桶键不含 userId）。 */
    listOrgQuotas: (tenantId: string) =>
      request<OrgQuotaConfig[]>(`/v1/admin/quota/tenants/${enc(tenantId)}/orgs`),
    getOrgQuota: (tenantId: string, orgId: string) =>
      request<OrgQuotaConfig>(
        `/v1/admin/quota/tenants/${enc(tenantId)}/orgs/${enc(orgId)}`,
      ),
    putOrgQuota: (tenantId: string, orgId: string, limits: OrgQuotaConfig) =>
      request<OrgQuotaConfig>(`/v1/admin/quota/tenants/${enc(tenantId)}/orgs/${enc(orgId)}`, {
        method: 'PUT',
        body: JSON.stringify(limits),
      }),
    deleteOrgQuota: (tenantId: string, orgId: string) =>
      request<{ removed: boolean }>(
        `/v1/admin/quota/tenants/${enc(tenantId)}/orgs/${enc(orgId)}`,
        { method: 'DELETE' },
      ),
  },

  /** 计费：价目版本（DB 真相源）、金额账单（按账期不可变快照）、用量对账。 */
  billing: {
    putPrice: (
      tenantId: string,
      priceMetric: PriceMetric,
      dto: { modelId?: string; pricePerUnit: number; validFrom: string },
    ) =>
      request<PriceVersion>(`/v1/admin/prices/${enc(tenantId)}/${enc(priceMetric)}`, {
        method: 'PUT',
        body: JSON.stringify(dto),
      }),
    listPrices: (tenantId: string, priceMetric?: PriceMetric, modelId?: string) => {
      const qs = new URLSearchParams()
      if (modelId) qs.set('modelId', modelId)
      if (priceMetric) qs.set('priceMetric', priceMetric)
      const query = qs.toString()
      return request<PriceVersion[]>(`/v1/admin/prices/${enc(tenantId)}${query ? `?${query}` : ''}`)
    },
    generateBill: (tenantId: string, params: { orgId?: string; from: string; to: string }) => {
      const qs = new URLSearchParams()
      if (params.orgId) qs.set('orgId', params.orgId)
      qs.set('from', params.from)
      qs.set('to', params.to)
      return request<Bill>(`/v1/admin/bills/${enc(tenantId)}/generate?${qs.toString()}`, {
        method: 'POST',
      })
    },
    listBills: (tenantId: string, orgId?: string) => {
      const qs = orgId ? `?orgId=${enc(orgId)}` : ''
      return request<Bill[]>(`/v1/admin/bills/${enc(tenantId)}${qs}`)
    },
    billDetail: (tenantId: string, billId: number) =>
      request<Bill>(`/v1/admin/bills/${enc(tenantId)}/${billId}`),
    queryUsage: (
      tenantId: string,
      params: {
        orgId?: string
        modelId?: string
        sceneCode?: string
        costBearerType?: string
        costBearerId?: string
        chargeMode?: string
        from: string
        to: string
      },
    ) => {
      const qs = new URLSearchParams()
      if (params.orgId) qs.set('orgId', params.orgId)
      if (params.modelId) qs.set('modelId', params.modelId)
      if (params.sceneCode) qs.set('sceneCode', params.sceneCode)
      if (params.costBearerType) qs.set('costBearerType', params.costBearerType)
      if (params.costBearerId) qs.set('costBearerId', params.costBearerId)
      if (params.chargeMode) qs.set('chargeMode', params.chargeMode)
      qs.set('from', params.from)
      qs.set('to', params.to)
      return request<UsageRecord[]>(`/v1/admin/usage/${enc(tenantId)}?${qs.toString()}`)
    },
  },

  aiCost: {
    summary: (params: {
      tenantId?: string
      sceneCode?: string
      costBearerType?: string
      costBearerId?: string
      from: string
      to: string
    }) => {
      const qs = new URLSearchParams()
      if (params.tenantId) qs.set('tenantId', params.tenantId)
      if (params.sceneCode) qs.set('sceneCode', params.sceneCode)
      if (params.costBearerType) qs.set('costBearerType', params.costBearerType)
      if (params.costBearerId) qs.set('costBearerId', params.costBearerId)
      qs.set('from', params.from)
      qs.set('to', params.to)
      return request<AiCostSummary>(`/v1/admin/ai-cost/summary?${qs.toString()}`)
    },
    listBudgets: (sceneCode?: string) => {
      const qs = new URLSearchParams()
      if (sceneCode) qs.set('sceneCode', sceneCode)
      const suffix = qs.toString() ? `?${qs.toString()}` : ''
      return request<AiBudgetConfig[]>(`/v1/admin/ai-budgets${suffix}`)
    },
    putBudget: (config: AiBudgetConfig) =>
      request<AiBudgetConfig>('/v1/admin/ai-budgets', {
        method: 'PUT',
        body: JSON.stringify(config),
      }),
    deleteBudget: (budgetKey: string) =>
      request<void>(`/v1/admin/ai-budgets/${enc(budgetKey)}`, { method: 'DELETE' }),
    listScenePolicies: () => request<AiScenePolicy[]>('/v1/admin/ai-scene-policies'),
    putScenePolicy: (policy: AiScenePolicy) =>
      request<AiScenePolicy>('/v1/admin/ai-scene-policies', {
        method: 'PUT',
        body: JSON.stringify(policy),
      }),
    deleteScenePolicy: (sceneCode: string) =>
      request<void>(`/v1/admin/ai-scene-policies/${enc(sceneCode)}`, { method: 'DELETE' }),
  },

  /** 调用身份候选与机构目录：候选来自观测表（自报名叠加目录权威名），目录为管理端权威元数据。 */
  identityCatalog: {
    candidates: (tenantId: string, params?: { appId?: string; orgId?: string; q?: string }) => {
      const qs = new URLSearchParams()
      if (params?.appId) qs.set('appId', params.appId)
      if (params?.orgId) qs.set('orgId', params.orgId)
      if (params?.q) qs.set('q', params.q)
      const query = qs.toString()
      return request<IdentityCandidates>(
        `/v1/admin/identities/${enc(tenantId)}${query ? `?${query}` : ''}`,
      )
    },
    listOrgs: (tenantId: string) => request<OrgDirectory[]>(`/v1/admin/orgs/${enc(tenantId)}`),
    getOrg: (tenantId: string, orgId: string) =>
      request<OrgDirectory>(`/v1/admin/orgs/${enc(tenantId)}/${enc(orgId)}`),
    putOrg: (tenantId: string, dto: OrgWriteRequest) =>
      request<{ tenantId: string; orgId: string }>(`/v1/admin/orgs/${enc(tenantId)}`, {
        method: 'PUT',
        body: JSON.stringify(dto),
      }),
    deleteOrg: (tenantId: string, orgId: string) =>
      request<{ deleted: boolean }>(`/v1/admin/orgs/${enc(tenantId)}/${enc(orgId)}`, {
        method: 'DELETE',
      }),
  },

  /** 调度执行记录查询：tenantId 必填（后端红线），limit 上限 200。 */
  scheduledRuns: {
    query: (params: {
      tenantId: string
      agentId?: string
      status?: string
      offset?: number
      limit?: number
    }) => {
      const qs = new URLSearchParams()
      qs.set('tenantId', params.tenantId)
      if (params.agentId) qs.set('agentId', params.agentId)
      if (params.status) qs.set('status', params.status)
      if (params.offset !== undefined) qs.set('offset', String(params.offset))
      if (params.limit !== undefined) qs.set('limit', String(params.limit))
      return request<ScheduledRunsPage>(`/v1/admin/scheduled-runs?${qs.toString()}`)
    },
  },

  /** 模型目录与租户绑定：保存期校验（连通性测试 + 类型一致），读取路径一律掩码回显。 */
  modelCatalog: {
    list: () => request<ModelCatalogView[]>('/v1/admin/model-catalog'),
    save: (dto: ModelCatalogUpsertRequest) =>
      request<ModelCatalogView>('/v1/admin/model-catalog', {
        method: 'POST',
        body: JSON.stringify(dto),
      }),
    /** 连通性测试：对候选端点真实最小调用（流式一步），失败返回 ok=false 与脱敏错误。 */
    probe: (dto: ModelProbeRequest) =>
      request<ModelProbeResult>('/v1/admin/model-catalog/test', {
        method: 'POST',
        body: JSON.stringify(dto),
      }),
    /** 删除条目：被租户绑定引用时服务端 400 拒绝并列出引用租户。 */
    remove: (logicalName: string) =>
      request<{ deleted: string }>(`/v1/admin/model-catalog/${enc(logicalName)}`, {
        method: 'DELETE',
      }),
    /** 只读白名单：目录条目的 provider 只能引用这里列出的 id，无法从 HTTP 扩充工厂。 */
    providers: () => request<ModelProviderWhitelistView>('/v1/admin/model-catalog/providers'),
  },

  modelBindings: {
    list: () => request<ModelBinding[]>('/v1/admin/model-bindings'),
    save: (dto: ModelBinding) =>
      request<ModelBinding>('/v1/admin/model-bindings', {
        method: 'POST',
        body: JSON.stringify(dto),
      }),
    /** 摘除绑定：该租户回落平台静态路由。 */
    remove: (tenantId: string) =>
      request<{ deleted: string }>(`/v1/admin/model-bindings/${enc(tenantId)}`, {
        method: 'DELETE',
      }),
  },

  /** 工作区配置能力：技能可写后端默认可选，前端据此避免调用未装配的 API。 */
  workspaceConfig: {
    capabilities: () => request<WorkspaceCapabilities>('/v1/admin/workspace-config/capabilities'),
  },

  /** 工作区技能：正文经框架 AgentSkillRepository 读写，列表含内置只读技能。 */
  skills: {
    list: (tenantId: string) => request<SkillView[]>(`/v1/admin/skills?tenantId=${enc(tenantId)}`),
    create: (dto: SkillRequest) =>
      request<SkillView>('/v1/admin/skills', { method: 'POST', body: JSON.stringify(dto) }),
    update: (name: string, dto: SkillRequest) =>
      request<SkillView>(`/v1/admin/skills/${enc(name)}`, {
        method: 'PUT',
        body: JSON.stringify(dto),
      }),
    remove: (name: string, tenantId: string) =>
      request<void>(`/v1/admin/skills/${enc(name)}?tenantId=${enc(tenantId)}`, { method: 'DELETE' }),
  },

  /** MCP 目录：启停与刷新均回写 Nacos 全量快照，列表凭证字段已掩码。 */
  mcpServers: {
    list: () => request<McpServerView[]>('/api/mcp/servers'),
    register: (dto: McpServerRegisterRequest) =>
      request<void>(`/api/mcp/servers?name=${enc(dto.name)}`, {
        method: 'POST',
        body: JSON.stringify(dto),
      }),
    setEnabled: (name: string, enabled: boolean) =>
      request<void>(`/api/mcp/servers/${enc(name)}/enabled?enabled=${enabled}`, { method: 'PUT' }),
    refresh: (name: string) =>
      request<void>(`/api/mcp/servers/${enc(name)}/refresh`, { method: 'POST' }),
    remove: (name: string) =>
      request<void>(`/api/mcp/servers?name=${enc(name)}`, { method: 'DELETE' }),
  },

  /** 工作区规则：ALWAYS 在请求期注入系统提示词，其余类型仅登记。 */
  rules: {
    list: (tenantId: string) => request<AgentRuleView[]>(`/v1/admin/rules?tenantId=${enc(tenantId)}`),
    create: (dto: AgentRuleRequest) =>
      request<AgentRuleView>('/v1/admin/rules', { method: 'POST', body: JSON.stringify(dto) }),
    update: (name: string, dto: AgentRuleRequest) =>
      request<AgentRuleView>(`/v1/admin/rules/${enc(name)}`, {
        method: 'PUT',
        body: JSON.stringify(dto),
      }),
    remove: (name: string, tenantId: string) =>
      request<void>(`/v1/admin/rules/${enc(name)}?tenantId=${enc(tenantId)}`, { method: 'DELETE' }),
  },

  /** 自定义 Agent：保存草稿不装配，发布/回滚后精确重建目标 Agent。 */
  customAgents: {
    list: (tenantId: string) =>
      request<CustomAgentView[]>(`/v1/admin/custom-agents?tenantId=${enc(tenantId)}`),
    save: (dto: { tenantId: string; localName: string; yaml: string; operator: string }) =>
      request<CustomAgentView>('/v1/admin/custom-agents', {
        method: 'POST',
        body: JSON.stringify(dto),
      }),
    publish: (agentId: string, operator: string) =>
      request<CustomAgentView>(`/v1/admin/custom-agents/${enc(agentId)}/publish`, {
        method: 'POST',
        body: JSON.stringify({ operator }),
      }),
    rollback: (agentId: string, version: number, operator: string) =>
      request<CustomAgentView>(
        `/v1/admin/custom-agents/${enc(agentId)}/rollback/${version}`,
        { method: 'POST', body: JSON.stringify({ operator }) },
      ),
    versions: (agentId: string) =>
      request<CustomAgentVersionView[]>(`/v1/admin/custom-agents/${enc(agentId)}/versions`),
    remove: (agentId: string) =>
      request<void>(`/v1/admin/custom-agents/${enc(agentId)}`, { method: 'DELETE' }),
  },
  toolCatalog: {
    list: () => request<ToolCatalogView>('/v1/admin/tool-catalog'),
  },

  /** 数据库连接池管理：运行态统计只读，池参数热调整落配置中心片段。 */
  database: {
    stats: () => request<DatabaseStats>('/v1/admin/database/stats'),
    pools: () => request<PoolConfigView>('/v1/admin/database/pools'),
    putPool: (poolName: string, dto: PoolTuningRequest) =>
      request<Record<string, unknown>>(`/v1/admin/database/pools/${enc(poolName)}`, {
        method: 'PUT',
        body: JSON.stringify(dto),
      }),
  },

  /** resilience 阈值管理：片段为唯一真相（缺失回落 yml），写入后广播热生效。 */
  resilience: {
    get: () => request<ResilienceConfigView>('/v1/admin/resilience'),
    put: (thresholds: ResilienceThresholds) =>
      request<ResilienceThresholds>('/v1/admin/resilience', {
        method: 'PUT',
        body: JSON.stringify(thresholds),
      }),
  },

  /** JEV 内容安全策略管理：片段写入即热生效（消费方逐调用重读）。 */
  jevPolicy: {
    get: () => request<JevPolicyConfigView>('/v1/admin/jev-policy'),
    put: (content: Record<string, unknown>) =>
      request<JevPolicyConfigView['effective']>('/v1/admin/jev-policy', {
        method: 'PUT',
        body: JSON.stringify(content),
      }),
  },

  /** 模型路由 defaults 管理：目录校验 + 片段热生效；auto 段只读。 */
  modelRouting: {
    get: () => request<ModelRoutingConfigView>('/v1/admin/model-routing'),
    put: (defaults: Record<string, string>) =>
      request<{ defaults: Record<string, string> }>('/v1/admin/model-routing', {
        method: 'PUT',
        body: JSON.stringify({ defaults }),
      }),
  },

  /** 部署配置只读展示：连接参数 / 身份模式等引导期配置的当前生效值（敏感值掩码）。 */
  bootstrapConfig: {
    get: () => request<BootstrapConfigView>('/v1/admin/bootstrap-config'),
  },

  /** 灰度切流：人工决策写入 ConfigCenter 片段，经广播热生效；写入即落管理审计。 */
  durableCutover: {
    get: () => request<DurableCutoverConfigView>('/v1/admin/durable/cutover'),
    put: (dto: DurableCutoverPolicy) =>
      request<DurableCutoverPolicy>('/v1/admin/durable/cutover', {
        method: 'PUT',
        body: JSON.stringify(dto),
      }),
  },

  health: () => request<HealthResponse>('/actuator/health'),
}
