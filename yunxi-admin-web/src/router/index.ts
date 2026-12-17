import { createRouter, createWebHistory, type RouteRecordRaw } from 'vue-router'
import ApplicationsView from '../views/ApplicationsView.vue'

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
