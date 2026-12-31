<script setup lang="ts">
import { computed, shallowRef, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import { adminApi } from '../api/client'
import { useTraces } from '../composables/useTraces'
import { useObservableTenants } from '../composables/useTenants'
import TenantSelect from '../components/TenantSelect.vue'
import PaginationBar from '../components/PaginationBar.vue'
import TraceDetailPanel from '../components/TraceDetailPanel.vue'
import { formatDateTime } from '../utils/format'
import { notifyApiError } from '../utils/notifyError'
import type { TraceReplayEvent, TraceReplayResult } from '../api/types'

const {
  items, page, pageSize, hasNext, pending, error,
  tenantId, userId, sessionId, status, hasErrorOnly,
  reload, goTo, resetToFirst,
} = useTraces()
const { tenants, config: bootstrapConfig, pending: bootstrapPending, error: bootstrapError, reload: reloadBootstrapConfig } = useObservableTenants()
const route = useRoute()
void reloadBootstrapConfig()

const statusChoice = shallowRef('ALL')
const directTraceId = shallowRef('')
const detailOpen = shallowRef(false)
const selectedTraceId = shallowRef('')
const autoDiagnose = shallowRef(false)

const replayOpen = shallowRef(false)
const replayTraceId = shallowRef('')
const replayPending = shallowRef(false)
const replayEvents = shallowRef<TraceReplayEvent[]>([])
const replayDone = shallowRef<TraceReplayResult['done'] | null>(null)

const needsTenant = computed(() => !tenantId.value.trim())

function applyStatusChoice(choice: string) {
  statusChoice.value = choice
  if (choice === 'ERROR' || choice === 'OK') {
    status.value = choice
    hasErrorOnly.value = false
  } else if (choice === 'PARTIAL_ERRORS') {
    status.value = ''
    hasErrorOnly.value = true
  } else {
    status.value = ''
    hasErrorOnly.value = false
  }
  resetToFirst()
}

watch(
  [tenants, bootstrapConfig, bootstrapPending],
  ([list, bootstrap, isPending]) => {
    const queryTenant = typeof route.query.tenantId === 'string' ? route.query.tenantId : ''
    if (queryTenant && !tenantId.value) {
      tenantId.value = queryTenant
      return
    }
    if (tenantId.value || isPending || !list.length) return
    const preferred = bootstrap
      ? (list.find((t) => t.tenantId === bootstrap.defaultTenant) ?? list[0])
      : list[0]
    tenantId.value = preferred.tenantId
  },
  { immediate: true },
)

watch([userId, sessionId], () => resetToFirst())

function openDetail(traceId: string, diagnose = false) {
  selectedTraceId.value = traceId
  autoDiagnose.value = diagnose
  detailOpen.value = true
}

function openDirectTrace() {
  const id = directTraceId.value.trim()
  if (!id) {
    ElMessage.warning('请输入 Trace ID')
    return
  }
  if (!tenantId.value.trim()) {
    ElMessage.warning('请先选择该 Trace 归属的租户')
    return
  }
  openDetail(id, false)
}

watch(
  [tenantId, () => route.query.traceId],
  ([tid, qTrace]) => {
    if (typeof qTrace === 'string' && qTrace && tid) {
      openDetail(qTrace, route.query.diagnose === '1')
    }
  },
  { immediate: true },
)

function spanField(span: Record<string, unknown>, key: string): string {
  const value = span[key]
  return value === undefined || value === null ? '' : String(value)
}

function formatOffset(nanos: number): string {
  if (!Number.isFinite(nanos) || nanos < 0) return '—'
  return `${(nanos / 1_000_000).toFixed(2)} ms`
}

async function openReplay(traceId: string) {
  replayTraceId.value = traceId
  replayEvents.value = []
  replayDone.value = null
  replayPending.value = true
  replayOpen.value = true
  try {
    const result = await adminApi.traces.replay(traceId, tenantId.value.trim())
    replayEvents.value = result.events
    replayDone.value = result.done
  } catch (cause) {
    replayOpen.value = false
    notifyApiError(cause, { tenantId: tenantId.value })
  } finally {
    replayPending.value = false
  }
}
</script>

<template>
  <div class="page">
    <div class="page-head">
      <h2>轨迹查询</h2>
      <el-button :disabled="needsTenant" @click="reload">刷新</el-button>
    </div>

    <p class="hint">
      按业务租户查看端到端调用链（浏览器 fetch / HTTP 边界 / Agent 轮次 / 模型 / 工具）。状态列区分「整体失败」「部分异常（已自动恢复）」与「正常」；点行可查看瀑布图与一键 AI 诊断。
    </p>

    <div class="filters">
      <TenantSelect v-model="tenantId" :tenants="tenants" class="tenant-select" placeholder="租户（必填）" />
      <el-input v-model="userId" placeholder="按用户过滤" clearable class="filter-input" />
      <el-input v-model="sessionId" placeholder="按会话过滤" clearable class="filter-input" />
      <el-select :model-value="statusChoice" class="status-select" @change="applyStatusChoice">
        <el-option label="全部状态" value="ALL" />
        <el-option label="仅整体失败" value="ERROR" />
        <el-option label="含内部异常节点" value="PARTIAL_ERRORS" />
        <el-option label="仅整体成功" value="OK" />
      </el-select>
      <el-input v-model="directTraceId" placeholder="输入 Trace ID 直达" clearable class="trace-input" @keyup.enter="openDirectTrace" />
      <el-button @click="openDirectTrace">按 Trace 打开</el-button>
    </div>

    <el-alert v-if="bootstrapError" :title="`默认租户配置加载失败，仅显示已登记租户：${bootstrapError}`" type="warning" show-icon class="alert" />
    <el-alert v-if="error" :title="error" type="error" show-icon class="alert" />

    <el-empty v-if="needsTenant" description="请选择或输入租户 ID 以查询轨迹" />
    <el-table v-else :data="items" v-loading="pending" stripe empty-text="该租户暂无符合过滤条件的轨迹" @row-click="openDetail($event.traceId)">
      <el-table-column label="状态" width="150">
        <template #default="{ row }">
          <el-tag v-if="row.status === 'ERROR'" type="danger" size="small">失败</el-tag>
          <el-tag v-else-if="row.errorCount > 0" type="warning" size="small">部分异常（已恢复）</el-tag>
          <el-tag v-else type="success" size="small">正常</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="traceId" label="Trace ID" min-width="210" show-overflow-tooltip />
      <el-table-column prop="entryName" label="入口" min-width="170" show-overflow-tooltip />
      <el-table-column label="耗时" width="100">
        <template #default="{ row }">{{ row.durationMs }} ms</template>
      </el-table-column>
      <el-table-column label="错误节点" width="90">
        <template #default="{ row }">{{ row.errorCount }}</template>
      </el-table-column>
      <el-table-column prop="rootError" label="错误摘要" min-width="220" show-overflow-tooltip />
      <el-table-column label="创建时间" min-width="170">
        <template #default="{ row }">{{ formatDateTime(row.createdAt) }}</template>
      </el-table-column>
      <el-table-column label="操作" width="140" fixed="right">
        <template #default="{ row }">
          <el-button size="small" link type="primary" @click.stop="openDetail(row.traceId, true)">诊断</el-button>
          <el-button size="small" link @click.stop="openReplay(row.traceId)">回放</el-button>
        </template>
      </el-table-column>
    </el-table>
    <PaginationBar
      v-if="!needsTenant"
      :page="page"
      :page-size="pageSize"
      :has-next="hasNext"
      :pending="pending"
      @change="goTo"
    />

    <el-dialog draggable v-model="detailOpen" :title="`轨迹详情与诊断 · ${selectedTraceId}`" width="1120px">
      <TraceDetailPanel
        v-if="detailOpen && selectedTraceId"
        :key="`${selectedTraceId}:${tenantId}:${autoDiagnose}`"
        :trace-id="selectedTraceId"
        :tenant-id="tenantId"
        :auto-diagnose="autoDiagnose"
      />
      <template #footer>
        <el-button @click="detailOpen = false">关闭</el-button>
      </template>
    </el-dialog>

    <el-dialog draggable v-model="replayOpen" :title="`轨迹回放 · ${replayTraceId}`" width="860px">
      <div v-if="replayDone" class="replay-summary">
        按 span 发生顺序回放，共 {{ replayDone.spanCount }} 个事件；偏移相对本条轨迹最早有效起始时间。
      </div>
      <el-table :data="replayEvents" v-loading="replayPending" stripe empty-text="无回放事件">
        <el-table-column prop="sequence" label="#" width="70" />
        <el-table-column label="偏移" width="130">
          <template #default="{ row }">{{ formatOffset(row.offsetNanos) }}</template>
        </el-table-column>
        <el-table-column label="Span">
          <template #default="{ row }">{{ spanField(row.span, 'name') }}</template>
        </el-table-column>
        <el-table-column label="状态" width="120">
          <template #default="{ row }">{{ spanField(row.span, 'status') }}</template>
        </el-table-column>
      </el-table>
      <template #footer>
        <el-button @click="replayOpen = false">关闭</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.filter-input { width: 160px; }
.status-select { width: 170px; }
.trace-input { width: 250px; }
.replay-summary { color: var(--yunxi-ink-2); font-size: 13px; margin-bottom: 12px; }
</style>
