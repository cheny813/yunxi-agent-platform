<script setup lang="ts">
import { computed, onMounted, reactive, ref, shallowRef, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { adminApi } from '../api/client'
import { useTenants } from '../composables/useTenants'
import { tenantScope } from '../composables/useAdminPermission'
import TenantSelect from '../components/TenantSelect.vue'
import IdentitySelect from '../components/IdentitySelect.vue'
import IsoDateTimePicker from '../components/IsoDateTimePicker.vue'
import { formatDateTime } from '../utils/format'
import type { AiCostSummary, ModelCatalogView, UsageRecord } from '../api/types'

const SCENE_OPTIONS = [
  { value: 'AGENT_CHAT', label: 'Agent 对话' },
  { value: 'OPS_DIAGNOSIS', label: 'AI 故障诊断' },
  { value: 'RECIPE_COPILOT', label: 'AI 食谱辅助' },
  { value: 'DECISION_ASSIST', label: '决策辅助' },
  { value: 'SMART_REPORT', label: '智能报表' },
]
const BEARER_LABELS: Record<string, string> = { TENANT: '租户', ORG: '机构', PLATFORM: '平台' }
const CHARGE_LABELS: Record<string, string> = {
  CUSTOMER_BILLABLE: '客户计费',
  PLATFORM_ABSORBED: '平台承担',
}
const MICROS_PER_YUAN = 1_000_000
const yuanText = (micros: number) => `¥${(micros / MICROS_PER_YUAN).toFixed(4)}`

const { sorted: tenants } = useTenants()
const tenantId = ref('')
const catalog = ref<readonly ModelCatalogView[]>([])
const rows = ref<readonly UsageRecord[]>([])
const summary = shallowRef<AiCostSummary | null>(null)
const pending = shallowRef(false)

onMounted(async () => {
  try {
    catalog.value = await adminApi.modelCatalog.list()
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  }
})

watch(
  tenants,
  (list) => {
    if (!tenantId.value && list.length) tenantId.value = list[0].tenantId
  },
  { immediate: true },
)

const query = reactive({
  orgId: '',
  modelId: '',
  sceneCode: '',
  costBearerType: '',
  chargeMode: '',
  from: '',
  to: `${new Date().toISOString().slice(0, 19)}Z`,
})
const queried = shallowRef(false)
const allTenantSummary = shallowRef(false)

const queryValid = computed(() =>
  !!tenantId.value.trim() && !!query.from && !!query.to && query.from < query.to,
)

const totalInput = computed(() => rows.value.reduce((sum, r) => sum + r.inputTokens, 0))
const totalOutput = computed(() => rows.value.reduce((sum, r) => sum + r.outputTokens, 0))

/** 账本 model_id 记录本次实际调用的框架模型 id；自定义目录条目为组合身份。 */
const modelOptions = computed(() => {
  const seen = new Map<string, string>()
  for (const entry of catalog.value) {
    const frameworkId = `${entry.provider}:${entry.modelName}`
    if (!seen.has(frameworkId)) seen.set(frameworkId, entry.logicalName)
  }
  return [...seen].map(([frameworkId, logicalName]) => ({
    value: frameworkId,
    label: `${logicalName}（${frameworkId}）`,
  }))
})

async function loadUsage() {
  if (!queryValid.value) return
  pending.value = true
  try {
    const filters = {
      sceneCode: query.sceneCode || undefined,
      costBearerType: query.costBearerType || undefined,
      chargeMode: query.chargeMode || undefined,
      from: query.from,
      to: query.to,
    }
    const [pageRows, costSummary] = await Promise.all([
      adminApi.billing.queryUsage(tenantId.value.trim(), {
        orgId: query.orgId.trim() || undefined,
        modelId: query.modelId.trim() || undefined,
        ...filters,
      }),
      adminApi.aiCost.summary({
        tenantId: allTenantSummary.value ? undefined : tenantId.value.trim(),
        ...filters,
      }),
    ])
    rows.value = pageRows
    summary.value = costSummary
    queried.value = true
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  } finally {
    pending.value = false
  }
}

watch(tenantId, () => {
  queried.value = false
  rows.value = []
  summary.value = null
})
</script>

<template>
  <div class="page">
    <div class="page-head">
      <h2>用量对账</h2>
    </div>

    <p class="hint">
      用量账本（append-only）记录每次模型调用的 token 与归因维度。客户账单只汇总「客户计费」行；「平台承担」行（如 AI 故障诊断）只记公司自耗成本，不进客户账单、不扣客户配额。可按场景与成本承担主体筛选核对。
    </p>

    <div class="filters">
      <TenantSelect
        v-model="tenantId"
        :tenants="tenants"
        class="tenant-select"
        placeholder="租户（必填）"
        :clearable="false"
      />
      <IdentitySelect v-model="query.orgId" :tenant-id="tenantId" kind="org" placeholder="机构 scope（留空 = 全部）" class="org-input" />
      <el-select v-model="query.sceneCode" class="scene-input" clearable placeholder="全部场景">
        <el-option v-for="opt in SCENE_OPTIONS" :key="opt.value" :label="opt.label" :value="opt.value" />
      </el-select>
      <el-select v-model="query.costBearerType" class="bearer-input" clearable placeholder="成本承担主体">
        <el-option label="租户" value="TENANT" />
        <el-option label="机构" value="ORG" />
        <el-option label="平台" value="PLATFORM" />
      </el-select>
      <el-select v-model="query.chargeMode" class="bearer-input" clearable placeholder="计费模式">
        <el-option label="客户计费" value="CUSTOMER_BILLABLE" />
        <el-option label="平台承担" value="PLATFORM_ABSORBED" />
      </el-select>
      <el-select
        v-model="query.modelId"
        class="model-input"
        clearable
        filterable
        allow-create
        placeholder="全部模型"
      >
        <el-option v-for="opt in modelOptions" :key="opt.value" :label="opt.label" :value="opt.value" />
      </el-select>
      <IsoDateTimePicker v-model="query.from" placeholder="账期起" class="period-input" />
      <IsoDateTimePicker v-model="query.to" placeholder="账期止" class="period-input" />
      <el-checkbox v-if="tenantScope === 'ALL'" v-model="allTenantSummary">全租户平台成本汇总</el-checkbox>
      <el-button type="primary" :disabled="!queryValid" :loading="pending" @click="loadUsage">查询</el-button>
    </div>

    <template v-if="queried">
      <div v-if="summary" class="cost-cards">
        <div class="cost-card">
          <span class="label">客户可计费用量</span>
          <strong>{{ summary.customerBillableTokens.toLocaleString() }} tokens</strong>
          <span class="amount">{{ yuanText(summary.customerBillableCostMicros) }}</span>
        </div>
        <div class="cost-card self-cost">
          <span class="label">平台自耗（公司承担）</span>
          <strong>{{ summary.platformAbsorbedTokens.toLocaleString() }} tokens</strong>
          <span class="amount">{{ yuanText(summary.platformAbsorbedCostMicros) }}</span>
        </div>
        <div class="cost-card">
          <span class="label">当前筛选合计</span>
          <strong>{{ summary.totalTokens.toLocaleString() }} tokens</strong>
          <span v-if="summary.unpricedRows" class="warn">{{ summary.unpricedRows }} 行未命中完整价目</span>
        </div>
      </div>
      <div class="summary">
        <span>账本行：<strong>{{ rows.length }}</strong></span>
        <span>输入 token 合计：<strong>{{ totalInput.toLocaleString() }}</strong></span>
        <span>输出 token 合计：<strong>{{ totalOutput.toLocaleString() }}</strong></span>
      </div>
      <el-table :data="rows" v-loading="pending" stripe empty-text="该账期 + 过滤条件下无账本行">
        <el-table-column prop="occurredAt" label="发生时刻" min-width="180">
          <template #default="{ row }">{{ formatDateTime(row.occurredAt) }}</template>
        </el-table-column>
        <el-table-column prop="modelId" label="模型" min-width="200" />
        <el-table-column prop="sceneCode" label="场景" min-width="150" />
        <el-table-column prop="actorType" label="触发者类型" width="120" />
        <el-table-column label="成本承担" min-width="150">
          <template #default="{ row }">
            {{ BEARER_LABELS[row.costBearerType] ?? row.costBearerType }}:{{ row.costBearerId }}
          </template>
        </el-table-column>
        <el-table-column label="计费模式" width="110">
          <template #default="{ row }">
            <el-tag :type="row.chargeMode === 'PLATFORM_ABSORBED' ? 'warning' : 'success'" size="small">
              {{ CHARGE_LABELS[row.chargeMode] ?? row.chargeMode }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="orgId" label="机构" min-width="100" />
        <el-table-column prop="userId" label="用户" min-width="120" />
        <el-table-column prop="inputTokens" label="输入 token" width="110" />
        <el-table-column prop="outputTokens" label="输出 token" width="110" />
        <el-table-column prop="traceId" label="traceId" min-width="180" />
      </el-table>
    </template>
    <el-empty v-else description="填写账期后点击查询，查看用量账本与成本归因" />
  </div>
</template>

<style scoped>
.org-input { width: 180px; }
.scene-input { width: 150px; }
.bearer-input { width: 140px; }
.model-input { width: 200px; }
.period-input { width: 220px; }
.cost-cards { display: flex; flex-wrap: wrap; gap: 14px; margin-bottom: 14px; }
.cost-card { display: flex; flex-direction: column; gap: 4px; padding: 12px 18px; border: 1px solid var(--yunxi-border, #dcdfe6); border-radius: 8px; min-width: 210px; }
.cost-card .label { color: var(--yunxi-muted); font-size: 12px; }
.cost-card .amount { font-weight: 600; font-size: 16px; }
.self-cost { border-color: var(--el-color-warning-light-5, #f3d19e); }
.cost-card .warn { color: var(--el-color-warning, #e6a23c); font-size: 12px; }
.summary { display: flex; gap: 28px; margin: 4px 0 14px; color: var(--yunxi-muted); font-size: 13px; }
.summary strong { color: var(--yunxi-text); }
</style>
