import { computed, shallowRef } from 'vue'

interface AdminSession {
  username: string
  password: string
}

const STORAGE_KEY = 'yunxi-admin-session'

function restore(): AdminSession | null {
  try {
    const raw = typeof sessionStorage !== 'undefined' ? sessionStorage.getItem(STORAGE_KEY) : null
    if (!raw) return null
    const parsed = JSON.parse(raw) as AdminSession
    return typeof parsed?.username === 'string' && typeof parsed?.password === 'string'
      ? parsed
      : null
  } catch {
    return null
  }
}

/**
 * 管理端登录态保存在 sessionStorage：同一标签页内刷新保留登录态，关闭标签页即失效。
 * 凭据不进 localStorage（不跨会话落盘）；服务端无会话，认证仍靠每请求携带的 Basic 头。
 */
const session = shallowRef<AdminSession | null>(restore())

function persist(): void {
  if (typeof sessionStorage === 'undefined') return
  if (session.value) {
    sessionStorage.setItem(STORAGE_KEY, JSON.stringify(session.value))
  } else {
    sessionStorage.removeItem(STORAGE_KEY)
  }
}

export const isAuthenticated = computed(() => session.value !== null)
export const currentUsername = computed(() => session.value?.username ?? '')

export function signIn(username: string, password: string): void {
  session.value = { username, password }
  persist()
}

export function signOut(): void {
  session.value = null
  persist()
}

export function authorizationHeader(): string | undefined {
  const active = session.value
  if (!active) return undefined
  return `Basic ${btoa(`${active.username}:${active.password}`)}`
}
