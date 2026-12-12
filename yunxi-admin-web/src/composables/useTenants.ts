import { computed, readonly, type Ref } from 'vue'
import { adminApi } from '../api/client'
import type { TenantRecord, TenantStatus } from '../api/types'
import { useAsyncResource } from './useAsyncResource'

/** 租户生命周期管理：注册、列表与状态迁移。 */
export function useTenants() {
  const {
    data: items,
    pending,
    error,
    reload,
  } = useAsyncResource(() => adminApi.tenants.list(), [] as readonly TenantRecord[])

  const sorted = computed(() =>
    [...items.value].sort((a, b) => a.tenantId.localeCompare(b.tenantId)),
  )

  async function create(tenantId: string, displayName: string) {
    await adminApi.tenants.create(tenantId, displayName)
    await reload()
  }

  async function changeStatus(tenantId: string, status: TenantStatus) {
    await adminApi.tenants.changeStatus(tenantId, status)
    await reload()
  }

  return {
    items: items as Ref<readonly TenantRecord[]>,
    sorted,
    pending,
    error: readonly(error),
    reload,
    create,
    changeStatus,
  }
}

/** 租户下拉/表格统一显示形态：租户ID（租户名）；未登记名称时只显示 ID。 */
export function tenantLabel(tenant: TenantRecord): string {
  return tenant.displayName ? `${tenant.tenantId}（${tenant.displayName}）` : tenant.tenantId
}
