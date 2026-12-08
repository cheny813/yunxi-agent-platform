import type {
  AgentIdentity,
  Application,
  ApplicationCredential,
  CredentialCreateResult,
  HealthResponse,
  AdminAuditEvent,
  IdentityLink,
  IdentityLinkBindRequest,
  MetricSnapshot,
  OperationRequest,
  RuntimeAgentDefinition,
  RuntimeAgentDeriveRequest,
  RuntimeAgentVersion,
  TenantRecord,
  TenantStatus,
  TraceRecord,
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
        ...(init?.body ? { 'Content-Type': 'application/json' } : {}),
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
      return request<TraceRecord[]>(`/v1/admin/traces?${qs.toString()}`)
    },
    get: (traceId: string, tenantId: string) =>
      request<TraceRecord>(`/v1/admin/traces/${enc(traceId)}?tenantId=${enc(tenantId)}`),
  },

  /** 平台指标快照（全局聚合值，无租户维度）。 */
  metrics: {
    snapshot: () => request<MetricSnapshot>('/v1/admin/metrics'),
  },

  health: () => request<HealthResponse>('/actuator/health'),
}
