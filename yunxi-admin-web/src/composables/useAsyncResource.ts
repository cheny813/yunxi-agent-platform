import { onMounted, readonly, shallowRef, watch, type Ref } from 'vue'

/**
 * 异步资源管理模板：统一 pending / error / reload 状态机。
 * 业务侧只提供 fetcher（及可选的前置条件），不重复样板代码。
 *
 * 用法：
 *   const { data: items, pending, error, reload } = useAsyncResource(
 *     () => adminApi.listApplications(), []
 *   )
 *   const { data: items, pending, error, reload } = useAsyncResource(
 *     () => (appId() ? adminApi.listCredentials(appId()) : Promise.resolve([])),
 *     [],
 *     { enabled: () => !!appId(), watchKey: () => appId() }
 *   )
 */
export function useAsyncResource<T>(
  fetcher: (signal?: AbortSignal) => Promise<T>,
  initial: T,
  options: {
    /** 为 false 时跳过自动加载与 reload，避免无效请求（如依赖尚未选中的父项）。 */
    enabled?: () => boolean
    /** 依赖 key 变化时自动 reload（如路由参数变化）。 */
    watchKey?: () => string | number | undefined
    /** 是否在挂载时自动加载，默认 true。 */
    immediate?: boolean
  } = {},
) {
  const data = shallowRef<T>(initial) as Ref<T>
  const pending = shallowRef(false)
  const error = shallowRef<string | null>(null)
  /** 重复 reload 时取消上一次请求，避免竞态覆盖。 */
  let controller: AbortController | null = null

  async function reload() {
    if (options.enabled && !options.enabled()) return
    controller?.abort()
    controller = new AbortController()
    const signal = controller.signal
    pending.value = true
    error.value = null
    try {
      data.value = await fetcher(signal)
    } catch (cause) {
      // 主动取消是竞态防护，不是用户可见错误。
      if (cause instanceof DOMException && cause.name === 'AbortError') return
      error.value = cause instanceof Error ? cause.message : String(cause)
    } finally {
      if (signal === controller?.signal) pending.value = false
    }
  }

  if (options.watchKey) {
    let last = options.watchKey()
    // 首次变化由 immediate / 手动 reload 覆盖，跳过重复请求。
    watch(
      () => options.watchKey!(),
      (next) => {
        if (next === last) return
        last = next
        void reload()
      },
    )
  }

  if (options.immediate !== false) {
    onMounted(() => {
      void reload()
    })
  }

  return {
    data: readonly(data),
    pending: readonly(pending),
    error: readonly(error),
    reload,
  }
}
