import { readonly, shallowRef, type Ref } from 'vue'
import { adminApi } from '../api/client'
import type { TraceRecord, TraceSummary } from '../api/types'
import { useAsyncResource } from './useAsyncResource'

/** 轨迹查询：tenantId 强制（红线），条件变化自动重载；详情按需单独拉取。 */
export function useTraces() {
  const tenantId = shallowRef('')
  const userId = shallowRef('')
  const sessionId = shallowRef('')

  const {
    data: items,
    pending,
    error,
    reload,
  } = useAsyncResource(
    () =>
      tenantId.value.trim()
        ? adminApi.traces.query({
            tenantId: tenantId.value.trim(),
            userId: userId.value || undefined,
            sessionId: sessionId.value || undefined,
            limit: 100,
          })
        : Promise.resolve([]),
    [] as readonly TraceSummary[],
    { enabled: () => !!tenantId.value.trim(), watchKey: () => `${tenantId.value}|${userId.value}|${sessionId.value}` },
  )

  /** 单条详情：后端校验 traceId 归属，越权返回 404。 */
  async function loadDetail(traceId: string): Promise<TraceRecord> {
    return adminApi.traces.get(traceId, tenantId.value.trim())
  }

  return {
    items: items as Ref<readonly TraceSummary[]>,
    pending,
    error: readonly(error),
    tenantId,
    userId,
    sessionId,
    reload,
    loadDetail,
  }
}
