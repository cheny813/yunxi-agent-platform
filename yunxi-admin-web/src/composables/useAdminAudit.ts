import { readonly, shallowRef, type Ref } from 'vue'
import { adminApi } from '../api/client'
import type { AdminAuditEvent } from '../api/types'
import { useAsyncResource } from './useAsyncResource'

/** 管理审计查询：tenantId 强制（红线），条件变化自动重载。 */
export function useAdminAudit() {
  const tenantId = shallowRef('')
  const action = shallowRef('')
  const operator = shallowRef('')

  const {
    data: items,
    pending,
    error,
    reload,
  } = useAsyncResource(
    () =>
      tenantId.value.trim()
        ? adminApi.audit.query({
            tenantId: tenantId.value.trim(),
            action: action.value || undefined,
            operator: operator.value || undefined,
            limit: 100,
          })
        : Promise.resolve([]),
    [] as readonly AdminAuditEvent[],
    { enabled: () => !!tenantId.value.trim(), watchKey: () => `${tenantId.value}|${action.value}|${operator.value}` },
  )

  return {
    items: items as Ref<readonly AdminAuditEvent[]>,
    pending,
    error: readonly(error),
    tenantId,
    action,
    operator,
    reload,
  }
}
