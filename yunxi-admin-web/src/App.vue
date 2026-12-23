<script setup lang="ts">
import { computed, onMounted, onUnmounted, reactive, shallowRef } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import { adminApi } from './api/client'
import {
  currentUsername,
  isAuthenticated,
  signIn,
  signOut,
} from './composables/useAdminSession'
import { clearPermissions, hasMenu, loadPermissions } from './composables/useAdminPermission'

import { menuGroups } from './menu'

const route = useRoute()
/** 按当前账号菜单权限过滤后的菜单组（无权限的条目不渲染）。 */
const visibleGroups = computed(() => menuGroups
  .map((group) => ({ ...group, items: group.items.filter((item) => hasMenu(item.path)) }))
  .filter((group) => group.items.length > 0))
/** 嵌套路由（如凭证管理）高亮到一级菜单。 */
const activeMenu = computed(() => `/${route.path.split('/').filter(Boolean)[0] ?? ''}`)
const pageTitle = computed(() => (route.meta.title as string | undefined) ?? '控制台')
const sectionLabel = computed(
  () => menuGroups.find((group) => group.items.some((item) => item.path === activeMenu.value))?.label ?? '控制台',
)
const userInitial = computed(() => (currentUsername.value.trim()[0] ?? 'U').toUpperCase())

const loginForm = reactive({ username: 'admin', password: '' })
const loginPending = shallowRef(false)

async function submitLogin() {
  if (!loginForm.username.trim() || !loginForm.password || loginPending.value) return
  loginPending.value = true
  signIn(loginForm.username.trim(), loginForm.password)
  try {
    await adminApi.applications.list()
    await loadPermissions()
    loginForm.password = ''
    ElMessage.success('登录成功')
  } catch (cause) {
    signOut()
    clearPermissions()
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  } finally {
    loginPending.value = false
  }
}

function logout() {
  signOut()
  clearPermissions()
  ElMessage.success('已退出登录')
}

function onUnauthorized() {
  if (!isAuthenticated.value) return
  signOut()
  clearPermissions()
  ElMessage.warning('登录已失效，请重新登录')
}

onMounted(() => {
  window.addEventListener('yunxi-admin-unauthorized', onUnauthorized)
  // sessionStorage 恢复的登录态：加载一次权限，失败即清空（由 401 事件统一处理）。
  if (isAuthenticated.value) void loadPermissions().catch(() => {})
})
onUnmounted(() => window.removeEventListener('yunxi-admin-unauthorized', onUnauthorized))
</script>

<template>
  <el-dialog draggable
    v-if="!isAuthenticated"
    :model-value="true"
    width="420px"
    class="login-dialog"
    :close-on-click-modal="false"
    :close-on-press-escape="false"
    :show-close="false"
  >
    <template #header>
      <div class="login-brand">
        <span class="brand-mark">Y</span>
        <div>
          <div class="login-brand-name">yunxi 控制台</div>
          <div class="login-brand-sub">平台控制面 · 管理员登录</div>
        </div>
      </div>
    </template>
    <p class="login-hint">凭据保存在当前标签页（sessionStorage），刷新不丢失，关闭标签页或退出后立即失效；本地开发默认账号见 README。</p>
    <el-form label-width="76px" @submit.prevent="submitLogin">
      <el-form-item label="用户名">
        <el-input v-model="loginForm.username" autocomplete="username" placeholder="admin" />
      </el-form-item>
      <el-form-item label="口令">
        <el-input
          v-model="loginForm.password"
          type="password"
          autocomplete="current-password"
          show-password
          placeholder="请输入管理员口令"
          @keyup.enter="submitLogin"
        />
      </el-form-item>
      <el-alert type="info" :closable="false" show-icon>
        生产环境请通过 HTTPS 访问；管理面权限由服务端校验，登录框只负责提交凭据。
      </el-alert>
    </el-form>
    <template #footer>
      <el-button
        type="primary"
        class="login-submit"
        :loading="loginPending"
        :disabled="!loginForm.username.trim() || !loginForm.password"
        @click="submitLogin"
      >
        登录
      </el-button>
    </template>
  </el-dialog>

  <el-container v-else class="admin-shell">
    <el-aside width="248px" class="admin-aside">
      <div class="brand">
        <span class="brand-mark">Y</span>
        <span class="brand-text">yunxi 控制台</span>
      </div>
      <div class="aside-caption">YUNXI CONTROL PLANE</div>
      <el-menu :default-active="activeMenu" router class="admin-menu">
        <el-menu-item-group v-for="group in visibleGroups" :key="group.label">
          <template #title><span class="nav-caption">{{ group.label }}</span></template>
          <el-menu-item v-for="item in group.items" :key="item.path" :index="item.path" :title="item.label">
            <svg class="nav-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor"
              stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
              <path :d="item.icon" />
            </svg>
            <span class="nav-label">{{ item.label }}</span>
          </el-menu-item>
        </el-menu-item-group>
      </el-menu>
      <div class="aside-foot">
        <span class="foot-dot"></span>
        <span class="aside-foot-text">凭据保存在当前标签页（sessionStorage）</span>
      </div>
    </el-aside>
    <el-container>
      <el-header class="admin-header">
        <div class="header-left">
          <span class="crumb-root">云曦平台</span>
          <span class="crumb-sep">/</span>
          <span class="crumb-section">{{ sectionLabel }}</span>
          <span class="crumb-sep">/</span>
          <span class="crumb-current">{{ pageTitle }}</span>
        </div>
        <div class="header-right">
          <span class="plane-chip"><i class="plane-dot"></i>控制面</span>
          <span class="header-divider"></span>
          <div class="user-chip">
            <span class="avatar">{{ userInitial }}</span>
            <span class="user-name">{{ currentUsername }}</span>
          </div>
          <el-button link class="logout-btn" @click="logout">退出</el-button>
        </div>
      </el-header>
      <el-main class="admin-main">
        <section class="content-panel">
          <RouterView />
        </section>
      </el-main>
    </el-container>
  </el-container>
