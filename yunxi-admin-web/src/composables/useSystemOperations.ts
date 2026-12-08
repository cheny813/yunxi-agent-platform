import { computed } from 'vue'
import { adminApi } from '../api/client'
import { useAsyncResource } from './useAsyncResource'

/**
 * 系统运行状态摘要：凭证生命周期审计事件（tenantId=system，平台级事件无固定租户归属）
 * + 租户状态分布（反映准入闸门的作用面）。
 *
 * <p>准入判定器 TenantAccessGuard 本身是纯判定、不发审计事件，故摘要采用租户状态分布
 * （guard 判定的输入面，来自真实 tenants API），不展示无事件源支撑的判定计数。</p>
 */
export function useSystemOperations() {
  const tenants = useAsyncResource(() => adminApi.tenants.list(), [])
  // action 是精确匹配，而生命周期事件有 credential.lifecycle / .summary / .error 三种，
  // 故按 platform 归属（tenantId=system）查全量后在前端前缀过滤。
  const credentialEvents = useAsyncResource(
    () => adminApi.audit.query({ tenantId: 'system', limit: 200 }),
    [],
  )

  const tenantStatusCounts = computed(() => {
    const counts = { ACTIVE: 0, SUSPENDED: 0, ARCHIVED: 0 }
    for (const tenant of tenants.data.value) {
      if (tenant.status in counts) counts[tenant.status as keyof typeof counts]++
    }
    return counts
  })

  const credentialLifecycle = computed(() =>
    credentialEvents.data.value
      .filter((event) => event.action.startsWith('credential.lifecycle'))
      .slice(0, 20),
  )

  return {
    tenantStatusCounts,
    credentialLifecycle,
    tenantsPending: tenants.pending,
    tenantsError: tenants.error,
    eventsPending: credentialEvents.pending,
    eventsError: credentialEvents.error,
    reload: () => {
      void tenants.reload()
      void credentialEvents.reload()
    },
  }
}
