<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import * as yaml from 'yaml'
// 保留注释的格式化走 parseDocument/toString；parse/stringify 会丢注释，仅用于语法校验。
const { parseDocument } = yaml
import { adminApi } from '../api/client'
import { useTenants } from '../composables/useTenants'
import TenantSelect from '../components/TenantSelect.vue'
import type {
  AgentRuleRequest,
  AgentRuleView,
  CustomAgentView,
  McpServerView,
  SkillView,
  ToolCatalogItem,
  ToolCatalogView,
  WorkspaceCapabilities,
} from '../api/types'
/** 工作区配置：技能 / MCP / 规则 / Agent 共用租户上下文的单页四页签。 */

const { sorted: tenants } = useTenants()
const tenantId = ref('')
const activeTab = ref('skills')
const pending = ref(false)
const error = ref<string | null>(null)
const capabilityProbeFailed = ref(false)

const skills = ref<SkillView[]>([])
const skillFilter = ref('')
const skillsUnavailable = ref(false)
const rules = ref<AgentRuleView[]>([])
const mcpServers = ref<McpServerView[]>([])
const customAgents = ref<CustomAgentView[]>([])
const toolCatalog = ref<ToolCatalogItem[]>([])
const agentTemplate = ref('')

const visibleSkills = computed(() => {
  const keyword = skillFilter.value.trim().toLowerCase()
  if (!keyword) return skills.value
  return skills.value.filter((skill) => skill.name.toLowerCase().includes(keyword))
})

const skillsAlertTitle = computed(() =>
  capabilityProbeFailed.value
    ? '技能能力探测失败，暂无法确认可写后端状态；请查看错误提示后重试'
    : '租户技能可写后端未启用：请启用 yunxi.skill.jdbc.enabled 并配置共享库后刷新',
)

watch(
  tenants,
  (list) => {
    if (!tenantId.value && list.length > 0) tenantId.value = list[0].tenantId
  },
  { immediate: true },
)

async function reloadTenantData() {
  if (!tenantId.value) return
  pending.value = true
  error.value = null
  let caps: WorkspaceCapabilities | null = null
  try {
    caps = await adminApi.workspaceConfig.capabilities()
    capabilityProbeFailed.value = false
  } catch (cause) {
    capabilityProbeFailed.value = true
    error.value = failureMessage(cause)
  }
  const skillsWritable = caps?.skillsWritable === true
  const [skillResult, ruleResult, customResult] = await Promise.allSettled([
    skillsWritable ? adminApi.skills.list(tenantId.value) : Promise.resolve([] as SkillView[]),
    adminApi.rules.list(tenantId.value),
    adminApi.customAgents.list(tenantId.value),
  ])
  if (skillsWritable && skillResult.status === 'fulfilled') {
    skills.value = skillResult.value
    skillsUnavailable.value = false
  } else {
    skills.value = []
    skillsUnavailable.value = true
    if (skillsWritable && skillResult.status === 'rejected') {
      error.value ??= failureMessage(skillResult.reason)
    }
  }
  if (ruleResult.status === 'fulfilled') rules.value = ruleResult.value
  else error.value ??= failureMessage(ruleResult.reason)
  if (customResult.status === 'fulfilled') customAgents.value = customResult.value
  else error.value ??= failureMessage(customResult.reason)
  pending.value = false
}

async function reloadMcp() {
  try {
    mcpServers.value = await adminApi.mcpServers.list()
  } catch (cause) {
    error.value = failureMessage(cause)
  }
}

async function reloadToolCatalog() {
  try {
    toolCatalog.value = (await adminApi.toolCatalog.list()).tools
  } catch {
    // 目录不可用时降级为空候选：多选控件仍可手输真实工具名（死名由构建期审计告警兜底）。
    toolCatalog.value = []
  }
}

watch(tenantId, () => void reloadTenantData())
onMounted(() => {
  void reloadMcp()
  void reloadToolCatalog()
})

function failureMessage(cause: unknown): string {
  return cause instanceof Error ? cause.message : String(cause)
}

function requireTenant(): boolean {
  if (tenantId.value) return true
  ElMessage.warning('请先选择租户')
  return false
}

async function refreshAll() {
  await Promise.all([reloadTenantData(), reloadMcp()])
}

const skillDialog = ref(false)
const skillEditing = ref<string | null>(null)
const skillForm = ref({ name: '', description: '', content: '' })

function openSkillCreate() {
  skillEditing.value = null
  skillForm.value = { name: '', description: '', content: '' }
  skillDialog.value = true
}

function openSkillEdit(row: SkillView) {
  skillEditing.value = row.name
  skillForm.value = { name: row.name, description: row.description, content: row.content }
  skillDialog.value = true
}

async function saveSkill() {
  if (!requireTenant()) return
  try {
    const dto = { tenantId: tenantId.value, ...skillForm.value }
    if (skillEditing.value) await adminApi.skills.update(skillEditing.value, dto)
    else await adminApi.skills.create(dto)
    skillDialog.value = false
    ElMessage.success('技能已保存')
    await reloadTenantData()
  } catch (cause) {
    ElMessage.error(failureMessage(cause))
  }
}

async function removeSkill(row: SkillView) {
  if (!requireTenant()) return
  try {
    await ElMessageBox.confirm(`删除技能 ${row.name}？`, '确认删除', { type: 'warning' })
    await adminApi.skills.remove(row.name, tenantId.value)
    ElMessage.success('技能已删除')
    await reloadTenantData()
  } catch (cause) {
    if (cause !== 'cancel' && cause !== 'close') ElMessage.error(failureMessage(cause))
  }
}

const mcpDialog = ref(false)
const mcpEditing = ref<string | null>(null)
const mcpForm = ref({
  name: '',
  transport: 'stdio',
  command: '',
  url: '',
  argsText: '',
  timeout: undefined as number | undefined,
  description: '',
  group: '',
  toolNamePrefix: '',
  headersText: '',
  envText: '',
})

/** 每行 KEY=VALUE 的 textarea 文本解析为键值对；空行与无分隔符行忽略。 */
function parseKeyValueText(text: string): Record<string, string> {
  const result: Record<string, string> = {}
  for (const line of text.split(/\r?\n/)) {
    const trimmed = line.trim()
    if (!trimmed) continue
    const sep = trimmed.indexOf('=') >= 0 ? '=' : ':'
    const idx = trimmed.indexOf(sep)
    if (idx <= 0) continue
    result[trimmed.slice(0, idx).trim()] = trimmed.slice(idx + 1).trim()
  }
  return result
}

