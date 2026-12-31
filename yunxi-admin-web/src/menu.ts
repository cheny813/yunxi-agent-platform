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

export interface AdminMenuItem {
  path: string
  label: string
  icon: string
}

export interface AdminMenuGroup {
  label: string
  items: AdminMenuItem[]
}

/** 菜单元数据：与 router 的 meta.title 对齐，新增页面只需追加一项。 */
export const menuGroups: AdminMenuGroup[] = [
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
      { path: '/diagnostics', label: '智能排障', icon: icons.activity },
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
      { path: '/users', label: '用户管理', icon: icons.users },
      { path: '/account', label: '账号安全', icon: icons.shield },
    ],
  },
]

/** 嵌套路由不在侧边栏单独展示，但拥有独立权限码，授权树中挂在对应父菜单下。 */
const nestedMenuItems: { parentPath: string; item: AdminMenuItem }[] = [
  { parentPath: '/applications', item: { path: '/applications/:appId/credentials', label: '凭证管理', icon: icons.grid } },
]

export interface MenuPermissionNode {
  /** 叶子为真实权限码；一级分组为 `group:<名称>` 前缀，仅用于级联勾选，不提交后端。 */
  value: string
  label: string
  children?: MenuPermissionNode[]
}

/**
 * 授权菜单树：一级对应侧边栏菜单分组，二级对应具体页面权限码。
 * 后端目录中新增但尚未归入分组的权限码，统一补入「其他菜单」，保证授权表单不漏项。
 */
export function buildMenuPermissionTree(catalogCodes: string[]): MenuPermissionNode[] {
  const groups: MenuPermissionNode[] = menuGroups.map((group) => {
    const children: MenuPermissionNode[] = group.items.map((item) => ({ value: item.path, label: item.label }))
    for (const nested of nestedMenuItems) {
      if (group.items.some((item) => item.path === nested.parentPath)) {
        children.push({ value: nested.item.path, label: nested.item.label })
      }
    }
    return { value: `group:${group.label}`, label: group.label, children }
  })

  const covered = new Set(groups.flatMap((group) => group.children?.map((child) => child.value) ?? []))
  const extra = catalogCodes.filter((code) => code !== '*' && !covered.has(code))
  if (extra.length > 0) {
    groups.push({
      value: 'group:其他菜单',
      label: '其他菜单',
      children: extra.map((code) => ({ value: code, label: code })),
    })
  }

  return groups
}
