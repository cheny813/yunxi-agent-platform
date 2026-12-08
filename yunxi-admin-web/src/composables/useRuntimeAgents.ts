import { computed, readonly, shallowRef, type Ref } from 'vue'
import { adminApi } from '../api/client'
import type {
  OperationRequest,
  RuntimeAgentDefinition,
  RuntimeAgentDeriveRequest,
  RuntimeAgentVersion,
} from '../api/types'
import { useAsyncResource } from './useAsyncResource'

/**
 * 在线 Agent 管理：模板派生（草稿）→ 发布 → 回滚 → 摘除。
 * 能力段全部继承模板，前端只提交可覆盖的展示字段与白名单内技能裁剪。
 */
export function useRuntimeAgents() {
  const {
    data: items,
    pending,
    error,
    reload,
  } = useAsyncResource(
    () => adminApi.runtimeAgents.list(),
    [] as readonly RuntimeAgentDefinition[],
  )

  const sorted = computed(() =>
    [...items.value].sort((a, b) => a.agentId.localeCompare(b.agentId)),
  )

  /** 版本历史按 agentId 缓存，避免重复拉取。 */
  const versions = shallowRef<readonly RuntimeAgentVersion[]>([])
  const versionsFor = shallowRef('')
  const versionsPending = shallowRef(false)

  async function loadVersions(agentId: string) {
    versionsFor.value = agentId
    versionsPending.value = true
    try {
      versions.value = await adminApi.runtimeAgents.versions(agentId)
    } finally {
      versionsPending.value = false
    }
  }

  async function definitionYaml(agentId: string, version?: number) {
    return adminApi.runtimeAgents.definition(agentId, version)
  }

  async function derive(dto: RuntimeAgentDeriveRequest) {
    await adminApi.runtimeAgents.derive(dto)
    await reload()
  }

  async function publish(agentId: string, op: OperationRequest) {
    await adminApi.runtimeAgents.publish(agentId, op)
    await reload()
  }

  async function rollback(agentId: string, version: number, op: OperationRequest) {
    await adminApi.runtimeAgents.rollback(agentId, version, op)
    await reload()
  }

  async function remove(agentId: string, op: OperationRequest) {
    await adminApi.runtimeAgents.remove(agentId, op)
    await reload()
  }

  return {
    items: items as Ref<readonly RuntimeAgentDefinition[]>,
    sorted,
    pending,
    error: readonly(error),
    versions: readonly(versions),
    versionsFor: readonly(versionsFor),
    versionsPending: readonly(versionsPending),
    reload,
    loadVersions,
    definitionYaml,
    derive,
    publish,
    rollback,
    remove,
  }
}