function openMcpCreate() {
  mcpEditing.value = null
  mcpForm.value = {
    name: '',
    transport: 'stdio',
    command: '',
    url: '',
    argsText: '',
    timeout: undefined,
    description: '',
    group: '',
    toolNamePrefix: '',
    headersText: '',
    envText: '',
  }
  mcpDialog.value = true
}

function openMcpEdit(row: McpServerView) {
  mcpEditing.value = row.name
  mcpForm.value = {
    name: row.name,
    transport: row.transport,
    command: row.command ?? '',
    url: row.url ?? '',
    argsText: (row.args ?? []).join('\n'),
    timeout: row.timeout ?? undefined,
    description: row.description ?? '',
    group: row.group ?? '',
    toolNamePrefix: row.toolNamePrefix ?? '',
    // headers / env 仅掩码回显（明文不进入管理端），编辑时需重新输入以整体替换。
    headersText: '',
    envText: '',
  }
  mcpDialog.value = true
}

async function saveMcp() {
  try {
    const args = mcpForm.value.argsText
      .split(/\r?\n/)
      .map((line) => line.trim())
      .filter(Boolean)
    const headers = parseKeyValueText(mcpForm.value.headersText)
    const env = parseKeyValueText(mcpForm.value.envText)
    await adminApi.mcpServers.register({
      name: mcpForm.value.name.trim(),
      transport: mcpForm.value.transport,
      command: mcpForm.value.transport === 'stdio' ? mcpForm.value.command : undefined,
      url: mcpForm.value.transport === 'sse' ? mcpForm.value.url : undefined,
      args: mcpForm.value.transport === 'stdio' && args.length ? args : undefined,
      headers: mcpForm.value.transport === 'sse' && Object.keys(headers).length ? headers : undefined,
      env: mcpForm.value.transport === 'stdio' && Object.keys(env).length ? env : undefined,
      timeout: mcpForm.value.timeout,
      description: mcpForm.value.description,
      group: mcpForm.value.group,
      toolNamePrefix: mcpForm.value.toolNamePrefix.trim() || undefined,
    })
    mcpDialog.value = false
    ElMessage.success(mcpEditing.value ? 'MCP 服务器已更新（同名覆盖注册）' : 'MCP 服务器已注册，配置已写入 Nacos 快照')
    await reloadMcp()
  } catch (cause) {
    ElMessage.error(failureMessage(cause))
  }
}

async function toggleMcp(row: McpServerView) {
  try {
    await adminApi.mcpServers.setEnabled(row.name, !row.enabled)
    ElMessage.success(row.enabled ? 'MCP 服务器已停用' : 'MCP 服务器已启用')
    await reloadMcp()
  } catch (cause) {
    ElMessage.error(failureMessage(cause))
  }
}

async function refreshMcp(row: McpServerView) {
  try {
    await adminApi.mcpServers.refresh(row.name)
    ElMessage.success('已重新发布 MCP 配置')
    await reloadMcp()
  } catch (cause) {
    ElMessage.error(failureMessage(cause))
  }
}

async function removeMcp(row: McpServerView) {
  try {
    await ElMessageBox.confirm(`注销 MCP 服务器 ${row.name}？`, '确认注销', { type: 'warning' })
    await adminApi.mcpServers.remove(row.name)
    ElMessage.success('MCP 服务器已注销')
    await reloadMcp()
  } catch (cause) {
    if (cause !== 'cancel' && cause !== 'close') ElMessage.error(failureMessage(cause))
  }
}

const ruleDialog = ref(false)
const ruleEditing = ref<string | null>(null)
const ruleForm = ref<AgentRuleRequest>({
  tenantId: '',
  name: '',
  type: 'ALWAYS',
  description: '',
  enabled: true,
  content: '',
})

function openRuleCreate() {
  ruleEditing.value = null
  ruleForm.value = {
    tenantId: tenantId.value,
    name: '',
    type: 'ALWAYS',
    description: '',
    enabled: true,
    content: '',
  }
  ruleDialog.value = true
}

function openRuleEdit(row: AgentRuleView) {
  ruleEditing.value = row.name
  ruleForm.value = { ...row }
  ruleDialog.value = true
}

async function saveRule() {
  if (!requireTenant()) return
  try {
    if (ruleEditing.value) await adminApi.rules.update(ruleEditing.value, ruleForm.value)
    else await adminApi.rules.create(ruleForm.value)
    ruleDialog.value = false
    ElMessage.success('规则已保存')
    await reloadTenantData()
  } catch (cause) {
    ElMessage.error(failureMessage(cause))
  }
}

async function removeRule(row: AgentRuleView) {
  if (!requireTenant()) return
  try {
    await ElMessageBox.confirm(`删除规则 ${row.name}？`, '确认删除', { type: 'warning' })
    await adminApi.rules.remove(row.name, tenantId.value)
    ElMessage.success('规则已删除')
    await reloadTenantData()
  } catch (cause) {
    if (cause !== 'cancel' && cause !== 'close') ElMessage.error(failureMessage(cause))
  }
}

function ruleTagType(type: string): 'primary' | 'warning' | 'info' {
  if (type === 'ALWAYS') return 'primary'
  return type === 'ON_DEMAND' ? 'warning' : 'info'
}

function defaultAgentYaml(localName: string): string {
  return `identity:
  agentId: custom.${tenantId.value}.${localName}
  name: ${localName}
  description: 描述该 Agent 的职责与边界
# permission 为必填段。allowedTools 是真实工具名白名单（MCP 订阅工具自动放行）；
# 框架默认工具：read_file / write_file / edit_file / glob_files / list_files / grep_files / execute
permission:
  allowedTools:
    - read_file
# MCP 订阅（可选）：按名订阅「MCP 服务器」页签里已注册的服务，未订阅的 MCP 工具不会自动出现。
# 取消注释并把服务名替换为已注册名称后保存（引用未注册名称会被门禁拒绝）：
# mcp:
#   servers:
#     - nutrition-mcp
# 工具箱裁剪（可选）：从默认工具箱摘除指定工具，例如不执行代码的 Agent 摘除 execute：
# toolkit:
#   deniedToolNames: [execute]
`
}

/** 子 Agent 编排表单行：结构化编辑 subagents.subagents，保存前同步回 YAML 由后端校验器把关。 */
interface SubagentFormRow {
  /** 来源：内联（能力字段留在本 spec）/ 引用（只存 refAgentId，能力在被引用 Agent 自己的定义里）。 */
  source: 'inline' | 'reference'
  name: string
  description: string
  prompt: string
  model: string
  toolsText: string
  skillsText: string
  steps: number | null
  mode: string
  refAgentId: string
}

