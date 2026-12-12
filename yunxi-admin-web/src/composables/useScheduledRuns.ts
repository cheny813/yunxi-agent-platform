import { shallowRef } from 'vue'
import { adminApi } from '../api/client'
import type { ScheduledRunsPage } from '../api/types'
import { useAsyncResource } from './useAsyncResource'

/** 每页条数（后端 limit 上限 200）。 */
export const PAGE_SIZE = 50

const EMPTY_PAGE: ScheduledRunsPage = { total: 0, ok: 0, failed: 0, runs: [] }

/**
 * 调度执行记录查询：tenantId 强制（红线），筛选条件变化自动重载，翻页经 offset 触发。
 */
export function useScheduledRuns() {
  const tenantId = shallowRef('')
  const agentId = shallowRef('')
  const status = shallowRef('')
  const offset = shallowRef(0)

  const {
    data: page,
    pending,
    error,
    reload,
  } = useAsyncResource(
    () =>
      tenantId.value.trim()
        ? adminApi.scheduledRuns.query({
            tenantId: tenantId.value.trim(),
            agentId: agentId.value || undefined,
            status: status.value || undefined,
            offset: offset.value,
            limit: PAGE_SIZE,
          })
        : Promise.resolve(EMPTY_PAGE),
    EMPTY_PAGE,
    {
      enabled: () => !!tenantId.value.trim(),
      watchKey: () => `${tenantId.value}|${agentId.value}|${status.value}`,
    },
  )

  return {
    page,
    pending,
    error,
    tenantId,
    agentId,
    status,
    offset,
    reload,
  }
}
