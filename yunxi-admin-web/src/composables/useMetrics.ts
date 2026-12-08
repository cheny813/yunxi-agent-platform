import { computed, readonly } from 'vue'
import { adminApi } from '../api/client'
import type { MetricSnapshot } from '../api/types'
import { useAsyncResource } from './useAsyncResource'

/** 平台指标面板：全局聚合值，无租户过滤；按名称排序便于查找。 */
export function useMetrics() {
  const {
    data: snapshot,
    pending,
    error,
    reload,
  } = useAsyncResource<MetricSnapshot | null>(
    () => adminApi.metrics.snapshot(),
    null,
  )

  const counters = computed(() =>
    Object.entries(snapshot.value?.counters ?? {}).sort(([a], [b]) => a.localeCompare(b)),
  )
  const gauges = computed(() =>
    Object.entries(snapshot.value?.gauges ?? {}).sort(([a], [b]) => a.localeCompare(b)),
  )

  return {
    snapshot: readonly(snapshot),
    counters,
    gauges,
    pending,
    error: readonly(error),
    reload,
  }
}