function blankSubagent(): SubagentFormRow {
  return {
    source: 'inline', name: '', description: '', prompt: '', model: '', toolsText: '', skillsText: '',
    steps: null, mode: '', refAgentId: '',
  }
}

/** 当前租户已发布的自定义 Agent，供引用模式选择；草稿不可被引用。 */
const publishableAgents = computed(() =>
  customAgents.value.filter((item) => item.status === 'PUBLISHED' && item.tenantId === tenantId.value))

/** 切换子 Agent 来源时清空另一形态的字段，避免残留字段写进 YAML 触发互斥校验失败。 */
function changeSubagentSource(row: SubagentFormRow, source: 'inline' | 'reference') {
  row.source = source
  if (source === 'reference') {
    row.prompt = ''; row.model = ''; row.toolsText = ''; row.skillsText = ''; row.steps = null; row.mode = ''
  } else {
    row.refAgentId = ''
  }
  syncAgentFormToYaml()
}

const agentDialog = ref(false)
const agentEditing = ref<string | null>(null)
const agentForm = ref({
  localName: '',
  yaml: '',
  allowedTools: [] as string[],
  deniedTools: [] as string[],
  mcpServers: [] as string[],
  // 沙箱引导字段：内存 / CPU 仅作为容器上限提示，并发上限须跨实例生效，隔离粒度决定长期记忆命名空间。
  sandboxBackend: '',
  isolationScope: '',
  maxConcurrentSandboxes: null as number | null,
  memorySizeBytes: null as number | null,
  cpuCount: null as number | null,
  subagents: [] as SubagentFormRow[],
})

/** 内置工具的中文名展示映射（仅展示元数据，工具清单真相源仍是运行时 Toolkit）；展示名回退链为静态映射 → 目录 title → 英文名，未收录的动态工具（如 MCP）由服务器声明 title 即可显示中文名。 */
const TOOL_LABELS: Record<string, string> = {
  read_file: '读文件',
  write_file: '写文件',
  edit_file: '编辑文件',
  glob_files: '按模式匹配文件',
  list_files: '列出目录',
  grep_files: '正则搜索文件',
  execute: '执行命令',
  view_text_file: '读文本文件',
  write_text_file: '写文本文件',
  insert_text_file: '插入文本文件',
  list_directory: '列目录',
  memory_search: '搜索长期记忆',
  memory_get: '读取记忆',
  memory_save: '保存记忆',
  session_history: '会话历史',
  session_search: '搜索会话',
  session_history_search: '搜索会话历史',
  session_list: '列出会话',
  thread_search: '搜索会话线程',
  thread_list: '列出会话线程',
  thread_history: '查看线程历史消息',
  task_output: '获取后台任务输出',
  task_cancel: '取消后台任务',
  task_list: '列出后台任务',
  wait_async_results: '等待异步任务结果',
  task_requirement_propose: '提议任务需求',
  agent_spawn: '生成子代理',
  agent_send: '发送子代理消息',
  agent_list: '列出子代理',
  agent_release: '释放子代理',
  agent_generate: '生成子代理定义',
  sessions_spawn: '生成会话子代理',
  sessions_send: '发送会话子代理消息',
  sessions_list: '列出会话子代理',
  sessions_history: '查看会话子代理历史',
  sessions_pending_completions: '查看待完成的会话任务',
  plan_enter: '进入计划模式',
  plan_write: '写入计划',
  plan_exit: '退出计划模式',
  team: '团队协作',
  deliver_artifact: '交付产物',
  skill_manage: '管理技能',
  skill_propose: '提案技能',
  propose_skill: '提案技能',
  load_skill_through_path: '按路径加载技能',
  muse_skill_eval: '技能沙箱评估',
  muse_skill_evolve: '技能修补',
  muse_skill_prune: '技能剪枝',
  tool_search: '搜索工具',
  reset_equipped_tools: '重置工具组装备',
  todo_write: '任务清单',
  rag_retrieve: 'RAG 知识库检索',
  db_pool_stats: '数据库连接池状态',
}

/** 展示名回退链：内置工具随版本发布走静态映射；MCP 等动态注册工具走框架透传的 title；其余显示英文名。 */
function toolOptionLabel(tool: ToolCatalogItem): string {
  const label = TOOL_LABELS[tool.name] ?? tool.title
  return label ? `${tool.name}（${label}）` : tool.name
}

function mcpOptionLabel(server: McpServerView): string {
  const description = server.description?.trim()
  const base = description ? `${server.name}（${description}）` : server.name
  return server.enabled ? base : `${base}（已停用）`
}

/** 内置模板：覆盖常见 Agent 形态，应用后仍可在表单控件或 YAML 中继续调整。 */
const AGENT_TEMPLATES: { name: string; yaml: (localName: string) => string }[] = [
  {
    name: '通用助手（只读检索）',
    yaml: (localName) => `identity:
  agentId: custom.${tenantId.value}.${localName}
  name: ${localName}
  description: 只读检索助手，可读取与检索工作区文件
permission:
  allowedTools:
    - read_file
    - list_files
    - glob_files
    - grep_files
toolkit:
  deniedToolNames:
    - execute
`,
  },
  {
    name: '文档处理助手',
    yaml: (localName) => `identity:
  agentId: custom.${tenantId.value}.${localName}
  name: ${localName}
  description: 读写与整理工作区文档
permission:
  allowedTools:
    - read_file
    - write_file
    - edit_file
    - glob_files
    - list_files
    - grep_files
toolkit:
  deniedToolNames:
    - execute
`,
  },
  {
    name: '代码执行助手（Docker 沙箱）',
    yaml: (localName) => `identity:
  agentId: custom.${tenantId.value}.${localName}
  name: ${localName}
  description: 在 Docker 容器沙箱内执行代码，不直接操作宿主文件
permission:
  allowedTools:
    - execute
toolkit:
  deniedToolNames:
    - read_file
    - write_file
    - edit_file
    - glob_files
    - list_files
    - grep_files
sandbox:
  backend: docker
  image: ubuntu:22.04
  isolationScope: SESSION
`,
  },
  {
    name: 'MCP 集成助手',
    yaml: (localName) => `identity:
  agentId: custom.${tenantId.value}.${localName}
  name: ${localName}
  description: 通过 MCP 订阅获得外部工具能力
permission:
  allowedTools: []
mcp:
  servers: []
`,
  },
]

