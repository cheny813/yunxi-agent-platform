<script setup lang="ts">
import { computed, shallowRef, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { adminApi } from '../api/client'
import { useTraces } from '../composables/useTraces'
import { useObservableTenants } from '../composables/useTenants'
import TenantSelect from '../components/TenantSelect.vue'
import PaginationBar from '../components/PaginationBar.vue'
import { formatDateTime } from '../utils/format'
import type { TraceRecord, TraceReplayEvent, TraceReplayResult } from '../api/types'

const { items, page, pageSize, hasNext, pending, error, tenantId, userId, sessionId, reload, goTo, resetToFirst, loadDetail } = useTraces()
const { tenants, config: bootstrapConfig, pending: bootstrapPending, error: bootstrapError, reload: reloadBootstrapConfig } = useObservableTenants()
void reloadBootstrapConfig()

const detailOpen = shallowRef(false)
const detail = shallowRef<TraceRecord | null>(null)
const detailPending = shallowRef(false)

const replayOpen = shallowRef(false)
const replayTraceId = shallowRef('')
const replayPending = shallowRef(false)
const replayEvents = shallowRef<TraceReplayEvent[]>([])
const replayDone = shallowRef<TraceReplayResult['done'] | null>(null)

const needsTenant = computed(() => !tenantId.value.trim())

// 写入侧默认租户优先作为轨迹查询上下文，未登记调用产生的轨迹才不会被已登记租户遮住。
watch(
  [tenants, bootstrapConfig, bootstrapPending],
  ([list, bootstrap, isPending]) => {
    if (tenantId.value || isPending || !list.length) return
    const preferred = bootstrap
      ? (list.find((t) => t.tenantId === bootstrap.defaultTenant) ?? list[0])
      : list[0]
    tenantId.value = preferred.tenantId
  },
  { immediate: true },
)

// 筛选条件变化后回第 1 页重查。
watch([userId, sessionId], () => resetToFirst())

async function openDetail(traceId: string) {
  detailPending.value = true
  detailOpen.value = true
  try {
    detail.value = await loadDetail(traceId)
  } catch (cause) {
    detailOpen.value = false
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
  } finally {
    detailPending.value = false
  }
}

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
    ElMessage.error(cause instanceof Error ? cause.message : String(cause))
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

    <p class="hint">轨迹只按租户查询，单条读取也校验归属。未登记调用归属默认租户（下拉中标注「默认租户（未登记）」）。先选租户，再按用户或会话缩小范围，点击行查看 spans 详情，或在操作列回放该轮次。</p>

    <div class="filters">
      <TenantSelect v-model="tenantId" :tenants="tenants" class="tenant-select" placeholder="租户（必填）" />
      <el-input v-model="userId" placeholder="按用户过滤" clearable />
      <el-input v-model="sessionId" placeholder="按会话过滤" clearable />
    </div>

    <el-alert v-if="bootstrapError" :title="`默认租户配置加载失败，仅显示已登记租户：${bootstrapError}`" type="warning" show-icon class="alert" />
    <el-alert v-if="error" :title="error" type="error" show-icon class="alert" />

    <el-empty v-if="needsTenant" description="请输入租户 ID 以查询轨迹" />
    <el-table v-else :data="items" v-loading="pending" stripe empty-text="该租户暂无轨迹" @row-click="openDetail($event.traceId)">
      <el-table-column prop="traceId" label="Trace ID" min-width="200" />
      <el-table-column prop="userId" label="用户" min-width="140" />
      <el-table-column prop="sessionId" label="会话" min-width="160" />
      <el-table-column label="创建时间" min-width="180">
        <template #default="{ row }">{{ formatDateTime(row.createdAt) }}</template>
      </el-table-column>
      <el-table-column label="Spans" width="90">
        <template #default="{ row }">{{ row.spanCount ?? 0 }}</template>
      </el-table-column>
      <el-table-column label="操作" width="100">
        <template #default="{ row }">
          <el-button size="small" @click.stop="openReplay(row.traceId)">回放</el-button>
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

    <el-dialog draggable v-model="detailOpen" :title="`轨迹详情 · ${detail?.traceId ?? ''}`" width="760px">
      <el-descriptions v-if="detail" :column="2" border class="detail-desc">
        <el-descriptions-item label="租户">{{ detail.tenantId }}</el-descriptions-item>
        <el-descriptions-item label="用户">{{ detail.userId }}</el-descriptions-item>
        <el-descriptions-item label="会话">{{ detail.sessionId }}</el-descriptions-item>
        <el-descriptions-item label="创建时间">{{ formatDateTime(detail.createdAt) }}</el-descriptions-item>
      </el-descriptions>
      <div class="spans-title">Spans（结构化字段）</div>
      <pre class="spans" v-loading="detailPending">{{ detail ? JSON.stringify(detail.spans, null, 2) : '' }}</pre>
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
.detail-desc { margin-bottom: 16px; }
.spans-title { font-weight: 600; margin-bottom: 8px; }
.spans { background: var(--yunxi-surface-2); padding: 12px; border-radius: var(--yunxi-radius-sm); max-height: 360px; overflow: auto; font-size: 12px; }
.replay-summary { color: var(--yunxi-ink-2); font-size: 13px; margin-bottom: 12px; }
</style>
