import { createRouter, createWebHistory, type RouteRecordRaw } from 'vue-router'
import ApplicationsView from '../views/ApplicationsView.vue'

/**
 * 管理控制台路由。
 * 重型视图（凭证 / 租户 / 身份 / 在线 Agent）按需加载，避免首屏加载全部 Element Plus 组件，
 * 新增管理能力时只需在此追加一条 RouteRecordRaw。
 */
const routes: RouteRecordRaw[] = [
  { path: '/', redirect: '/applications' },
  { path: '/applications', component: ApplicationsView, meta: { title: '应用管理' } },
  {
    path: '/applications/:appId/credentials',
    component: () => import('../views/CredentialsView.vue'),
    meta: { title: '凭证管理' },
  },
  {
    path: '/tenants',
    component: () => import('../views/TenantsView.vue'),
    meta: { title: '租户管理' },
  },
  {
    path: '/quota',
    component: () => import('../views/QuotaView.vue'),
    meta: { title: '配额管理' },
  },
  {
    path: '/identity-links',
    component: () => import('../views/IdentityLinksView.vue'),
    meta: { title: '渠道身份绑定' },
  },
  {
    path: '/runtime-agents',
    component: () => import('../views/RuntimeAgentsView.vue'),
    meta: { title: '在线 Agent 管理' },
  },
  {
    path: '/model-catalog',
    component: () => import('../views/ModelCatalogView.vue'),
    meta: { title: '模型目录' },
  },
  {
    path: '/model-bindings',
    component: () => import('../views/ModelBindingsView.vue'),
    meta: { title: '租户模型绑定' },
  },
  {
    path: '/audit',
    component: () => import('../views/AuditView.vue'),
    meta: { title: '管理审计' },
  },
  {
    path: '/traces',
    component: () => import('../views/TracesView.vue'),
    meta: { title: '轨迹查询' },
  },
  {
    path: '/metrics',
    component: () => import('../views/MetricsView.vue'),
    meta: { title: '运行指标' },
  },
  {
    path: '/scheduled-runs',
    component: () => import('../views/ScheduledRunsView.vue'),
    meta: { title: '调度执行记录' },
  },
  {
    path: '/system',
    component: () => import('../views/SystemView.vue'),
    meta: { title: '系统状态' },
  },
  {
    path: '/account',
    component: () => import('../views/AccountView.vue'),
    meta: { title: '账号安全' },
  },
]

export const router = createRouter({
  history: createWebHistory('/admin/'),
  routes,
})
