<script setup lang="ts">
import { computed, onMounted, shallowRef, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { adminApi, ApiError } from '../api/client'
import { useTenants, tenantLabel } from '../composables/useTenants'
import { useAdminAudit } from '../composables/useAdminAudit'
import { useTraces } from '../composables/useTraces'
import { useMetrics } from '../composables/useMetrics'
import TenantSelect from '../components/TenantSelect.vue'
import PaginationBar from '../components/PaginationBar.vue'
import { formatDateTime } from '../utils/format'
import type { DurableCutoverConfigView, DurableCutoverPolicy } from '../api/types'

/**
 * 灰度切流看板：切流策略人工写入 ConfigCenter 片段（无自动晋级 / 伪评分），
 * 下方决策依据全部来自真实审计 / 轨迹 / 指标端点，供管理员人工判定后再改策略。
 */

const cutoverView = shallowRef<DurableCutoverConfigView | null>(null)
const pending = shallowRef(false)
const allTenants = shallowRef(false)
const tenantIds = shallowRef<string[]>([])
// 切流端点随 Durable 内核装配（yunxi.durable.enabled=true）；未启用时后端 404，
// 以明确的禁用态提示替代原始 404 错误串，避免误导管理员以为配置数据损坏。
const unavailable = shallowRef(false)

const { sorted: tenants } = useTenants()

const {
  items: auditItems,
  page: auditPage,
  pageSize: auditPageSize,
  hasNext: auditHasNext,
  pending: auditPending,
  error: auditError,
  tenantId: auditTenantId,
  resetToFirst: auditResetToFirst,
  goTo: auditGoTo,
} = useAdminAudit()

const {
  items: traceItems,
  page: tracePage,
  pageSize: tracePageSize,
  hasNext: traceHasNext,
  pending: tracePending,
  tenantId: traceTenantId,
  goTo: traceGoTo,
} = useTraces()

const {
  counters: metricCounters,
  gauges: metricGauges,
  pending: metricPending,
  reload: metricReload,
} = useMetrics()

const formValid = computed(() => allTenants.value || tenantIds.value.length > 0)

// 已登记租户作为决策依据的默认上下文；轨迹租户跟随审计租户联动。
watch(
  tenants,
  (list) => {
    if (!auditTenantId.value && list.length) auditTenantId.value = list[0].tenantId
  },
  { immediate: true },
)
watch(auditTenantId, (value) => {
  traceTenantId.value = value
  auditResetToFirst()
})

onMounted(() => void loadCutover())

async function loadCutover() {
  pending.value = true
  try {
    const result = await adminApi.durableCutover.get()
    unavailable.value = false
    cutoverView.value = result
    const source = result.configured ?? result.effective
    allTenants.value = source.allTenants
    tenantIds.value = [...source.tenantIds]
  } catch (cause) {
    if (cause instanceof ApiError && cause.status === 404) {
      unavailable.value = true
      cutoverView.value = null
    } else {
      ElMessage.error(cause instanceof Error ? cause.message : String(cause))
    }
  } finally {
    pending.value = false
  }
}

async function saveCutover() {
  if (!formValid.value) {
    ElMessage.warning('关闭「全部租户」时须至少选择一个租户')
    return
  }
  const dto: DurableCutoverPolicy = {
    allTenants: allTenants.value,
    // allTenants 开时提交空集合，避免残留名单在开关关闭后意外生效。
    tenantIds: allTenants.value ? [] : [...tenantIds.value],
  }
  pending.value = true
  try {
    await adminApi.durableCutover.put(dto)
    ElMessage.success('切流策略已写入并热生效（已记管理审计）')
    await loadCutover()
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  } finally {
    pending.value = false
  }
}
</script>

<template>
  <div class="page">
    <div class="page-head">
      <h2>灰度切流</h2>
      <el-button :loading="pending" @click="loadCutover">刷新</el-button>
    </div>

    <p class="hint">
      切换哪些租户走 Durable 执行内核：策略是配置中心片段（缺失时回落启动 yml 种子），保存后经广播热生效并落管理审计。
      晋级完全由人工判定——本页只呈现真实指标 / 审计 / 轨迹依据，不计算晋级评分、不自动切换。
    </p>

    <el-alert
      v-if="unavailable"
      type="warning"
      :closable="false"
      title="Durable 执行内核未启用（yunxi.durable.enabled=false），灰度切流不可用。请在部署配置中启用 Durable 后重启服务。"
      class="source-alert"
    />

    <el-alert
      v-else-if="cutoverView?.source === 'fallback'"
      type="info"
      :closable="false"
      title="当前无切流片段，生效值来自 application.yml 启动种子；保存后片段即成为唯一真相。"
      class="source-alert"
    />

    <div v-if="!unavailable" class="cutover-form" v-loading="pending">
      <div class="form-row">
        <span class="form-label">全部租户切流</span>
        <el-switch v-model="allTenants" />
        <span class="form-hint">开启后所有租户走 Durable；关闭时仅下方显式名单生效。</span>
      </div>
      <div class="form-row">
        <span class="form-label">显式租户名单</span>
        <el-select
          v-model="tenantIds"
          multiple
          filterable
          :disabled="allTenants"
          placeholder="选择要切流的租户（可多选）"
          class="tenant-multi"
        >
          <el-option v-for="tenant in tenants" :key="tenant.tenantId" :label="tenantLabel(tenant)" :value="tenant.tenantId" />
        </el-select>
      </div>
      <div class="form-row">
        <el-button type="primary" :disabled="!formValid" :loading="pending" @click="saveCutover">保存并热生效</el-button>
      </div>
    </div>

    <el-descriptions v-if="cutoverView" :column="2" border size="small" class="effective-card">
      <el-descriptions-item label="生效来源">{{ cutoverView.source === 'fragment' ? '配置中心片段' : '启动种子' }}</el-descriptions-item>
      <el-descriptions-item label="当前生效">
        {{ cutoverView.effective.allTenants ? '全部租户' : `显式名单（${cutoverView.effective.tenantIds.length}）` }}
      </el-descriptions-item>
      <el-descriptions-item label="生效租户" :span="2">
        {{ cutoverView.effective.allTenants ? '全部' : (cutoverView.effective.tenantIds.join('、') || '无') }}
      </el-descriptions-item>
    </el-descriptions>

    <h3 class="section-title">决策依据（真实数据，人工判定）</h3>

    <div class="evidence-grid">
      <el-card shadow="never" class="evidence-card">
        <template #header>
          <div class="card-head">
            <span>平台指标</span>
            <el-button link type="primary" @click="metricReload">刷新</el-button>
          </div>
        </template>
        <div v-loading="metricPending">
          <el-empty v-if="!metricCounters.length && !metricGauges.length" description="暂无指标" :image-size="60" />
          <div v-else class="metric-line" v-for="[name, value] in metricCounters.slice(0, 12)" :key="name">
            <span class="metric-name">{{ name }}</span>
            <span class="metric-value">{{ value }}</span>
          </div>
        </div>
      </el-card>

      <el-card shadow="never" class="evidence-card">
        <template #header>
          <div class="card-head">
            <span>租户审计 / 轨迹</span>
            <TenantSelect v-model="auditTenantId" :tenants="tenants" class="decision-tenant" placeholder="选择租户" />
          </div>
        </template>
        <el-alert v-if="auditError" :title="auditError" type="error" show-icon :closable="false" />
        <el-tabs>
          <el-tab-pane label="管理审计">
            <el-table :data="auditItems" v-loading="auditPending" stripe size="small" empty-text="该租户暂无审计记录">
              <el-table-column label="时间" min-width="150">
                <template #default="{ row }">{{ formatDateTime(row.at) }}</template>
              </el-table-column>
              <el-table-column prop="action" label="动作" min-width="150" />
              <el-table-column prop="outcome" label="结果" width="90" />
            </el-table>
            <PaginationBar :page="auditPage" :page-size="auditPageSize" :has-next="auditHasNext" :pending="auditPending" @change="auditGoTo" />
          </el-tab-pane>
          <el-tab-pane label="运行轨迹">
            <el-table :data="traceItems" v-loading="tracePending" stripe size="small" empty-text="该租户暂无轨迹">
              <el-table-column label="时间" min-width="150">
                <template #default="{ row }">{{ formatDateTime(row.createdAt) }}</template>
              </el-table-column>
              <el-table-column prop="userId" label="用户" min-width="130" />
              <el-table-column prop="spanCount" label="Span 数" width="90" />
            </el-table>
            <PaginationBar :page="tracePage" :page-size="tracePageSize" :has-next="traceHasNext" :pending="tracePending" @change="traceGoTo" />
          </el-tab-pane>
        </el-tabs>
      </el-card>
    </div>
  </div>
</template>

<style scoped>
.source-alert { margin-bottom: 16px; max-width: 820px; }
.cutover-form { max-width: 820px; margin-bottom: 16px; }
.form-row { display: flex; align-items: center; gap: 12px; margin-bottom: 12px; flex-wrap: wrap; }
.form-label { width: 120px; color: var(--yunxi-ink); }
.form-hint { color: var(--yunxi-muted); font-size: 12px; }
.tenant-multi { flex: 1 1 420px; }
.effective-card { max-width: 820px; margin-bottom: 8px; }
.section-title { margin: 22px 0 10px; }
.evidence-grid { display: grid; grid-template-columns: 1fr 1.4fr; gap: 16px; align-items: start; }
.evidence-card { min-width: 0; }
.card-head { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.decision-tenant { width: 240px; }
.metric-line { display: flex; justify-content: space-between; gap: 12px; padding: 5px 0; border-bottom: 1px solid var(--yunxi-line); font-size: 13px; }
.metric-name { color: var(--yunxi-muted); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.metric-value { font-variant-numeric: tabular-nums; }

@media (max-width: 1100px) {
  .evidence-grid { grid-template-columns: 1fr; }
}
</style>
