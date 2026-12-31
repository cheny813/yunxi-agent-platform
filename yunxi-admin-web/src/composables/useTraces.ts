import { shallowRef } from 'vue'
import { adminApi } from '../api/client'
import type { TraceRecord } from '../api/types'
import { usePagedList } from './usePagedList'

/** 轨迹查询：tenantId 强制（红线），条件变化自动重载；支持整体状态与错误节点过滤。 */
export function useTraces() {
  const tenantId = shallowRef('')
  const userId = shallowRef('')
  const sessionId = shallowRef('')
  const status = shallowRef('')
  const hasErrorOnly = shallowRef(false)

  const {
    items,
    page,
    pageSize,
    hasNext,
    pending,
    error,
    reload,
    goTo,
    setPageSize,
    resetToFirst,
  } = usePagedList(
    (offset, limit) =>
      adminApi.traces.query({
        tenantId: tenantId.value.trim(),
        userId: userId.value || undefined,
        sessionId: sessionId.value || undefined,
        status: status.value || undefined,
        hasErrorOnly: hasErrorOnly.value || undefined,
        offset,
        limit,
      }),
    [],
    {
      enabled: () => !!tenantId.value.trim(),
      watchKey: () => `${tenantId.value}|${userId.value}|${sessionId.value}|${status.value}|${hasErrorOnly.value}`,
    },
  )

  async function loadDetail(traceId: string): Promise<TraceRecord> {
    return adminApi.traces.get(traceId, tenantId.value.trim())
  }

  return {
    items,
    page,
    pageSize,
    hasNext,
    pending,
    error,
    tenantId,
    userId,
    sessionId,
    status,
    hasErrorOnly,
    reload,
    goTo,
    setPageSize,
    resetToFirst,
    loadDetail,
  }
}
