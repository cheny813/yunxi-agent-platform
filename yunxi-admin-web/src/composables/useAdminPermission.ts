import { computed, ref, shallowRef } from 'vue'
import { adminApi } from '../api/client'
import type { AdminMe } from '../api/types'
import { isAuthenticated } from './useAdminSession'

/**
 * 管理端权限状态：登录后从后端 /me 拉取一次，前端据此过滤菜单与按钮、收缩租户范围。
 * 后端切面才是安全边界；前端隐藏仅为体验，不依赖本状态做安全判定。
 */
const me = shallowRef<AdminMe | null>(null)
const loading = ref(false)

export const currentMe = computed(() => me.value)
export const menuPermissions = computed(() => me.value?.menuPermissions ?? [])
export const tenantScope = computed(() => me.value?.tenantScope ?? 'ALL')
export const allowedTenantIds = computed(() => me.value?.allowedTenantIds ?? [])

/** 是否拥有某菜单权限（后端通配码 * 命中全部）。 */
export function hasMenu(path: string): boolean {
  const codes = menuPermissions.value
  return codes.includes('*') || codes.includes(path)
}

/** 当前用户是否可访问给定租户（前端仅用于收缩选择器；后端切面负责安全校验）。 */
export function canAccessTenant(tenantId: string): boolean {
  return tenantScope.value === 'ALL' || allowedTenantIds.value.includes(tenantId)
}

/** 登录成功后加载权限；失败时清空（fail-closed：无权限即不显示任何菜单）。 */
export async function loadPermissions(): Promise<void> {
  if (!isAuthenticated.value) {
    me.value = null
    return
  }
  loading.value = true
  try {
    me.value = await adminApi.users.me()
  } catch {
    me.value = null
    throw new Error('权限信息加载失败，请重新登录')
  } finally {
    loading.value = false
  }
}

/** 退出登录时清空权限状态。 */
export function clearPermissions(): void {
  me.value = null
}