/** 从 YAML 回填表单多选控件；解析失败时控件置空（以 YAML 为准）。 */
function readAgentFormFromYaml(text: string) {
  let parsed: Record<string, unknown> | null = null
  try {
    parsed = yaml.parse(text) as Record<string, unknown> | null
  } catch {
    parsed = null
  }
  agentForm.value.allowedTools = readStringList(parsed, ['permission', 'allowedTools'])
  agentForm.value.deniedTools = readStringList(parsed, ['toolkit', 'deniedToolNames'])
  agentForm.value.mcpServers = readStringList(parsed, ['mcp', 'servers'])

  const backend = readString(parsed, ['sandbox', 'backend'])
  agentForm.value.sandboxBackend = backend ?? ''
  agentForm.value.isolationScope = readString(parsed, ['sandbox', 'isolationScope']) ?? ''
  agentForm.value.maxConcurrentSandboxes = readNumber(parsed, ['sandbox', 'maxConcurrentSandboxes'])
  agentForm.value.memorySizeBytes = readNumber(parsed, ['sandbox', 'memorySizeBytes'])
  agentForm.value.cpuCount = readNumber(parsed, ['sandbox', 'cpuCount'])

  agentForm.value.subagents = readSubagents(parsed)
}

function readStringList(source: Record<string, unknown> | null, path: string[]): string[] {
  let node: unknown = source
  for (const key of path) {
    if (node == null || typeof node !== 'object') return []
    node = (node as Record<string, unknown>)[key]
  }
  return Array.isArray(node)
    ? node.filter((item): item is string => typeof item === 'string')
    : []
}

function readString(source: Record<string, unknown> | null, path: string[]): string | null {
  let node: unknown = source
  for (const key of path) {
    if (node == null || typeof node !== 'object') return null
    node = (node as Record<string, unknown>)[key]
  }
  return typeof node === 'string' ? node : null
}

function readNumber(source: Record<string, unknown> | null, path: string[]): number | null {
  let node: unknown = source
  for (const key of path) {
    if (node == null || typeof node !== 'object') return null
    node = (node as Record<string, unknown>)[key]
  }
  return typeof node === 'number' && Number.isFinite(node) ? node : null
}

/** 从 YAML 读 subagents.subagents 列表；steps 缺省时回落 maxIters（二者写同一框架字段）。 */
function readSubagents(source: Record<string, unknown> | null): SubagentFormRow[] {
  const list = readNode(source, ['subagents', 'subagents'])
  if (!Array.isArray(list)) return []
  return list
    .filter((item): item is Record<string, unknown> => item != null && typeof item === 'object')
    .map((item) => {
      const refAgentId = typeof item.refAgentId === 'string' ? item.refAgentId : ''
      return {
        source: refAgentId ? 'reference' as const : 'inline' as const,
        name: typeof item.name === 'string' ? item.name : '',
        description: typeof item.description === 'string' ? item.description : '',
        prompt: typeof item.prompt === 'string' ? item.prompt : '',
        model: typeof item.model === 'string' ? item.model : '',
        toolsText: Array.isArray(item.tools) ? item.tools.filter((t): t is string => typeof t === 'string').join(', ') : '',
        skillsText: Array.isArray(item.skills) ? item.skills.filter((s): s is string => typeof s === 'string').join(', ') : '',
        steps: typeof item.steps === 'number' ? item.steps : (typeof item.maxIters === 'number' ? item.maxIters : null),
        mode: typeof item.mode === 'string' ? item.mode : '',
        refAgentId,
      }
    })
}

function readNode(source: Record<string, unknown> | null, path: string[]): unknown {
  let node: unknown = source
  for (const key of path) {
    if (node == null || typeof node !== 'object') return null
    node = (node as Record<string, unknown>)[key]
  }
  return node
}

/** 把表单三个声明段经 Document API 合并回 YAML；其余节点与注释保持不变。 */
function syncAgentFormToYaml() {
  const localName = agentForm.value.localName.trim() || 'new-agent'
  const text = agentForm.value.yaml.trim() || defaultAgentYaml(localName)
  const invalid = yamlError(text)
  if (invalid) {
    ElMessage.warning(`YAML 语法错误，表单修改未写回：${invalid}`)
    return
  }
  const doc = parseDocument(text)
  // 权限白名单：仅在表单明确选择了工具时覆写；为空时保留 YAML 既有清单——
  // 用户未触碰权限控件时把模板默认白名单悄悄清空，会让框架默认工具（含 execute）全量放行，被门禁拒绝。
  if (agentForm.value.allowedTools.length) {
    doc.setIn(['permission', 'allowedTools'], [...agentForm.value.allowedTools])
  }
  if (agentForm.value.deniedTools.length) {
    doc.setIn(['toolkit', 'deniedToolNames'], [...agentForm.value.deniedTools])
  } else {
    doc.deleteIn(['toolkit'])
  }
  if (agentForm.value.mcpServers.length) {
    doc.setIn(['mcp', 'servers'], [...agentForm.value.mcpServers])
  } else {
    doc.deleteIn(['mcp'])
  }

  // 沙箱引导字段：声明了后端或任一资源上限即写回 sandbox 段；全部留空则移除本表单管理的键。
  const sb = agentForm.value
  const sandboxDeclared = Boolean(sb.sandboxBackend.trim() || sb.isolationScope
    || sb.maxConcurrentSandboxes != null || sb.memorySizeBytes != null || sb.cpuCount != null)
  if (sandboxDeclared) {
    if (sb.sandboxBackend.trim()) doc.setIn(['sandbox', 'backend'], sb.sandboxBackend.trim())
    if (sb.isolationScope) doc.setIn(['sandbox', 'isolationScope'], sb.isolationScope)
    else deleteInSafe(doc, ['sandbox', 'isolationScope'])
    writeOrDelete(doc, ['sandbox', 'maxConcurrentSandboxes'], sb.maxConcurrentSandboxes)
    writeOrDelete(doc, ['sandbox', 'memorySizeBytes'], sb.memorySizeBytes)
    writeOrDelete(doc, ['sandbox', 'cpuCount'], sb.cpuCount)
  } else {
    // 保留 sandbox 段的其它手工字段（image / network 等），只清掉本表单管理的键。
    for (const key of ['backend', 'isolationScope', 'maxConcurrentSandboxes', 'memorySizeBytes', 'cpuCount']) {
      deleteInSafe(doc, ['sandbox', key])
    }
  }

  // 编排段：引用模式只写身份 + refAgentId（能力在被引用 Agent 自己的定义里）；
  // 内联模式 steps 优先写（maxIters 是框架写同一字段的别名），工具/技能按逗号拆列表。
  const rows = sb.subagents.filter((row) => row.name.trim()
    && (row.source === 'reference' ? Boolean(row.refAgentId.trim()) : true))
  if (rows.length) {
    doc.setIn(['subagents', 'subagents'], rows.map((row) => {
      const declaration: Record<string, unknown> = { name: row.name.trim() }
      if (row.description.trim()) declaration.description = row.description.trim()
      if (row.source === 'reference') {
        declaration.refAgentId = row.refAgentId.trim()
        return declaration
      }
      if (row.prompt.trim()) declaration.prompt = row.prompt.trim()
      if (row.model.trim()) declaration.model = row.model.trim()
      const tools = splitCsv(row.toolsText)
      if (tools.length) declaration.tools = tools
      const skills = splitCsv(row.skillsText)
      if (skills.length) declaration.skills = skills
      if (row.steps != null && row.steps >= 1) declaration.steps = row.steps
      if (row.mode.trim()) declaration.mode = row.mode.trim()
      return declaration
    }))
  } else {
    doc.deleteIn(['subagents'])
  }

  agentForm.value.yaml = doc.toString()
}

