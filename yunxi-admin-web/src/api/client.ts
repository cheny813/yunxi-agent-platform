import type {
  AgentIdentity,
  Application,
  ApplicationCredential,
  CredentialCreateResult,
  HealthResponse,
  AdminAuditEvent,
  IdentityLink,
  IdentityLinkBindRequest,
  IdentityLinkImportResult,
  MetricSnapshot,
  ModelBinding,
  ModelCatalogUpsertRequest,
  ModelCatalogView,
  ModelProbeRequest,
  ModelProbeResult,
  OperationRequest,
  RuntimeAgentDefinition,
  RuntimeAgentDeriveRequest,
  RuntimeAgentVersion,
  ScheduledRunsPage,
  TenantRecord,
  TenantStatus,
  TenantQuotaConfig,
  TraceRecord,
  TraceReplayEvent,
  TraceReplayResult,
  TraceSummary,
  UserQuotaConfig,
} from './types'
import { authorizationHeader } from '../composables/useAdminSession'

export class ApiError extends Error {
  constructor(
    readonly status: number,
    message: string,
  ) {
    super(message)
    this.name = 'ApiError'
  }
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
    throw new ApiError(response.status, `${response.status} ${detail}`.trim())
  }
  if (response.status === 204) {
    return undefined as T
  }
  return (await response.json()) as T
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
    throw new ApiError(response.status, `${response.status} ${detail}`.trim())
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

  runtimeAgents: {
    list: () => request<RuntimeAgentDefinition[]>('/v1/admin/runtime-agents'),
    /** 只读查看定义 YAML：version 省略时取当前定义。 */
    definition: (agentId: string, version?: number) =>
      requestText(
        `/v1/admin/runtime-agents/${enc(agentId)}/definition${version === undefined ? '' : `?version=${version}`}`,
      ),
    derive: (dto: RuntimeAgentDeriveRequest) =>
      request<RuntimeAgentDefinition>('/v1/admin/runtime-agents/derive', {
        method: 'POST',
        body: JSON.stringify(dto),
      }),
    publish: (agentId: string, op?: OperationRequest) =>
      request<RuntimeAgentDefinition>(`/v1/admin/runtime-agents/${enc(agentId)}/publish`, {
        method: 'POST',
        body: op ? JSON.stringify(op) : undefined,
      }),
    rollback: (agentId: string, version: number, op?: OperationRequest) =>
      request<RuntimeAgentDefinition>(
        `/v1/admin/runtime-agents/${enc(agentId)}/rollback/${version}`,
        { method: 'POST', body: op ? JSON.stringify(op) : undefined },
      ),
    versions: (agentId: string) =>
      request<RuntimeAgentVersion[]>(`/v1/admin/runtime-agents/${enc(agentId)}/versions`),
    remove: (agentId: string, op?: OperationRequest) =>
      request<void>(`/v1/admin/runtime-agents/${enc(agentId)}`, {
        method: 'DELETE',
        body: op ? JSON.stringify(op) : undefined,
      }),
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
    }) => {
      const qs = new URLSearchParams()
      qs.set('tenantId', params.tenantId)
      if (params.userId) qs.set('userId', params.userId)
      if (params.sessionId) qs.set('sessionId', params.sessionId)
      if (params.from) qs.set('from', params.from)
      if (params.to) qs.set('to', params.to)
      if (params.offset !== undefined) qs.set('offset', String(params.offset))
      if (params.limit !== undefined) qs.set('limit', String(params.limit))
      return request<TraceSummary[]>(`/v1/admin/traces?${qs.toString()}`)
    },
    get: (traceId: string, tenantId: string) =>
      request<TraceRecord>(`/v1/admin/traces/${enc(traceId)}?tenantId=${enc(tenantId)}`),
    replay: (traceId: string, tenantId: string) =>
      requestText(`/v1/admin/traces/${enc(traceId)}/replay?tenantId=${enc(tenantId)}`).then(
        parseTraceReplaySse,
      ),
  },

  /** 平台管理员账号：修改口令（成功后旧口令立即失效，须同步更新本地会话凭据）。 */
  account: {
    changePassword: (currentPassword: string, newPassword: string) =>
      request<{ changed: boolean }>('/v1/admin/account/password', {
        method: 'POST',
        body: JSON.stringify({ currentPassword, newPassword }),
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
    putUserQuota: (tenantId: string, userId: string, dailyTokenLimit: number) =>
      request<UserQuotaConfig>(`/v1/admin/quota/tenants/${enc(tenantId)}/users/${enc(userId)}`, {
        method: 'PUT',
        body: JSON.stringify({ dailyTokenLimit }),
      }),
    deleteUserQuota: (tenantId: string, userId: string) =>
      request<{ removed: boolean }>(
        `/v1/admin/quota/tenants/${enc(tenantId)}/users/${enc(userId)}`,
        { method: 'DELETE' },
      ),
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

  health: () => request<HealthResponse>('/actuator/health'),
}
