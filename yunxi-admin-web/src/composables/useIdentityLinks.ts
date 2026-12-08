import { readonly, shallowRef, type Ref } from 'vue'
import { adminApi } from '../api/client'
import type { IdentityLink, IdentityLinkBindRequest } from '../api/types'
import { useAsyncResource } from './useAsyncResource'

/** 渠道身份绑定管理：把第三方渠道原始用户标识归一到平台统一身份。 */
export function useIdentityLinks() {
  const tenantFilter = shallowRef('')
  const channelFilter = shallowRef('')

  const {
    data: items,
    pending,
    error,
    reload,
  } = useAsyncResource(
    () =>
      adminApi.identityLinks.list({
        tenantId: tenantFilter.value || undefined,
        channel: channelFilter.value || undefined,
      }),
    [] as readonly IdentityLink[],
    {
      watchKey: () => `${tenantFilter.value}|${channelFilter.value}`,
    },
  )

  async function bind(dto: IdentityLinkBindRequest) {
    await adminApi.identityLinks.bind(dto)
    await reload()
  }

  async function unbind(link: IdentityLink) {
    await adminApi.identityLinks.unbind(link.tenantId, link.channel, link.externalUserKey)
    await reload()
  }

  return {
    items: items as Ref<readonly IdentityLink[]>,
    pending,
    error: readonly(error),
    tenantFilter,
    channelFilter,
    reload,
    bind,
    unbind,
  }
}
