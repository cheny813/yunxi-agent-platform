<script setup lang="ts">
import { computed, onMounted, reactive, ref, shallowRef, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { adminApi } from '../api/client'
import { useTenants } from '../composables/useTenants'
import TenantSelect from '../components/TenantSelect.vue'
import IdentitySelect from '../components/IdentitySelect.vue'
import IsoDateTimePicker from '../components/IsoDateTimePicker.vue'
import { formatDateTime } from '../utils/format'
import type { ModelCatalogView, UsageRecord } from '../api/types'

const { sorted: tenants } = useTenants()
const tenantId = ref('')
const catalog = ref<readonly ModelCatalogView[]>([])
const rows = ref<readonly UsageRecord[]>([])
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
  from: '',
  to: `${new Date().toISOString().slice(0, 19)}Z`,
})
const queried = shallowRef(false)

const queryValid = computed(() =>
  !!tenantId.value.trim() && !!query.from && !!query.to && query.from < query.to,
)

const totalInput = computed(() => rows.value.reduce((sum, r) => sum + r.inputTokens, 0))
const totalOutput = computed(() => rows.value.reduce((sum, r) => sum + r.outputTokens, 0))

/** 账本 model_id 记录路由决策产出的框架 id（provider:model，即实际调用的模型）；下拉值与之一致才能命中过滤。 */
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
    rows.value = await adminApi.billing.queryUsage(tenantId.value.trim(), {
      orgId: query.orgId.trim() || undefined,
      modelId: query.modelId.trim() || undefined,
      from: query.from,
      to: query.to,
    })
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
})
</script>

<template>
  <div class="page">
    <div class="page-head">
      <h2>用量对账</h2>
    </div>

    <p class="hint">
      用量账本（append-only）是计费唯一真相源：每次模型调用在结束事件落一行，携带 tenant / 应用 / 机构 / 用户 / 模型归因与请求摘要，token 口径 = input + output。Redis 配额计数 24h 过期，不作计费依据。可按 scope、模型与账期查询，核对账单金额。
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
      <el-select
        v-model="query.modelId"
        class="model-input"
        clearable
        filterable
        placeholder="全部模型"
      >
        <el-option
          v-for="opt in modelOptions"
          :key="opt.value"
          :label="opt.label"
          :value="opt.value"
        />
      </el-select>
      <IsoDateTimePicker v-model="query.from" placeholder="账期起" class="period-input" />
      <IsoDateTimePicker v-model="query.to" placeholder="账期止" class="period-input" />
      <el-button type="primary" :disabled="!queryValid" :loading="pending" @click="loadUsage">查询</el-button>
    </div>

    <template v-if="queried">
      <div class="summary">
        <span>账本行：<strong>{{ rows.length }}</strong></span>
        <span>输入 token 合计：<strong>{{ totalInput.toLocaleString() }}</strong></span>
        <span>输出 token 合计：<strong>{{ totalOutput.toLocaleString() }}</strong></span>
      </div>
      <el-table :data="rows" v-loading="pending" stripe empty-text="该账期 + scope 无账本行">
        <el-table-column prop="occurredAt" label="发生时刻" min-width="200">
          <template #default="{ row }">{{ formatDateTime(row.occurredAt) }}</template>
        </el-table-column>
        <el-table-column prop="appId" label="应用" min-width="140" />
        <el-table-column prop="modelId" label="模型" min-width="180" />
        <el-table-column prop="orgId" label="机构" min-width="120" />
        <el-table-column prop="userId" label="用户" min-width="140" />
        <el-table-column prop="requestPreview" label="请求摘要" min-width="240" show-overflow-tooltip />
        <el-table-column prop="inputTokens" label="输入 token" min-width="130" />
        <el-table-column prop="outputTokens" label="输出 token" min-width="130" />
        <el-table-column prop="traceId" label="traceId" min-width="180" />
      </el-table>
    </template>
    <el-empty v-else description="填写账期后点击查询，查看用量账本行" />
  </div>
</template>

<style scoped>
.org-input { width: 180px; }
.model-input { width: 200px; }
.period-input { width: 220px; }
.summary { display: flex; gap: 28px; margin: 4px 0 14px; color: var(--yunxi-muted); font-size: 13px; }
.summary strong { color: var(--yunxi-text); }
</style>
