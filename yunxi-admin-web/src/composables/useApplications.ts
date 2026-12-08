import { computed, type Ref } from 'vue'
import { adminApi } from '../api/client'
import type { Application } from '../api/types'
import { useAsyncResource } from './useAsyncResource'

export function useApplications() {
  const {
    data: items,
    pending,
    error,
    reload,
  } = useAsyncResource(() => adminApi.applications.list(), [] as readonly Application[])

  const sorted = computed(() =>
    [...items.value].sort((a, b) => a.appId.localeCompare(b.appId)),
  )

  async function register(dto: { appId: string; tenantId: string; displayName?: string }) {
    await adminApi.applications.register(dto)
    await reload()
  }

  async function changeStatus(appId: string, status: string) {
    await adminApi.applications.changeStatus(appId, status)
    await reload()
  }

  return {
    items: items as Ref<readonly Application[]>,
    sorted,
    pending,
    error,
    reload,
    register,
    changeStatus,
  }
}
