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

/** 菜单元数据：与 router 的 meta.title 对齐，新增页面只需追加一项。 */
const menuItems = [
  { path: '/applications', label: '应用管理' },
  { path: '/tenants', label: '租户管理' },
  { path: '/identity-links', label: '渠道身份绑定' },
  { path: '/runtime-agents', label: '在线 Agent' },
  { path: '/audit', label: '管理审计' },
  { path: '/traces', label: '轨迹查询' },
  { path: '/metrics', label: '运行指标' },
  { path: '/system', label: '系统状态' },
] as const

const route = useRoute()
/** 嵌套路由（如凭证管理）高亮到一级菜单。 */
const activeMenu = computed(() => `/${route.path.split('/').filter(Boolean)[0] ?? ''}`)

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
    title="管理控制台登录"
    width="420px"
    class="login-dialog"
    :close-on-click-modal="false"
    :close-on-press-escape="false"
    :show-close="false"
  >
    <p class="login-hint">凭据仅保存在当前页面内存中，刷新或退出后立即失效；本地开发默认账号见 README。</p>
    <el-form label-width="88px" @submit.prevent="submitLogin">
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
    <el-aside width="232px" class="admin-aside">
      <div class="brand">
        <span class="brand-mark">Y</span>
        <span class="brand-text">yunxi 控制台</span>
      </div>
      <div class="aside-caption">平台控制面</div>
      <el-menu :default-active="activeMenu" router class="admin-menu">
        <el-menu-item v-for="item in menuItems" :key="item.path" :index="item.path">
          {{ item.label }}
        </el-menu-item>
      </el-menu>
    </el-aside>
    <el-container>
      <el-header class="admin-header">
        <div class="header-left">
          <span class="page-title">云曦管理控制台</span>
          <el-tag size="small" type="info" effect="plain">控制面</el-tag>
        </div>
        <div class="header-right">
          <span class="user-chip">{{ currentUsername }}</span>
          <el-button link type="primary" @click="logout">退出</el-button>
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
:global(body) { margin: 0; background: #f3f6fb; font-family: "Inter", "PingFang SC", "Microsoft YaHei", sans-serif; }
:global(#app) { min-height: 100vh; }
.admin-shell { min-height: 100vh; }
.admin-aside {
  background: linear-gradient(180deg, #14213d 0%, #1d2939 100%);
  box-shadow: 2px 0 12px rgba(20, 33, 61, 0.12);
}
.brand { display: flex; align-items: center; gap: 10px; padding: 22px 18px 6px; }
.brand-mark {
  display: inline-flex; align-items: center; justify-content: center;
  width: 32px; height: 32px; border-radius: 10px;
  background: linear-gradient(135deg, #409eff, #67c23a); color: #fff; font-weight: 700;
}
.brand-text { color: #fff; font-size: 18px; font-weight: 650; letter-spacing: 0.3px; }
.aside-caption { color: #8fa3bf; font-size: 12px; padding: 0 18px 18px 60px; }
.admin-menu {
  border-right: none;
  background: transparent;
  --el-menu-text-color: #cbd5e1;
  --el-menu-hover-text-color: #ffffff;
  --el-menu-active-color: #ffffff;
  --el-menu-hover-bg-color: rgba(255, 255, 255, 0.08);
}
.admin-menu :deep(.el-menu-item) { height: 44px; margin: 2px 10px; border-radius: 8px; }
.admin-menu :deep(.el-menu-item.is-active) {
  background: linear-gradient(90deg, rgba(64, 158, 255, 0.28), rgba(64, 158, 255, 0.12));
  color: #ffffff;
  font-weight: 600;
}
.admin-menu :deep(.el-menu-item:focus-visible) { outline: 2px solid #79bbff; outline-offset: -2px; }
.admin-header {
  display: flex; align-items: center; justify-content: space-between;
  height: 64px; padding: 0 24px;
  background: rgba(255, 255, 255, 0.92);
  border-bottom: 1px solid #e6ebf2;
  backdrop-filter: blur(8px);
}
.header-left, .header-right { display: flex; align-items: center; gap: 12px; }
.page-title { font-size: 18px; font-weight: 650; color: #1f2d3d; }
.user-chip {
  padding: 5px 12px; border-radius: 999px;
  background: #eef4ff; color: #337ecc; font-size: 13px; font-weight: 600;
}
.admin-main { padding: 20px 24px 32px; background: #f3f6fb; }
.content-panel {
  min-height: calc(100vh - 124px);
  padding: 16px 18px;
  background: #fff;
  border: 1px solid #e8edf5;
  border-radius: 14px;
  box-shadow: 0 8px 28px rgba(20, 33, 61, 0.06);
}
.login-hint { margin: 0 0 16px; color: #606266; font-size: 13px; line-height: 1.6; }
.login-submit { width: 100%; }
.login-dialog :deep(.el-dialog__header) { border-bottom: 1px solid #ebeef5; }
</style>