/** 数值表单项：有值写回 YAML，留空删除该键（避免把 null 写进定义）。 */
function writeOrDelete(doc: ReturnType<typeof parseDocument>, path: string[], value: number | null) {
  if (value != null && Number.isFinite(value) && value > 0) doc.setIn(path, value)
  else deleteInSafe(doc, path)
}

/** 嵌套路径安全删除：yaml 库的 deleteIn 在父段缺失时抛错（如新建对话框 YAML 尚无 sandbox 段），先探测再删。 */
function deleteInSafe(doc: ReturnType<typeof parseDocument>, path: string[]) {
  if (doc.getIn(path) !== undefined) doc.deleteIn(path)
}

function splitCsv(text: string): string[] {
  return text.split(',').map((item) => item.trim()).filter(Boolean)
}

function addSubagent() {
  agentForm.value.subagents.push(blankSubagent())
}

function removeSubagent(index: number) {
  agentForm.value.subagents.splice(index, 1)
  syncAgentFormToYaml()
}

/** 应用内置模板：整体替换 YAML 并回填表单控件。 */
function applyAgentTemplate(name: string) {
  if (!name) return
  const template = AGENT_TEMPLATES.find((item) => item.name === name)
  if (!template) return
  agentForm.value.yaml = template.yaml(agentForm.value.localName.trim() || 'new-agent')
  readAgentFormFromYaml(agentForm.value.yaml)
}

function openAgentCreate() {
  if (!requireTenant()) return
  agentEditing.value = null
  agentTemplate.value = ''
  agentForm.value = {
    localName: '', yaml: '', allowedTools: [], deniedTools: [], mcpServers: [],
    sandboxBackend: '', isolationScope: '', maxConcurrentSandboxes: null, memorySizeBytes: null, cpuCount: null,
    subagents: [],
  }
  agentDialog.value = true
}

function openAgentEdit(row: CustomAgentView) {
  if (!row.spec) {
    ElMessage.warning('该草稿没有 spec 数据，无法编辑')
    return
  }
  agentEditing.value = row.agentId
  agentTemplate.value = ''
  const yamlText = row.rawYaml?.trim() ? row.rawYaml : yaml.stringify(row.spec)
  agentForm.value = {
    localName: row.agentId.split('.').pop() ?? '',
    yaml: yamlText,
    allowedTools: [], deniedTools: [], mcpServers: [],
    sandboxBackend: '', isolationScope: '', maxConcurrentSandboxes: null, memorySizeBytes: null, cpuCount: null,
    subagents: [],
  }
  readAgentFormFromYaml(yamlText)
  agentDialog.value = true
}

/** 解析 YAML 文本；非法时返回错误消息（含行号），合法返回 null。 */
function yamlError(text: string): string | null {
  try {
    yaml.parse(text)
    return null
  } catch (cause) {
    return cause instanceof Error ? cause.message : String(cause)
  }
}

function formatAgentYaml() {
  const invalid = yamlError(agentForm.value.yaml)
  if (invalid) {
    ElMessage.warning(`YAML 语法错误，无法格式化：${invalid}`)
    return
  }
  // Document API 往返保留注释与空行，仅归一缩进与标点。
  agentForm.value.yaml = parseDocument(agentForm.value.yaml).toString()
}

async function saveAgent() {
  if (!requireTenant()) return
  const localName = agentForm.value.localName.trim()
  if (!localName) {
    ElMessage.warning('localName 必填')
    return
  }
  if (agentForm.value.yaml.trim()) {
    const invalid = yamlError(agentForm.value.yaml)
    if (invalid) {
      ElMessage.warning(`YAML 语法错误，未保存：${invalid}`)
      return
    }
  }
  try {
    await adminApi.customAgents.save({
      tenantId: tenantId.value,
      localName,
      yaml: agentForm.value.yaml.trim() || defaultAgentYaml(localName),
      operator: 'admin',
    })
    agentDialog.value = false
    ElMessage.success(agentEditing.value ? '草稿已更新（同名覆盖保存）' : '草稿已保存，发布后进入装配')
    await reloadTenantData()
  } catch (cause) {
    ElMessage.error(failureMessage(cause))
  }
}

async function publishAgent(row: CustomAgentView) {
  try {
    await adminApi.customAgents.publish(row.agentId, 'admin')
    ElMessage.success('已发布，目标 Agent 已精确重建')
    await reloadTenantData()
  } catch (cause) {
    ElMessage.error(failureMessage(cause))
  }
}

async function rollbackAgent(row: CustomAgentView) {
  try {
    const answer = await ElMessageBox.prompt('回滚到版本号', '回滚自定义 Agent', {
      inputPattern: /^[1-9]\d*$/,
      inputErrorMessage: '请输入正整数版本号',
    })
    await adminApi.customAgents.rollback(row.agentId, Number(answer.value), 'admin')
    ElMessage.success('已回滚并重建')
    await reloadTenantData()
  } catch (cause) {
    if (cause !== 'cancel' && cause !== 'close') ElMessage.error(failureMessage(cause))
  }
}

