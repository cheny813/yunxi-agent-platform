import { createRouter, createWebHistory, type RouteRecordRaw } from 'vue-router'
import ApplicationsView from '../views/ApplicationsView.vue'
import { currentMe } from '../composables/useAdminPermission'
import { isAuthenticated } from '../composables/useAdminSession'

/**
 * 管理控制台路由。
 * 重型视图（凭证 / 租户 / 身份）按需加载，避免首屏加载全部 Element Plus 组件，
 * 新增管理能力时只需在此追加一条 RouteRecordRaw。
 */
const routes: RouteRecordRaw[] = [
  { path: '/', redirect: '/applications' },
  {
    path: '/concepts',
    component: () => import('../views/ConceptsView.vue'),
    meta: { title: '概念关系图' },
  },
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
    path: '/orgs',
    component: () => import('../views/OrgDirectoryView.vue'),
    meta: { title: '机构目录' },
  },
  {
    path: '/prices',
    component: () => import('../views/PriceView.vue'),
    meta: { title: '价目管理' },
  },
  {
    path: '/bills',
    component: () => import('../views/BillsView.vue'),
    meta: { title: '金额账单' },
  },
  {
    path: '/usage',
    component: () => import('../views/UsageView.vue'),
    meta: { title: '用量对账' },
  },
  {
    path: '/identity-links',
    component: () => import('../views/IdentityLinksView.vue'),
    meta: { title: '渠道身份绑定' },
  },
  {
    path: '/workspace-config',
    component: () => import('../views/WorkspaceConfigView.vue'),
    meta: { title: '工作区配置' },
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
    path: '/model-routing',
    component: () => import('../views/ModelRoutingView.vue'),
    meta: { title: '模型路由默认值' },
  },
  {
    path: '/resilience',
    component: () => import('../views/ResilienceView.vue'),
    meta: { title: '韧性阈值' },
  },
  {
    path: '/durable-cutover',
    component: () => import('../views/DurableCutoverView.vue'),
    meta: { title: '灰度切流' },
  },
  {
    path: '/jev-policy',
    component: () => import('../views/JevPolicyView.vue'),
    meta: { title: 'JEV 内容安全策略' },
  },
  {
    path: '/database',
    component: () => import('../views/DatabaseView.vue'),
    meta: { title: '数据库连接池' },
  },
  {
    path: '/deployment-config',
    component: () => import('../views/DeploymentConfigView.vue'),
    meta: { title: '部署配置' },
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
    path: '/diagnostics',
    component: () => import('../views/DiagnosticsView.vue'),
    meta: { title: '智能排障' },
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
    path: '/users',
    component: () => import('../views/UsersView.vue'),
    meta: { title: '用户管理' },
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

/**
 * 菜单权限码对应的中文名：直接取路由标题，新增菜单时授权表单自动同步。
 * `*` 是后端全权限哨兵值，不对应任何具体路由。
 */
export function menuTitleForCode(code: string): string {
  if (code === '*') return '全部菜单'
  const title = routes.find((route) => route.path === code)?.meta?.title
  return typeof title === 'string' && title ? title : code
}

/** 参数化路由匹配：权限码使用 `/applications/:appId/credentials`，实际路径带具体 id。 */
function routeMatches(pattern: string, actual: string): boolean {
  const segments = pattern.split('/').filter(Boolean).map((segment) =>
    segment.startsWith(':') ? '[^/]+' : segment.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'),
  )
  return new RegExp(`^/${segments.join('/')}/?$`).test(actual)
}

/**
 * 菜单权限守卫：权限已加载且当前路由无权限时，重定向到首个有权限的菜单（无则不跳）。
 * 权限尚未加载（刷新后异步拉取中）时放行——后端切面才是安全边界，前端只做体验拦截。
 */
router.beforeEach((to) => {
  if (!isAuthenticated.value || currentMe.value === null || !to.meta.title) return true
  const codes = currentMe.value.menuPermissions
  const allowed = (path: string) => codes.includes('*') || codes.includes(path)
  if (routes.some((route) => route.meta?.title && allowed(route.path) && routeMatches(route.path, to.path))) {
    return true
  }
  // 回退目标必须是静态路径；参数化路由模板（如 /applications/:appId/credentials）缺少具体 id。
  const first = routes.find((r) => r.path !== '/' && !r.path.includes(':')
    && r.meta?.title && allowed(r.path))
  return first ? { path: first.path } : false
})
