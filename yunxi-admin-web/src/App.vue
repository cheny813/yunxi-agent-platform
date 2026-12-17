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

/** 内联描边图标，避免为导航引入额外图标库。 */
const icons = {
  grid: 'M4 4h6v6H4zM14 4h6v6h-6zM4 14h6v6H4zM14 14h6v6h-6z',
  users: 'M16 20v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2 M9 10a4 4 0 1 0 0-8 4 4 0 0 0 0 8 M22 20v-2a4 4 0 0 0-3-3.87 M16 2.13a4 4 0 0 1 0 7.75',
  sliders: 'M4 6h16 M4 12h16 M4 18h16 M9 4v4 M15 10v4 M7 16v4',
  link: 'M10 13a5 5 0 0 0 7.54.54l3-3a5 5 0 0 0-7.07-7.07l-1.72 1.71 M14 11a5 5 0 0 0-7.54-.54l-3 3a5 5 0 0 0 7.07 7.07l1.71-1.71',
  cpu: 'M6 5h12a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2z M9 9h6v6H9z M9 1v3 M15 1v3 M9 20v3 M15 20v3 M1 9h3 M1 15h3 M20 9h3 M20 15h3',
  layers: 'M12 2 2 7l10 5 10-5-10-5z M2 17l10 5 10-5 M2 12l10 5 10-5',
  branch: 'M6 3v12 M6 21a3 3 0 1 0 0-6 3 3 0 0 0 0 6z M18 6a3 3 0 1 0 0-6 3 3 0 0 0 0 6z M18 6v3a3 3 0 0 1-3 3H9',
  clipboard: 'M9 4h6a1 1 0 0 1 1 1v1h2a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2h2V5a1 1 0 0 1 1-1z M8 12h8 M8 16h5',
  activity: 'M22 12h-4l-3 9L9 3l-3 9H2',
  chart: 'M4 20V10 M10 20V4 M16 20v-7 M22 20H2',
  clock: 'M12 22a10 10 0 1 0 0-20 10 10 0 0 0 0 20z M12 6v6l4 2',
  server: 'M3 4h18v6H3z M3 14h18v6H3z M7 7h.01 M7 17h.01',
  shield: 'M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10z M9 12l2 2 4-4',
  map: 'M9 4 3 6v14l6-2 6 2 6-2V4l-6 2-6-2z M9 4v14 M15 6v14',
} as const

/** 菜单元数据：与 router 的 meta.title 对齐，新增页面只需追加一项。 */
const menuGroups: { label: string; items: { path: string; label: string; icon: string }[] }[] = [
  {
    label: '概念导览',
    items: [
      { path: '/concepts', label: '概念关系图', icon: icons.map },
    ],
  },
  {
    label: '资源与身份',
    items: [
      { path: '/applications', label: '应用管理', icon: icons.grid },
      { path: '/tenants', label: '租户管理', icon: icons.users },
      { path: '/quota', label: '配额管理', icon: icons.sliders },
      { path: '/orgs', label: '机构目录', icon: icons.branch },
      { path: '/identity-links', label: '渠道身份绑定', icon: icons.link },
    ],
  },
  {
    label: '计量与计费',
    items: [
      { path: '/prices', label: '价目管理', icon: icons.sliders },
      { path: '/bills', label: '金额账单', icon: icons.clipboard },
      { path: '/usage', label: '用量对账', icon: icons.chart },
    ],
  },
  {
    label: '模型与编排',
    items: [
      { path: '/workspace-config', label: '工作区配置', icon: icons.layers },
      { path: '/model-catalog', label: '模型目录', icon: icons.layers },
      { path: '/model-bindings', label: '租户模型绑定', icon: icons.branch },
      { path: '/model-routing', label: '模型路由默认值', icon: icons.sliders },
    ],
  },
  {
    label: '观测与治理',
    items: [
      { path: '/audit', label: '管理审计', icon: icons.clipboard },
      { path: '/traces', label: '轨迹查询', icon: icons.activity },
      { path: '/metrics', label: '运行指标', icon: icons.chart },
      { path: '/scheduled-runs', label: '调度执行记录', icon: icons.clock },
      { path: '/resilience', label: '韧性阈值', icon: icons.activity },
      { path: '/durable-cutover', label: '灰度切流', icon: icons.branch },
      { path: '/jev-policy', label: 'JEV 内容安全策略', icon: icons.shield },
    ],
  },
  {
    label: '系统',
    items: [
      { path: '/system', label: '系统状态', icon: icons.server },
      { path: '/database', label: '数据库连接池', icon: icons.server },
      { path: '/deployment-config', label: '部署配置', icon: icons.server },
      { path: '/account', label: '账号安全', icon: icons.shield },
    ],
  },
]

const route = useRoute()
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
    loginForm.password = ''
    ElMessage.success('登录成功')
  } catch (cause) {
    signOut()
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  } finally {
    loginPending.value = false
  }
}

function logout() {
  signOut()
  ElMessage.success('已退出登录')
}

function onUnauthorized() {
  if (!isAuthenticated.value) return
  signOut()
  ElMessage.warning('登录已失效，请重新登录')
}

onMounted(() => window.addEventListener('yunxi-admin-unauthorized', onUnauthorized))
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
    <p class="login-hint">凭据仅保存在当前页面内存中，刷新或退出后立即失效；本地开发默认账号见 README。</p>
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
        <el-menu-item-group v-for="group in menuGroups" :key="group.label">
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
        <span class="aside-foot-text">凭据仅存于当前页面内存</span>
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
