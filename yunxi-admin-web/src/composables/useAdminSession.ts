import { computed, shallowRef } from 'vue'

interface AdminSession {
  username: string
  password: string
}

/** 管理端登录态只保存在进程内存：刷新页面即失效，不写 localStorage / sessionStorage。 */
const session = shallowRef<AdminSession | null>(null)

export const isAuthenticated = computed(() => session.value !== null)
export const currentUsername = computed(() => session.value?.username ?? '')

export function signIn(username: string, password: string): void {
  session.value = { username, password }
}

export function signOut(): void {
  session.value = null
}

export function authorizationHeader(): string | undefined {
  const active = session.value
  if (!active) return undefined
  return `Basic ${btoa(`${active.username}:${active.password}`)}`
}
