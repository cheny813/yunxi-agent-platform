import { computed, readonly, shallowRef, type Ref } from 'vue'
import { adminApi } from '../api/client'
import type { BootstrapConfigView, TenantRecord, TenantStatus } from '../api/types'
import { canAccessTenant, currentMe } from './useAdminPermission'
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
    [...items.value]
      .filter((tenant) => currentMe.value === null || canAccessTenant(tenant.tenantId))
      .sort((a, b) => a.tenantId.localeCompare(b.tenantId)),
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

/** 只读引导配置单例：提供写入侧默认租户，观测页共享一次请求。 */
const bootstrapConfig = shallowRef<BootstrapConfigView | null>(null)
const bootstrapPending = shallowRef(false)
const bootstrapError = shallowRef<string | null>(null)
let bootstrapInflight: Promise<void> | null = null

export function useBootstrapConfig() {
  function reload(): Promise<void> {
    if (bootstrapInflight) return bootstrapInflight
    bootstrapPending.value = true
    bootstrapError.value = null
    bootstrapInflight = adminApi.bootstrapConfig.get()
      .then((view) => { bootstrapConfig.value = view })
      .catch((cause) => {
        bootstrapConfig.value = null
        bootstrapError.value = cause instanceof Error ? cause.message : String(cause)
      })
      .finally(() => { bootstrapPending.value = false; bootstrapInflight = null })
    return bootstrapInflight
  }
  return {
    config: readonly(bootstrapConfig),
    pending: readonly(bootstrapPending),
    error: readonly(bootstrapError),
    reload,
  }
}

/**
 * 观测查询可用租户：已登记租户 + 写入侧默认租户（未登记时补入，仍受数据权限收缩）。
 * 租户注册表仍由 useTenants 保持单一真相源；此视图只用于只读查询选择器，不提供生命周期操作。
 */
export function useObservableTenants() {
  const { sorted } = useTenants()
  const bootstrap = useBootstrapConfig()
  const observable = computed<TenantRecord[]>(() => {
    const list = [...sorted.value]
    const fallback = bootstrap.config.value?.defaultTenant
    if (fallback && canAccessTenant(fallback) && !list.some((t) => t.tenantId === fallback)) {
      list.unshift({
        tenantId: fallback,
        status: 'ACTIVE',
        displayName: '默认租户（未登记）',
        createdAt: '',
        updatedAt: '',
      })
    }
    return list
  })
  return { tenants: observable, ...bootstrap }
}
