import { shallowRef, type Ref } from 'vue'
import { adminApi } from '../api/client'
import type { AdminAuditEvent } from '../api/types'
import { usePagedList } from './usePagedList'

/** 管理审计查询：tenantId 强制（红线），条件变化自动重载，探测式翻页。 */
export function useAdminAudit() {
  const tenantId = shallowRef('')
  const action = shallowRef('')
  const operator = shallowRef('')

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
  } = usePagedList<AdminAuditEvent>(
    (offset, limit) =>
      adminApi.audit.query({
        tenantId: tenantId.value.trim(),
        action: action.value || undefined,
        operator: operator.value || undefined,
        offset,
        limit,
      }),
    [],
    {
      enabled: () => !!tenantId.value.trim(),
      watchKey: () => `${tenantId.value}|${action.value}|${operator.value}`,
    },
  )

  return {
    items,
    page,
    pageSize,
    hasNext,
    pending,
    error,
    tenantId,
    action,
    operator,
    reload,
    goTo,
    setPageSize,
    resetToFirst,
  }
}
