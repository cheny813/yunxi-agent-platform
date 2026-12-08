import { readonly, shallowRef, type Ref } from 'vue'
import { adminApi } from '../api/client'
import type { ApplicationCredential } from '../api/types'
import { useAsyncResource } from './useAsyncResource'

export function useCredentials(appId: () => string) {
  const {
    data: items,
    pending,
    error,
    reload,
  } = useAsyncResource(
    () => (appId() ? adminApi.credentials.list(appId()) : Promise.resolve([])),
    [] as readonly ApplicationCredential[],
    { enabled: () => !!appId(), watchKey: appId },
  )

  /** 明文密钥仅此一次展示，关闭弹窗后清空，不持久化。 */
  const lastSecret = shallowRef<string | null>(null)

  async function create(keyId: string) {
    const result = await adminApi.credentials.create({ appId: appId(), keyId })
    lastSecret.value = result.plaintext
    await reload()
  }

  async function rotate(keyId: string) {
    const result = await adminApi.credentials.rotate(appId(), keyId)
    lastSecret.value = result.plaintext
    await reload()
  }

  async function revoke(keyId: string) {
    await adminApi.credentials.revoke(appId(), keyId)
    await reload()
  }

  function dismissSecret() {
    lastSecret.value = null
  }

  return {
    items: items as Ref<readonly ApplicationCredential[]>,
    pending,
    error,
    lastSecret: readonly(lastSecret),
    reload,
    create,
    rotate,
    revoke,
    dismissSecret,
  }
}
