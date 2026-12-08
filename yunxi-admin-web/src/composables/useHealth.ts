import { computed } from 'vue'
import { adminApi } from '../api/client'
import type { HealthResponse } from '../api/types'
import { useAsyncResource } from './useAsyncResource'

export function useHealth() {
  const { data: response, error, reload } = useAsyncResource<HealthResponse | null>(
    () => adminApi.health(),
    null,
  )

  const overall = computed(() => response.value?.status ?? 'UNKNOWN')

  return {
    response,
    overall,
    error,
    reload,
  }
}
