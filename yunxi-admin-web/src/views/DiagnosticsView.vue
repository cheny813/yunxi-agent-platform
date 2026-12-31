<script setup lang="ts">
import { computed, shallowRef, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { adminApi } from '../api/client'
import { useObservableTenants } from '../composables/useTenants'
import { tenantScope } from '../composables/useAdminPermission'
import TraceDetailPanel from '../components/TraceDetailPanel.vue'
import { formatDateTime } from '../utils/format'
import type { DiagnosisProblemItem } from '../api/types'

const { tenants, config: bootstrapConfig, reload: reloadBootstrapConfig } = useObservableTenants()
void reloadBootstrapConfig()

const tenantId = shallowRef('')
const hasErrorOnly = shallowRef(false)
const directTraceId = shallowRef('')
const rows = shallowRef<readonly DiagnosisProblemItem[]>([])
const totalCount = shallowRef(0)
const page = shallowRef(1)
const pageSize = 30
const pending = shallowRef(false)
const hasMore = shallowRef(false)

const dialogOpen = shallowRef(false)
const selectedTraceId = shallowRef('')
const autoDiagnose = shallowRef(false)

const tenantOptions = computed(() => {
  const list = tenants.value.map((t) => ({
    value: t.tenantId,
    label: t.displayName && t.displayName !== t.tenantId
      ? `${t.tenantId}（${t.displayName}）` : t.tenantId,
  }))
  if (tenantScope.value === 'ALL') {
    const platformTenant = bootstrapConfig.value?.platformTenantId || 'yunxi-platform'
    if (!list.some((opt) => opt.value === platformTenant)) {
      list.unshift({ value: platformTenant, label: `${platformTenant}（平台运维租户：管理端自身异常）` })
    }
  }
  return list
})

watch(
  tenantOptions,
  (options) => {
    if (!tenantId.value && options.length) {
      tenantId.value = options[0].value
    }
  },
  { immediate: true },
)

let loadSeq = 0

async function loadProblems() {
  if (!tenantId.value.trim()) return
  const seq = ++loadSeq
  pending.value = true
  try {
    const result = await adminApi.diagnostics.problems({
      tenantId: tenantId.value.trim(),
      status: hasErrorOnly.value ? undefined : 'ERROR',
      hasErrorOnly: hasErrorOnly.value || undefined,
      offset: (page.value - 1) * pageSize,
      limit: pageSize,
    })
    if (seq !== loadSeq) return
    rows.value = result.items
    totalCount.value = result.count
    hasMore.value = result.items.length >= pageSize
  } catch (cause) {
    if (seq !== loadSeq) return
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  } finally {
    if (seq === loadSeq) pending.value = false
  }
}

watch([tenantId, hasErrorOnly], () => {
  if (page.value !== 1) {
    page.value = 1
    return
  }
  void loadProblems()
}, { immediate: true })
watch(page, () => {
  void loadProblems()
})

function openTrace(traceId: string, diagnose: boolean) {
  selectedTraceId.value = traceId
  autoDiagnose.value = diagnose
  dialogOpen.value = true
}

function openDirect() {
  const id = directTraceId.value.trim()
  if (!id) {
    ElMessage.warning('请输入 Trace ID')
    return
  }
  openTrace(id, false)
}
</script>

<template>
  <div class="page">
    <div class="page-head">
      <h2>智能排障</h2>
      <el-button :loading="pending" @click="loadProblems">刷新</el-button>
    </div>

    <p class="hint">
      汇总当前所选归属域内的失败轨迹（含前端异常、HTTP 失败、配额/准入拒绝与 Agent 模型/工具错误，无需 Grafana）。业务运行失败按业务租户查看；管理后台自身的页面报错在白名单管理员选择「平台运维租户」时查看。
    </p>

    <div class="filters">
      <el-select v-model="tenantId" filterable class="tenant-select" placeholder="选择归属租户">
        <el-option v-for="opt in tenantOptions" :key="opt.value" :label="opt.label" :value="opt.value" />
      </el-select>
      <el-checkbox v-model="hasErrorOnly">包含已自动恢复的内部异常</el-checkbox>
      <el-input v-model="directTraceId" placeholder="粘贴 Trace ID 直达" clearable class="trace-input" @keyup.enter="openDirect" />
      <el-button @click="openDirect">直达</el-button>
    </div>

    <el-table :data="rows" v-loading="pending" stripe empty-text="当前归属域暂无失败轨迹" @row-click="openTrace($event.traceId, false)">
      <el-table-column label="时间" width="170">
        <template #default="{ row }">{{ formatDateTime(row.createdAt) }}</template>
      </el-table-column>
      <el-table-column prop="traceId" label="Trace ID" min-width="200" show-overflow-tooltip />
      <el-table-column prop="entryName" label="入口" min-width="160" show-overflow-tooltip />
      <el-table-column prop="rootError" label="错误摘要" min-width="240" show-overflow-tooltip />
      <el-table-column label="错误节点" width="90">
        <template #default="{ row }">{{ row.errorCount }}</template>
      </el-table-column>
      <el-table-column label="耗时" width="95">
        <template #default="{ row }">{{ row.durationMs }} ms</template>
      </el-table-column>
      <el-table-column prop="source" label="来源" width="90" />
      <el-table-column label="诊断状态" width="130">
        <template #default="{ row }">
          <el-tag v-if="row.diagnosisMode === 'LLM_ASSISTED'" type="success" size="small">已 AI 诊断</el-tag>
          <el-tag v-else-if="row.diagnosed" type="info" size="small">规则诊断</el-tag>
          <span v-else class="muted">未诊断</span>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="170" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" size="small" @click.stop="openTrace(row.traceId, false)">链路</el-button>
          <el-button link type="warning" size="small" @click.stop="openTrace(row.traceId, true)">AI 诊断</el-button>
        </template>
      </el-table-column>
    </el-table>

    <div class="pager">
      <el-button :disabled="page <= 1" @click="page -= 1">上一页</el-button>
      <span class="muted">第 {{ page }} 页（本页 {{ totalCount }} 条）</span>
      <el-button :disabled="!hasMore" @click="page += 1">下一页</el-button>
    </div>

    <el-dialog draggable v-model="dialogOpen" :title="`问题定位与诊断 · ${selectedTraceId}`" width="1120px">
      <TraceDetailPanel
        v-if="dialogOpen && selectedTraceId"
        :key="selectedTraceId + ':' + autoDiagnose"
        :trace-id="selectedTraceId"
        :tenant-id="tenantId"
        :auto-diagnose="autoDiagnose"
      />
      <template #footer>
        <el-button @click="dialogOpen = false">关闭</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.tenant-select { width: 320px; }
.trace-input { width: 250px; }
.pager { display: flex; align-items: center; gap: 12px; margin-top: 14px; }
.muted { color: var(--yunxi-ink-2, #64748b); font-size: 12px; }
</style>