</template>

<style scoped>
.admin-shell { height: 100vh; overflow: hidden; }
.admin-aside {
  display: flex;
  flex-direction: column;
  min-height: 0;
  background:
    radial-gradient(560px 280px at 0% 0%, rgba(59, 134, 255, 0.18), transparent 72%),
    linear-gradient(180deg, #0d1a30 0%, #111f38 55%, #0c1830 100%);
  border-right: 1px solid rgba(255, 255, 255, 0.06);
  box-shadow: 4px 0 24px rgba(12, 24, 48, 0.12);
}
.brand { display: flex; align-items: center; gap: 11px; padding: 24px 20px 4px; }
.brand-mark {
  display: inline-flex; align-items: center; justify-content: center;
  flex-shrink: 0;
  width: 36px; height: 36px; border-radius: 11px;
  background: linear-gradient(135deg, #4a90ff, #17bf95);
  box-shadow: 0 6px 16px rgba(47, 125, 255, 0.32), inset 0 1px 0 rgba(255, 255, 255, 0.35);
  color: #fff; font-size: 18px; font-weight: 700;
}
.brand-text { color: #fff; font-size: 17px; font-weight: 700; letter-spacing: 0.2px; }
.aside-caption { padding: 0 20px 16px 67px; color: #6f86a6; font-size: 10px; font-weight: 600; letter-spacing: 1.3px; }
.admin-menu {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  border-right: none;
  background: transparent;
  padding-bottom: 12px;
  --el-menu-text-color: #aebdd2;
  --el-menu-hover-text-color: #ffffff;
  --el-menu-active-color: #ffffff;
  --el-menu-hover-bg-color: rgba(255, 255, 255, 0.07);
  --el-menu-bg-color: transparent;
  --el-menu-item-height: 42px;
}
.admin-menu :deep(.el-menu-item-group__title) {
  padding: 14px 22px 6px;
  color: #6f86a6;
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 1px;
}
.nav-caption { user-select: none; }
.admin-menu :deep(.el-menu-item) {
  display: flex;
  align-items: center;
  gap: 11px;
  height: 42px;
  line-height: 42px;
  margin: 2px 12px;
  padding: 0 12px !important;
  border-radius: 9px;
  font-size: 13.5px;
  transition: background 0.2s, color 0.2s;
}
.admin-menu :deep(.el-menu-item.is-active) {
  position: relative;
  background: linear-gradient(90deg, rgba(59, 134, 255, 0.34), rgba(59, 134, 255, 0.09));
  color: #fff;
  font-weight: 600;
}
.admin-menu :deep(.el-menu-item.is-active)::before {
  content: "";
  position: absolute;
  left: 0; top: 9px; bottom: 9px;
  width: 3px;
  border-radius: 0 3px 3px 0;
  background: #6ba6ff;
}
.admin-menu :deep(.el-menu-item:focus-visible) { outline: 2px solid #79bbff; outline-offset: -2px; }
.nav-icon { flex-shrink: 0; width: 17px; height: 17px; opacity: 0.85; }
.admin-menu :deep(.el-menu-item.is-active) .nav-icon { opacity: 1; color: #8fbcff; }
.aside-foot {
  display: flex; align-items: center; gap: 8px;
  padding: 14px 20px 18px;
  border-top: 1px solid rgba(255, 255, 255, 0.07);
  color: #7288a6; font-size: 11px;
}
.foot-dot { width: 6px; height: 6px; flex-shrink: 0; border-radius: 50%; background: #17bf95; box-shadow: 0 0 0 3px rgba(23, 191, 149, 0.14); }

.admin-header {
  display: flex; align-items: center; justify-content: space-between;
  height: 66px; padding: 0 28px;
  background: rgba(255, 255, 255, 0.86);
  border-bottom: 1px solid #e6ecf5;
  backdrop-filter: blur(14px);
}
.header-left, .header-right { display: flex; align-items: center; }
.header-left { gap: 10px; font-size: 13px; }
.crumb-root, .crumb-section { color: #7889a1; }
.crumb-sep { color: #c8d3e3; }
.crumb-current { color: #14243b; font-weight: 650; }
.header-right { gap: 14px; }
.plane-chip {
  display: inline-flex; align-items: center; gap: 7px;
  padding: 5px 11px; border-radius: 999px;
  background: #eaf7f1; color: #0f8f66; font-size: 12px; font-weight: 600;
}
.plane-dot { width: 6px; height: 6px; border-radius: 50%; background: #10b981; box-shadow: 0 0 0 3px rgba(16, 185, 129, 0.16); }
.header-divider { width: 1px; height: 20px; background: #e6ecf5; }
.user-chip { display: flex; align-items: center; gap: 8px; }
.avatar {
  display: inline-flex; align-items: center; justify-content: center;
  width: 30px; height: 30px; border-radius: 10px;
  background: linear-gradient(135deg, #3b86ff, #10b981);
  color: #fff; font-size: 13px; font-weight: 700;
}
.user-name { color: #14243b; font-size: 13px; font-weight: 600; }
.logout-btn { color: #5b6b82 !important; font-size: 13px; }

.admin-main { padding: 22px 26px 36px; background: transparent; overflow-y: auto; }
.content-panel {
  position: relative;
  min-height: calc(100vh - 124px);
  padding: 22px 24px 24px;
  background: rgba(255, 255, 255, 0.96);
  border: 1px solid #e6ecf5;
  border-radius: 16px;
  box-shadow: 0 12px 32px rgba(20, 36, 59, 0.09);
  overflow: hidden;
}
.content-panel::before {
  content: "";
  position: absolute; top: 0; left: 0; right: 0; height: 3px;
  background: linear-gradient(90deg, #3b86ff, #10b981 55%, transparent);
  opacity: 0.85;
}

.login-brand { display: flex; align-items: center; gap: 12px; }
.login-brand-name { color: #14243b; font-size: 17px; font-weight: 700; }
.login-brand-sub { margin-top: 3px; color: #7889a1; font-size: 12px; }
.login-hint { margin: 0 0 18px; color: #5b6b82; font-size: 13px; line-height: 1.7; }
.login-submit { width: 100%; }

@media (max-width: 1100px) {
  .admin-aside { width: 76px !important; }
  .brand { justify-content: center; padding: 20px 0 10px; }
  .brand-text, .aside-caption, .nav-label, .aside-foot-text { display: none; }
  .admin-menu :deep(.el-menu-item-group__title) { padding: 12px 0 4px; text-align: center; font-size: 0; }
  .admin-menu :deep(.el-menu-item-group__title)::after { content: "···"; color: #6f86a6; font-size: 12px; letter-spacing: 2px; }
  .admin-menu :deep(.el-menu-item) { justify-content: center; padding: 0 !important; }
  .aside-foot { justify-content: center; padding: 14px 0 18px; }
  .admin-header { padding: 0 18px; }
  .admin-main { padding: 18px 18px 28px; }
}
@media (max-width: 640px) {
  .crumb-root, .crumb-section, .crumb-sep, .plane-chip, .header-divider, .user-name { display: none; }
  .header-right { gap: 8px; }
  .content-panel { padding: 18px 14px; }
}
</style>
