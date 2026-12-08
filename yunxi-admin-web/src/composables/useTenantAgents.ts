import { ref, readonly } from 'vue'
import { adminApi } from '../api/client'
import type { AgentIdentity } from '../api/types'

/**
 * 租户→Agent 只读分配查询：展开某租户行时按需加载，避免首屏 N+1 请求。
 * 复用 useAsyncResource 的语义（pending/error/reload），但 fetcher 依赖参数 tenantId，
 * 故用 ref 存当前 key 并暴露 load(key) 触发。
 */
export function useTenantAgents() {
  const agents = ref<readonly AgentIdentity[]>([])
  const pending = ref(false)
  const error = ref<string | null>(null)
  const loadedTenantId = ref('')
  let controller: AbortController | null = null

  async function load(tenantId: string) {
    loadedTenantId.value = tenantId
    controller?.abort()
    controller = new AbortController()
    const signal = controller.signal
    pending.value = true
    error.value = null
    try {
      const data = await adminApi.tenants.listAgents(tenantId)
      if (signal === controller?.signal) agents.value = data
    } catch (cause) {
      if (cause instanceof DOMException && cause.name === 'AbortError') return
      if (signal === controller?.signal) {
        error.value = cause instanceof Error ? cause.message : String(cause)
        agents.value = []
      }
    } finally {
      if (signal === controller?.signal) pending.value = false
    }
  }

  return {
    agents: readonly(agents),
    pending: readonly(pending),
    error: readonly(error),
    /** 当前已加载的租户 key，供视图判断数据归属（防止切换时短暂显示旧数据）。 */
    loadedTenantId: readonly(loadedTenantId),
    load,
  }
}