async function removeAgent(row: CustomAgentView) {
  try {
    await ElMessageBox.confirm(`摘除自定义 Agent ${row.agentId}？`, '确认摘除', { type: 'warning' })
    await adminApi.customAgents.remove(row.agentId)
    ElMessage.success('自定义 Agent 已摘除')
    await reloadTenantData()
  } catch (cause) {
    if (cause !== 'cancel' && cause !== 'close') ElMessage.error(failureMessage(cause))
  }
}
</script>

<template>
  <div class="page">
    <div class="page-head">
      <h2>工作区配置</h2>
      <div class="head-actions">
        <el-button :loading="pending" @click="refreshAll">刷新</el-button>
      </div>
    </div>

    <p class="hint">
      四类资产共用当前租户：技能与规则按租户隔离，MCP 以 Nacos 快照为真相源，Agent 仅 PUBLISHED 版本进入装配。
    </p>
    <el-alert v-if="error" :title="error" type="error" show-icon class="alert" />

    <el-tabs v-model="activeTab" class="workspace-tabs">
      <el-tab-pane label="技能" name="skills">
        <div class="filters">
          <TenantSelect v-model="tenantId" :tenants="tenants" placeholder="选择租户" :clearable="false" />
          <el-input v-model="skillFilter" placeholder="按名称过滤" clearable style="width: 200px" />
          <el-button type="primary" @click="openSkillCreate">新增技能</el-button>
        </div>
        <el-alert
          v-if="skillsUnavailable"
          :title="skillsAlertTitle"
          type="warning"
          show-icon
          class="alert"
        />
        <el-table :data="visibleSkills" v-loading="pending" stripe>
          <el-table-column prop="name" label="名称" min-width="160" />
          <el-table-column prop="description" label="描述" min-width="220" />
          <el-table-column prop="source" label="来源" min-width="120" />
          <el-table-column label="类型" width="100">
            <template #default="{ row }">
              <el-tag :type="row.readOnly ? 'info' : 'success'" effect="plain">
                {{ row.readOnly ? '内置只读' : '租户可写' }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="150">
            <template #default="{ row }">
              <el-button link type="primary" :disabled="row.readOnly" @click="openSkillEdit(row)">编辑</el-button>
              <el-button link type="danger" :disabled="row.readOnly" @click="removeSkill(row)">删除</el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>

      <el-tab-pane label="MCP" name="mcp">
        <p class="hint">MCP 以 Nacos 快照为真相源；headers / env 仅掩码回显，明文不进入管理端。</p>
        <div class="filters">
          <el-button type="primary" @click="openMcpCreate">注册服务器</el-button>
        </div>
        <el-table :data="mcpServers" stripe>
          <el-table-column prop="name" label="名称" min-width="150" />
          <el-table-column prop="group" label="归属" min-width="120" />
          <el-table-column prop="toolNamePrefix" label="工具名前缀" min-width="120" />
          <el-table-column prop="transport" label="传输" width="100" />
          <el-table-column prop="status" label="连接状态" min-width="120" />
          <el-table-column label="启用" width="90">
            <template #default="{ row }">
              <el-switch :model-value="row.enabled" @change="toggleMcp(row)" />
            </template>
          </el-table-column>
          <el-table-column label="操作" width="230">
            <template #default="{ row }">
              <el-button link type="primary" @click="openMcpEdit(row)">编辑</el-button>
              <el-button link type="primary" @click="refreshMcp(row)">刷新</el-button>
              <el-button link type="danger" @click="removeMcp(row)">注销</el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>

      <el-tab-pane label="规则" name="rules">
        <div class="filters">
          <TenantSelect v-model="tenantId" :tenants="tenants" placeholder="选择租户" :clearable="false" />
          <el-button type="primary" @click="openRuleCreate">新增规则</el-button>
        </div>
        <el-table :data="rules" v-loading="pending" stripe>
          <el-table-column prop="name" label="名称" min-width="150" />
          <el-table-column label="类型" width="130">
            <template #default="{ row }">
              <el-tag :type="ruleTagType(row.type)" plain>{{ row.type }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="description" label="描述" min-width="200" />
          <el-table-column label="启用" width="80">
            <template #default="{ row }">{{ row.enabled ? '是' : '否' }}</template>
          </el-table-column>
          <el-table-column label="注入" width="130">
            <template #default="{ row }">
              {{ row.type === 'ALWAYS' ? '请求期注入' : '仅登记' }}
            </template>
          </el-table-column>
          <el-table-column label="操作" width="150">
            <template #default="{ row }">
              <el-button link type="primary" @click="openRuleEdit(row)">编辑</el-button>
              <el-button link type="danger" @click="removeRule(row)">删除</el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>

      <el-tab-pane label="Agent" name="agents">
        <div class="filters">
          <TenantSelect v-model="tenantId" :tenants="tenants" placeholder="选择租户" :clearable="false" />
          <el-button type="primary" @click="openAgentCreate">新建自定义 Agent</el-button>
        </div>

        <h3>自定义 Agent（IDE 式编辑）</h3>
        <el-table :data="customAgents" v-loading="pending" stripe>
          <el-table-column prop="agentId" label="Agent ID" min-width="210" />
          <el-table-column prop="status" label="状态" width="120" />
          <el-table-column prop="version" label="版本" width="90" />
          <el-table-column prop="updatedAt" label="更新时间" min-width="180" />
          <el-table-column label="操作" width="260">
            <template #default="{ row }">
              <el-button link type="primary" :disabled="!row.spec" @click="openAgentEdit(row)">编辑</el-button>
              <el-button link type="primary" :disabled="row.status === 'PUBLISHED'" @click="publishAgent(row)">
                发布
              </el-button>
              <el-button link type="warning" @click="rollbackAgent(row)">回滚</el-button>
              <el-button link type="danger" @click="removeAgent(row)">摘除</el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>
    </el-tabs>

    <el-dialog v-model="skillDialog" title="技能编辑" width="640px">
      <el-form label-width="90px">
        <el-form-item label="名称" required>
          <el-input v-model="skillForm.name" :disabled="skillEditing !== null" />
        </el-form-item>
        <el-form-item label="描述" required>
          <el-input v-model="skillForm.description" />
        </el-form-item>
        <el-form-item label="正文" required>
          <el-input v-model="skillForm.content" type="textarea" :rows="10" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="skillDialog = false">取消</el-button>
        <el-button type="primary" @click="saveSkill">保存</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="mcpDialog" :title="mcpEditing ? `编辑 MCP 服务器：${mcpEditing}` : '注册 MCP 服务器'" width="640px">
      <el-form label-width="110px">
        <el-form-item label="名称" required>
          <el-input v-model="mcpForm.name" :disabled="mcpEditing !== null" placeholder="唯一标识，编辑时不可改名" />
        </el-form-item>
        <el-form-item label="传输">
          <el-select v-model="mcpForm.transport" style="width: 100%">
            <el-option label="stdio" value="stdio" />
            <el-option label="sse" value="sse" />
          </el-select>
        </el-form-item>
        <el-form-item v-if="mcpForm.transport === 'stdio'" label="启动命令">
          <el-input v-model="mcpForm.command" class="mono-input" />
        </el-form-item>
        <el-form-item v-if="mcpForm.transport === 'stdio'" label="命令行参数">
          <el-input
            v-model="mcpForm.argsText"
            type="textarea"
            :rows="2"
            class="mono-input"
            placeholder="每行一个参数"
          />
        </el-form-item>
        <el-form-item v-if="mcpForm.transport === 'stdio'" label="环境变量 env">
          <el-input
            v-model="mcpForm.envText"
            type="textarea"
            :rows="3"
            class="mono-input"
            placeholder="每行 KEY=VALUE；明文只在保存时提交，之后仅掩码回显"
          />
        </el-form-item>
        <el-form-item v-else label="URL" required>
          <el-input v-model="mcpForm.url" class="mono-input" />
        </el-form-item>
        <el-form-item v-if="mcpForm.transport === 'sse'" label="请求头 headers">
          <el-input
            v-model="mcpForm.headersText"
            type="textarea"
            :rows="3"
            class="mono-input"
            placeholder="每行 KEY=VALUE；明文只在保存时提交，之后仅掩码回显"
          />
        </el-form-item>
        <el-form-item label="超时（秒）">
          <el-input-number v-model="mcpForm.timeout" :min="1" :controls="false" style="width: 140px" />
        </el-form-item>
        <el-form-item label="归属分组"><el-input v-model="mcpForm.group" /></el-form-item>
        <el-form-item label="工具名前缀">
          <el-input v-model="mcpForm.toolNamePrefix" placeholder="选填，如 mem_；用于避免与内置工具重名" />
        </el-form-item>
        <el-form-item label="描述"><el-input v-model="mcpForm.description" /></el-form-item>
        <el-form-item v-if="mcpEditing">
          <span class="hint-inline">
            headers / env 出于掩码安全不回显：保存即以本次输入整体替换，留空 = 清除原值；其余字段按当前值覆盖保存（同名覆盖注册）。
          </span>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="mcpDialog = false">取消</el-button>
        <el-button type="primary" @click="saveMcp">{{ mcpEditing ? '保存' : '注册' }}</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="ruleDialog" title="规则编辑" width="640px">
      <el-form label-width="90px">
        <el-form-item label="名称" required>
          <el-input v-model="ruleForm.name" :disabled="ruleEditing !== null" />
        </el-form-item>
        <el-form-item label="类型">
          <el-select v-model="ruleForm.type" style="width: 100%">
            <el-option label="ALWAYS（请求期注入）" value="ALWAYS" />
            <el-option label="ON_DEMAND（仅登记）" value="ON_DEMAND" />
            <el-option label="MANUAL（仅登记）" value="MANUAL" />
          </el-select>
        </el-form-item>
        <el-form-item label="描述"><el-input v-model="ruleForm.description" /></el-form-item>
        <el-form-item label="启用"><el-switch v-model="ruleForm.enabled" /></el-form-item>
        <el-form-item label="正文" required>
          <el-input v-model="ruleForm.content" type="textarea" :rows="10" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="ruleDialog = false">取消</el-button>
        <el-button type="primary" @click="saveRule">保存</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="agentDialog" :title="agentEditing ? `编辑自定义 Agent：${agentEditing}` : '新建自定义 Agent'" width="760px">
      <el-form label-width="130px">
        <el-form-item label="localName" required>
          <el-input
            v-model="agentForm.localName"
            :disabled="agentEditing !== null"
            placeholder="租户内唯一名称，编辑时不可改名"
          />
        </el-form-item>
        <el-form-item label="模板">
          <el-select
            v-model="agentTemplate"
            clearable
            placeholder="选择内置模板（可选），应用后仍可继续调整"
            style="width: 100%"
            @change="applyAgentTemplate"
          >
            <el-option v-for="item in AGENT_TEMPLATES" :key="item.name" :label="item.name" :value="item.name" />
          </el-select>
        </el-form-item>
        <el-form-item label="MCP 订阅">
          <el-select
            v-model="agentForm.mcpServers"
            multiple
            filterable
            placeholder="选择已注册的 MCP 服务器；订阅后其工具自动放行"
            style="width: 100%"
            @change="syncAgentFormToYaml"
          >
            <el-option
              v-for="server in mcpServers"
              :key="server.name"
              :label="mcpOptionLabel(server)"
              :value="server.name"
              :disabled="!server.enabled"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="允许工具">
          <el-select
            v-model="agentForm.allowedTools"
            multiple
            filterable
            allow-create
            default-first-option
            placeholder="真实工具名白名单；留空时可用 MCP 订阅工具与平台治理工具"
            style="width: 100%"
            @change="syncAgentFormToYaml"
          >
            <el-option v-for="tool in toolCatalog" :key="tool.name" :label="toolOptionLabel(tool)" :value="tool.name" />
          </el-select>
        </el-form-item>
        <el-form-item label="摘除工具">
          <el-select
            v-model="agentForm.deniedTools"
            multiple
            filterable
            allow-create
            default-first-option
            placeholder="从默认工具箱摘除（可选，如 execute）"
            style="width: 100%"
            @change="syncAgentFormToYaml"
          >
            <el-option v-for="tool in toolCatalog" :key="tool.name" :label="toolOptionLabel(tool)" :value="tool.name" />
          </el-select>
        </el-form-item>
        <el-form-item label="沙箱后端">
          <el-select
            v-model="agentForm.sandboxBackend"
            clearable
            placeholder="留空不声明沙箱（代码执行默认拒绝）"
            style="width: 100%"
            @change="syncAgentFormToYaml"
          >
            <el-option label="docker（隔离容器执行）" value="docker" />
          </el-select>
          <span class="hint-inline">仅声明沙箱后主路径 execute 才放行；内存 / CPU 是容器上限提示，并发上限跨实例生效。</span>
        </el-form-item>
        <el-form-item label="内存上限（字节）">
          <el-input-number
            v-model="agentForm.memorySizeBytes"
            :min="1"
            :controls="false"
            placeholder="留空不限制"
            class="num-input"
            @change="syncAgentFormToYaml"
          />
          <span class="hint-inline">容器可用内存硬上限（容量提示），须为正数。</span>
        </el-form-item>
        <el-form-item label="CPU 上限（核）">
          <el-input-number
            v-model="agentForm.cpuCount"
            :min="1"
            :controls="false"
            placeholder="留空不限制"
            class="num-input"
            @change="syncAgentFormToYaml"
          />
          <span class="hint-inline">容器可用 CPU 核数硬上限（容量提示），须为正数。</span>
        </el-form-item>
        <el-form-item label="并发沙箱上限">
          <el-input-number
            v-model="agentForm.maxConcurrentSandboxes"
            :min="1"
            :controls="false"
            placeholder="留空默认 1（串行）"
            class="num-input"
            @change="syncAgentFormToYaml"
          />
          <span class="hint-inline">跨实例共享的并发许可数；留空按 1 串行，避免共享 state slot 被并发覆盖。</span>
        </el-form-item>
        <el-form-item label="记忆隔离粒度">
          <el-select
            v-model="agentForm.isolationScope"
            clearable
            placeholder="留空默认 SESSION"
            style="width: 100%"
            @change="syncAgentFormToYaml"
          >
            <el-option label="SESSION（每会话）" value="SESSION" />
            <el-option label="USER（每用户）" value="USER" />
            <el-option label="AGENT（每 Agent）" value="AGENT" />
            <el-option label="GLOBAL（全局）" value="GLOBAL" />
          </el-select>
          <span class="hint-inline">决定长期记忆命名空间：USER/AGENT/GLOBAL 会跨调用共享 state，配合上方并发上限使用。</span>
        </el-form-item>
        <el-form-item label="子 Agent 编排">
          <div class="subagent-wrap">
            <div v-for="(row, index) in agentForm.subagents" :key="index" class="subagent-row">
              <div class="subagent-row-head">
                <span>子 Agent #{{ index + 1 }}</span>
                <el-button link type="danger" @click="removeSubagent(index)">移除</el-button>
              </div>
              <el-radio-group
                :model-value="row.source"
                size="small"
                @update:model-value="(v: unknown) => changeSubagentSource(row, v as 'inline' | 'reference')"
              >
                <el-radio-button value="inline">内联声明</el-radio-button>
                <el-radio-button value="reference">引用已有 Agent</el-radio-button>
              </el-radio-group>
              <el-input v-model="row.name" placeholder="委派名（父 Agent 据此委派，可区别于原 Agent 名）" @change="syncAgentFormToYaml" />
              <template v-if="row.source === 'reference'">
                <el-select
                  v-model="row.refAgentId"
                  placeholder="选择已发布的自定义 Agent"
                  filterable
                  style="width: 100%"
                  @change="syncAgentFormToYaml"
                >
                  <el-option
                    v-for="agent in publishableAgents"
                    :key="agent.agentId"
                    :label="(agent.spec && typeof agent.spec.name === 'string' ? agent.spec.name : agent.agentId) + '（' + agent.agentId + '）'"
                    :value="agent.agentId"
                  />
                </el-select>
                <el-input v-model="row.description" placeholder="覆盖描述（可选，留空用被引用 Agent 的原描述）" @change="syncAgentFormToYaml" />
                <span class="hint-inline">能力（提示词 / 模型 / 工具 / 技能）全部来自被引用 Agent 的已发布定义，此处不复制；被引用 Agent 更新后自动生效。</span>
              </template>
              <template v-else>
                <el-input v-model="row.description" placeholder="职责描述" @change="syncAgentFormToYaml" />
                <el-input v-model="row.prompt" type="textarea" :rows="2" placeholder="系统提示 / 主体指令" @change="syncAgentFormToYaml" />
                <div class="subagent-grid">
                  <el-input v-model="row.model" placeholder="模型（留空继承父）" @change="syncAgentFormToYaml" />
                  <el-input v-model="row.mode" placeholder="模式（PRIMARY / SUBAGENT / ALL）" @change="syncAgentFormToYaml" />
                  <el-input-number v-model="row.steps" :min="1" :controls="false" placeholder="步数" @change="syncAgentFormToYaml" />
                  <el-input v-model="row.toolsText" placeholder="工具名，逗号分隔" @change="syncAgentFormToYaml" />
                  <el-input v-model="row.skillsText" placeholder="技能名，逗号分隔" @change="syncAgentFormToYaml" />
                </div>
              </template>
            </div>
            <el-button size="small" @click="addSubagent">添加子 Agent</el-button>
            <span class="hint-inline">内联模式：steps 与 maxIters 写同一框架字段，表单只写 steps。引用模式：只存被引用 Agent 的 id，能力数据不复制，保存走既有 AgentSpec 校验器。</span>
          </div>
        </el-form-item>
        <el-form-item label="定义 YAML">
          <div class="yaml-editor-wrap">
            <el-input v-model="agentForm.yaml" type="textarea" :rows="14" class="yaml-editor" />
            <div class="yaml-toolbar">
              <el-button size="small" @click="formatAgentYaml">格式化</el-button>
              <span class="hint-inline">表单控件修改自动写回 YAML（保留其余注释）；保存前做语法校验，非法不落库</span>
            </div>
          </div>
        </el-form-item>
      </el-form>
      <p class="hint-inline">新建留空 YAML 时使用最小模板；agentId 由服务端强制为 custom.&lt;tenantId&gt;.&lt;localName&gt;。</p>
      <template #footer>
        <el-button @click="agentDialog = false">取消</el-button>
        <el-button type="primary" @click="saveAgent">{{ agentEditing ? '保存草稿' : '保存草稿' }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.workspace-tabs {
  margin-top: 12px;
}
.yaml-editor-wrap {
  width: 100%;
}
.yaml-toolbar {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-top: 6px;
}
.yaml-editor :deep(textarea) {
  font-family: ui-monospace, monospace;
}
.mono-input :deep(textarea) {
  font-family: ui-monospace, monospace;
}
.num-input { width: 220px; }
.subagent-wrap { width: 100%; display: flex; flex-direction: column; gap: 10px; }
.subagent-row { padding: 10px; border: 1px solid var(--yunxi-line); border-radius: var(--yunxi-radius); display: flex; flex-direction: column; gap: 6px; }
.subagent-row-head { display: flex; align-items: center; justify-content: space-between; font-weight: 600; }
.subagent-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 6px; }
</style>
